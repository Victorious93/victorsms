package com.victorious.sms.sms

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import androidx.core.content.FileProvider
import com.victorious.sms.block.BlockAction
import com.victorious.sms.block.Blocklist
import com.victorious.sms.block.SpamFolder
import com.victorious.sms.block.SpamMessage
import java.io.File
import java.util.UUID

/** What an MMS WAP push (m-notification-ind) tells us. Parsed defensively: unknown header layouts yield null, never a guess. */
data class MmsNotification(val transactionId: String, val contentLocation: String)

object MmsPdu {
    private const val H_CONTENT_LOCATION = 0x83; private const val H_TRANSACTION_ID = 0x98; private const val H_MESSAGE_TYPE = 0x8C; private const val TYPE_NOTIFICATION_IND = 0x82

    /** The WSP push body starts after the WSP header; we locate the MMS PDU by its mandatory first header X-Mms-Message-Type = m-notification-ind. */
    fun parseNotification(push: ByteArray): MmsNotification? {
        var start = -1
        for (i in 0 until push.size - 1) if ((push[i].toInt() and 0xff) == H_MESSAGE_TYPE && (push[i + 1].toInt() and 0xff) == TYPE_NOTIFICATION_IND) { start = i + 2; break }
        if (start < 0) return null
        var tid: String? = null; var loc: String? = null
        var i = start
        fun cstr(from: Int): Pair<String, Int>? { var e = from; while (e < push.size && push[e].toInt() != 0) e++; if (e >= push.size) return null; return String(push, from, e - from, Charsets.ISO_8859_1) to e + 1 }
        while (i < push.size && (tid == null || loc == null)) {
            val h = push[i].toInt() and 0xff
            when (h) {
                H_TRANSACTION_ID -> { val (s, n) = cstr(i + 1) ?: return null; tid = s; i = n }
                H_CONTENT_LOCATION -> { val (s, n) = cstr(i + 1) ?: return null; loc = s; i = n }
                else -> i++
            }
        }
        if (tid == null || loc == null || !(loc.startsWith("http://") || loc.startsWith("https://")) || tid.length > 64) return null
        return MmsNotification(tid, loc)
    }
}

/**
 * The SIM (subscription) an incoming SMS or MMS push arrived on, as the platform puts it on the delivery intent
 * (`EXTRA_SUBSCRIPTION_INDEX`, or the older "subscription" extra). Null when the intent names none.
 */
internal fun receivingSubscription(intent: Intent): Int? {
    val legacy = intent.getIntExtra("subscription", SubscriptionManager.INVALID_SUBSCRIPTION_ID)
    return intent.getIntExtra(SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX, legacy)
        .takeIf { it >= 0 && it != Int.MAX_VALUE } // Int.MAX_VALUE is Android's "default subscription" placeholder.
}

/** Receives the MMS WAP push (default-SMS role only) and starts the carrier download. Needs a SIM and an MMS-capable carrier to verify. */
class MmsWapPushReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "android.provider.Telephony.WAP_PUSH_DELIVER") return
        val n = MmsPdu.parseNotification(intent.getByteArrayExtra("data") ?: return) ?: return
        MmsDownloader.start(context, n, receivingSubscription(intent))
    }
}

/** Separate, non-exported provider for temporary carrier downloads only. */
class MmsDownloadProvider : FileProvider()

object MmsDownloader {
    const val ACTION_DONE = "com.victorious.sms.MMS_DOWNLOADED"
    fun dir(c: Context) = File(c.filesDir, "mms").also { it.mkdirs() }

    internal fun validDownloadId(id: String): Boolean = id.matches(Regex("[a-f0-9]{32}"))

    internal fun downloadFile(ctx: Context, id: String): File {
        require(validDownloadId(id))
        return File(File(ctx.cacheDir, "mms-dl"), "$id.dat")
    }

    /** The manager for the SIM that received the push; the default one when the push named none. */
    @Suppress("DEPRECATION")
    internal fun managerFor(ctx: Context, subscriptionId: Int?): SmsManager? {
        val default = if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(SmsManager::class.java) else SmsManager.getDefault()
        if (subscriptionId == null) return default
        return if (Build.VERSION.SDK_INT >= 31) default?.createForSubscriptionId(subscriptionId)
        else SmsManager.getSmsManagerForSubscriptionId(subscriptionId)
    }

