package com.victorious.sms.sms

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Build
import android.telephony.SmsManager
import androidx.core.content.FileProvider
import com.victorious.sms.archive.AndroidSqlDb
import java.io.File
import java.security.MessageDigest

class MmsSendProvider : FileProvider()

internal object CarrierMms {
    const val ACTION_SENT = "com.victorious.sms.CARRIER_MMS_SENT"
    private val keyPattern = Regex("[a-f0-9]{32}")
    @Volatile private var journal: MmsSendStore? = null

    private fun store(ctx: Context): MmsSendStore = journal ?: synchronized(this) {
        journal ?: run {
            val file = ctx.applicationContext.getDatabasePath("carrier_mms.db")
            file.parentFile?.mkdirs()
            val db = SQLiteDatabase.openOrCreateDatabase(file, null)
            db.enableWriteAheadLogging()
            MmsSendStore(AndroidSqlDb(db)).also { journal = it }
        }
    }

    data class Prepared(
        val key: String, val address: String, val sim: SmsSim, val packet: ByteArray,
        val parts: List<MmsStore.OutgoingPart> = emptyList(),
    )

    @Suppress("DEPRECATION")
    private fun manager(ctx: Context, id: Int): SmsManager =
        checkNotNull(if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(SmsManager::class.java)?.createForSubscriptionId(id)
        else SmsManager.getSmsManagerForSubscriptionId(id)) { "Android messaging is unavailable." }

    private fun packetLimit(manager: SmsManager): Int {
        val config = manager.carrierConfigValues
        require(config.getBoolean(SmsManager.MMS_CONFIG_MMS_ENABLED, false)) { "MMS is not enabled or its carrier configuration is unavailable." }
        val limit = config.getInt(SmsManager.MMS_CONFIG_MAX_MESSAGE_SIZE, 0)
        require(limit > 0) { "The carrier MMS size limit is unavailable." }
        return minOf(limit, MmsSendPdu.MAX_PACKET_BYTES)
    }

    fun prepare(ctx: Context, key: String, address: String, requestedSim: Int?, caption: String, attachments: List<MmsSendPdu.Media>): Prepared {
        require(keyPattern.matches(key))
        require(ctx.checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED) { "Allow SMS sending in Android settings." }
        val sim = SmsSubscriptions(ctx).resolve(requestedSim)
        val to = CarrierSms.normalize(address)
        val packet = MmsSendPdu.encodeMedia(to, key, caption, attachments, packetLimit(manager(ctx, sim.id)))
        return Prepared(key, to, sim, packet, MmsSendPdu.parts(caption, attachments))
    }

    private fun file(ctx: Context, key: String): File {
        require(keyPattern.matches(key))
        return File(File(ctx.cacheDir, "mms-send"), "$key.dat")
    }

    private fun uri(ctx: Context, file: File): Uri =
        FileProvider.getUriForFile(ctx, ctx.packageName + ".mms-send", file)

    /** Must be called only after the user reviews this exact prepared recipient, SIM and packet. */
    @Synchronized
    fun submit(ctx: Context, prepared: Prepared): MmsReceipt {
        val app = ctx.applicationContext
        val (key, address, sim, packet) = prepared
        require(keyPattern.matches(key))
        val digest = MessageDigest.getInstance("SHA-256").digest(packet).joinToString("") { "%02x".format(it) }
        val db = store(app)
        // Existing claims are never retried, even after a crash or a missing callback.
        db.get(key)?.let {
            require(it.address == address && it.simId == sim.id && it.digest == digest) { "MMS request changed." }
            return it
        }
        require(app.checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED) { "SMS permission was revoked." }
        val subscriptions = SmsSubscriptions(app)
        val current = subscriptions.resolve(if (subscriptions.canRead()) sim.id else null)
        require(current.id == sim.id) { "The confirmed SIM is no longer available." }
        val sms = manager(app, sim.id)
        require(packet.size <= packetLimit(sms)) { "The current carrier size limit changed." }
        val staged = file(app, key)
        val cacheBytes = staged.parentFile?.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
        require(cacheBytes + packet.size <= 40L * 1024 * 1024) { "MMS staging is full. Review unresolved sends before continuing." }
        val (receipt, claimed) = db.claim(key, address, sim, digest, System.currentTimeMillis())
        if (!claimed) return receipt
        // Default SMS app: Android does not save this MMS for us, so record it in the outbox first (never logged).
        recordOutgoing(app, db, prepared)
        try {
            check(staged.parentFile?.let { it.isDirectory || it.mkdirs() } == true)
            staged.outputStream().use { it.write(packet) }
            val payload = uri(app, staged)
            app.grantUriPermission("com.android.phone", payload, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val callback = Intent(app, MmsSentReceiver::class.java).setAction(ACTION_SENT)
                .setData(Uri.Builder().scheme("victorsms").authority("mms-send").appendPath(key).build())
            val pending = PendingIntent.getBroadcast(app, 0, callback, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT)
            sms.sendMultimediaMessage(app, payload, null, null, pending)
        } catch (_: Exception) {
            // Dispatch could have crossed the system boundary. Never retry it automatically.
            db.markUnknown(key)
            // Keep the staged payload and grant for a possibly in-flight platform request.
            // The result callback revokes the grant and deletes the file.
        }
        return db.get(key) ?: receipt
    }

    /** Writes the provider outbox row once per claimed key. A failure here never blocks or repeats the send. */
    internal fun recordOutgoing(ctx: Context, db: MmsSendStore, prepared: Prepared) {
        if (prepared.parts.isEmpty() || db.providerId(prepared.key) != null) return
        runCatching {
            MmsStore.insertOutgoing(ctx, prepared.key, prepared.address, prepared.sim.id, prepared.parts)?.let { db.attachProvider(prepared.key, it) }
        }
    }

    internal fun journal(ctx: Context): MmsSendStore = store(ctx.applicationContext)

    internal fun resetForTests() { journal = null }

    fun recent(ctx: Context, address: String): List<MmsReceipt> = store(ctx).recent(CarrierSms.normalize(address))

    fun complete(ctx: Context, intent: Intent, result: Int) {
        if (intent.action != ACTION_SENT) return
        val data = intent.data?.takeIf { it.scheme == "victorsms" && it.authority == "mms-send" } ?: return
        val key = data.pathSegments.singleOrNull()?.takeIf(keyPattern::matches) ?: return
        val db = store(ctx)
        if (db.get(key) == null) return
        if (db.complete(key, result)) {
            db.providerId(key)?.let { MmsStore.finishOutgoing(ctx, it, result == android.app.Activity.RESULT_OK) }
        }
        val staged = file(ctx, key)
        runCatching { ctx.revokeUriPermission(uri(ctx, staged), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        staged.delete()
    }
}

class MmsSentReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        runCatching { CarrierMms.complete(context, intent, resultCode) }
    }
}