    /**
     * What to do when the carrier download callback arrives. A download that did not produce a usable PDU is never silent:
     * [onFailure] is told why (the owner gets one generic notice, see [IncomingSmsNotifications.postMmsDownloadFailed]) and the
     * empty or oversized staged file is deleted. A PDU that downloaded but could not be saved keeps its staged file, as before,
     * and is also reported. Nothing is retried automatically. A carrier error or an empty download stays in [MmsPendingDownloads]
     * so the owner can tap "Try again" in SMS activity; any other outcome removes it from there.
     */
    internal fun finish(
        context: Context, id: String, result: Int, subscriptionId: Int?,
        pending: MmsPendingDownloads = MmsPendingDownloads.of(context),
        onFailure: (MmsDownloadFailure) -> Unit = { IncomingSmsNotifications.postMmsDownloadFailed(context, it) },
    ) {
        val src = downloadFile(context, id)
        fun fail(failure: MmsDownloadFailure) {
            runCatching { pending.failed(id, failure) }
            runCatching { onFailure(failure) }
        }
        try {
            val failure = MmsDownloadFailure.classify(result, src.length(), MmsRetrieve.MAX_PDU_BYTES)
            if (failure != null) {
                fail(failure)
                src.delete()
                return
            }
            val pdu = src.inputStream().use { MmsDownloadFailure.readUpTo(it, MmsRetrieve.MAX_PDU_BYTES + 1) }
            if (pdu.size > MmsRetrieve.MAX_PDU_BYTES) {
                fail(MmsDownloadFailure.TOO_LARGE)
                src.delete()
                return
            }
            // Keep the original staged file if saving the recovery copy fails.
            if (MmsIngest.process(context, id, pdu, subscriptionId) == MmsIngest.Outcome.RECOVERY_FAILED) {
                fail(MmsDownloadFailure.NOT_SAVED)
                return
            }
            runCatching { pending.succeeded(id) }
            src.delete()
        } catch (_: Exception) {
            // Keep the staged file for diagnostics/recovery rather than crashing the receiver, but tell the owner.
            fail(MmsDownloadFailure.NOT_SAVED)
        } finally {
            runCatching {
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.mms-download", src)
                context.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
        }
    }

    /**
     * Starts one carrier download. It is recorded in [MmsPendingDownloads] first, so a download that cannot even start, or
     * whose answer never comes, is not lost: the owner can try it again from SMS activity.
     */
    internal fun start(
        ctx: Context, n: MmsNotification, subscriptionId: Int? = null,
        pending: MmsPendingDownloads = MmsPendingDownloads.of(ctx),
        onFailure: (MmsDownloadFailure) -> Unit = { IncomingSmsNotifications.postMmsDownloadFailed(ctx, it) },
    ) {
        val id = UUID.randomUUID().toString().replace("-", "")
        val out = downloadFile(ctx, id)
        var uri: Uri? = null
        runCatching { pending.begin(n, subscriptionId, id) }
        try {
            check(out.parentFile?.let { it.isDirectory || it.mkdirs() } == true)
            check(out.createNewFile())
            val content = FileProvider.getUriForFile(ctx, "${ctx.packageName}.mms-download", out)
            uri = content
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            ctx.grantUriPermission("com.android.phone", content, flags)
            val callback = Intent(ctx, MmsDownloadedReceiver::class.java).setAction(ACTION_DONE)
                .setData(Uri.Builder().scheme("victorsms").authority("mms-download").appendPath(id).build())
            subscriptionId?.let { callback.putExtra(SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX, it) }
            val done = PendingIntent.getBroadcast(ctx, 0, callback, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT)
            checkNotNull(managerFor(ctx, subscriptionId)).downloadMultimediaMessage(ctx, n.contentLocation, content, null, done)
        } catch (_: Exception) {
            uri?.let { runCatching { ctx.revokeUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) } }
            out.delete()
            // The download never started: keep it for "Try again" and tell the owner, instead of dropping it silently.
            runCatching { pending.failed(id, MmsDownloadFailure.CARRIER_ERROR) }
            runCatching { onFailure(MmsDownloadFailure.CARRIER_ERROR) }
        }
    }

    /** The owner tapped "Try again": a new download of the same carrier message, on the SIM that received it. */
    internal fun retry(ctx: Context, downloadId: String, pending: MmsPendingDownloads = MmsPendingDownloads.of(ctx)): Boolean {
        val entry = pending.get(downloadId) ?: return false
        start(ctx, MmsNotification(entry.transactionId, entry.contentLocation), entry.subscriptionId, pending)
        return true
    }
}

/**
 * What happens to one downloaded MMS PDU. Pure enough to unit-test: the block decision, the spam copy and the provider insert are
 * injected. A blocked sender's MMS is never written to the system inbox (same rule as SMS); a silenced one is stored already read.
 * A PDU that cannot be decoded or stored is kept as a bounded recovery copy.
 */
internal object MmsIngest {
    const val MAX_RECOVERY_FILES = 20
    const val MAX_RECOVERY_BYTES = 32L * 1024 * 1024

    enum class Outcome { STORED, BLOCKED, RECOVERY_KEPT, RECOVERY_FAILED }

    fun process(
        context: Context, id: String, pdu: ByteArray,
        subscriptionId: Int? = null,
        decide: (String, String) -> BlockAction = { from, text -> Blocklist(context).decideSms(from, text) },
        spam: (String, String) -> Unit = { from, text -> SpamFolder(context).add(SpamMessage(from, text, System.currentTimeMillis())) },
        insert: (MmsMessage, Boolean) -> Long? = { m, read -> MmsStore.insertInbox(context, m, read = read, subscriptionId = subscriptionId) },
        notify: (Long) -> Unit = { id -> IncomingSmsNotifications.postForStoredMms(context, id) },
    ): Outcome {
        val message = runCatching { MmsRetrieve.parse(pdu) }.getOrNull()
        if (message != null) {
            val from = message.from.orEmpty()
            val text = listOfNotNull(message.subject).plus(message.parts.mapNotNull { runCatching { it.text() }.getOrNull() })
                .joinToString("\n")
            val action = runCatching { decide(from, text) }.getOrDefault(BlockAction.ALLOW)
            if (action == BlockAction.BLOCK) {
                runCatching { spam(from, ("[MMS] " + text).trim()) }
                return Outcome.BLOCKED
            }
            val stored = runCatching { insert(message, action == BlockAction.SILENCE) }.getOrNull()
            if (stored != null) {
                // Only an allowed MMS alerts; a silenced one is stored read and stays quiet, like SMS.
                if (action == BlockAction.ALLOW) runCatching { notify(stored) }
                return Outcome.STORED
            }
        }
        return if (keepRecovery(context, id, pdu)) Outcome.RECOVERY_KEPT else Outcome.RECOVERY_FAILED
    }

    /** Oldest recovery copies are dropped first so a stream of malformed MMS cannot fill the phone's storage. */
    internal fun keepRecovery(context: Context, id: String, pdu: ByteArray): Boolean = runCatching {
        require(MmsDownloader.validDownloadId(id) && pdu.size <= MAX_RECOVERY_BYTES)
        val dir = MmsDownloader.dir(context)
        val existing = dir.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".pdu") }
            .sortedWith(compareBy<File> { it.lastModified() }.thenBy { it.name }).toMutableList()
        var total = existing.sumOf { it.length() }
        while (existing.isNotEmpty() && (existing.size >= MAX_RECOVERY_FILES || total + pdu.size > MAX_RECOVERY_BYTES)) {
            val oldest = existing.removeAt(0)
            total -= oldest.length()
            oldest.delete()
        }
        com.victorious.sms.atrest.AtRest.protectedFiles(context).writeBytes(File(dir, "$id.pdu"), com.victorious.sms.atrest.AtRest.Purpose.MMS_RECOVERY, pdu)
    }.isSuccess
}

/** A failed decode or provider write preserves a bounded raw PDU; a failed download tells the owner. The callback is explicit and keyed by a generated id. */
class MmsDownloadedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != MmsDownloader.ACTION_DONE) return
        val data = intent.data?.takeIf { it.scheme == "victorsms" && it.authority == "mms-download" } ?: return
        val id = data.pathSegments.singleOrNull()?.takeIf(MmsDownloader::validDownloadId) ?: return
        val result = resultCode
        val subscriptionId = receivingSubscription(intent)
        val app = context.applicationContext
        // Decoding up to 8 MiB and writing parts to the telephony provider must not run on the main thread.
        val pending = goAsync()
        executor.execute {
            try {
                MmsDownloader.finish(app, id, result, subscriptionId)
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        val executor: java.util.concurrent.ExecutorService = java.util.concurrent.Executors.newSingleThreadExecutor()
    }
}

/**
 * Why an MMS download produced nothing usable. Only these four generic reasons exist: the notice never carries the sender, the
 * carrier link, the transaction id or any content, and nothing about the failed message is logged.
 */
enum class MmsDownloadFailure {
    /** The platform reported a failure result for the download. */
    CARRIER_ERROR,
    /** The platform said OK but the staged file is empty. */
    NOTHING_RECEIVED,
    /** The download is larger than the decoder's limit. */
    TOO_LARGE,
    /** The message downloaded but could not be decoded, stored or kept as a recovery copy. */
    NOT_SAVED;

    companion object {
        /** Null when the result is OK and the staged file is a plausible PDU size. */
        fun classify(result: Int, stagedLength: Long, maxPduBytes: Int): MmsDownloadFailure? = when {
            result != android.app.Activity.RESULT_OK -> CARRIER_ERROR
            stagedLength <= 0L -> NOTHING_RECEIVED
            stagedLength > maxPduBytes.toLong() -> TOO_LARGE
            else -> null
        }

        internal fun readUpTo(input: java.io.InputStream, max: Int): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (out.size() < max) {
                val n = input.read(buffer, 0, minOf(buffer.size, max - out.size()))
                if (n < 0) break
                if (n == 0) {
                    val one = input.read()
                    if (one < 0) break
                    out.write(one)
                } else out.write(buffer, 0, n)
            }
            return out.toByteArray()
        }
    }
}
