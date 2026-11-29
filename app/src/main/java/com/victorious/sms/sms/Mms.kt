package com.victorious.sms.sms

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.telephony.SmsManager
import androidx.core.content.FileProvider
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

/** Receives the MMS WAP push (default-SMS role only) and starts the carrier download. Needs a SIM and an MMS-capable carrier to verify. */
class MmsWapPushReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "android.provider.Telephony.WAP_PUSH_DELIVER") return
        val n = MmsPdu.parseNotification(intent.getByteArrayExtra("data") ?: return) ?: return
        MmsDownloader.start(context, n)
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

    fun start(ctx: Context, n: MmsNotification) {
        val id = UUID.randomUUID().toString().replace("-", "")
        val out = downloadFile(ctx, id)
        var uri: Uri? = null
        try {
            check(out.parentFile?.let { it.isDirectory || it.mkdirs() } == true)
            check(out.createNewFile())
            val content = FileProvider.getUriForFile(ctx, "${ctx.packageName}.mms-download", out)
            uri = content
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            ctx.grantUriPermission("com.android.phone", content, flags)
            val callback = Intent(ctx, MmsDownloadedReceiver::class.java).setAction(ACTION_DONE)
                .setData(Uri.Builder().scheme("victorsms").authority("mms-download").appendPath(id).build())
            val done = PendingIntent.getBroadcast(ctx, 0, callback, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT)
            val sms = if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(SmsManager::class.java) else @Suppress("DEPRECATION") SmsManager.getDefault()
            checkNotNull(sms).downloadMultimediaMessage(ctx, n.contentLocation, content, null, done)
        } catch (_: Exception) {
            uri?.let { runCatching { ctx.revokeUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) } }
            out.delete()
        }
    }
}

/** A failed decode or provider write preserves the bounded raw PDU. The callback is explicit and keyed by a generated id. */
class MmsDownloadedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != MmsDownloader.ACTION_DONE) return
        val data = intent.data?.takeIf { it.scheme == "victorsms" && it.authority == "mms-download" } ?: return
        val id = data.pathSegments.singleOrNull()?.takeIf(MmsDownloader::validDownloadId) ?: return
        val src = MmsDownloader.downloadFile(context, id)
        try {
            if (resultCode == android.app.Activity.RESULT_OK && src.length() in 1..MmsRetrieve.MAX_PDU_BYTES.toLong()) {
                val pdu = src.inputStream().use { it.readNBytesCompat(MmsRetrieve.MAX_PDU_BYTES + 1) }
                if (pdu.size > MmsRetrieve.MAX_PDU_BYTES) return
                val inserted = runCatching { MmsRetrieve.parse(pdu)?.let { MmsStore.insertInbox(context, it) } }.getOrNull() != null
                if (!inserted) {
                    // Keep the original staged file if saving the recovery copy fails.
                    val recovery = File(MmsDownloader.dir(context), "$id.pdu")
                    if (runCatching { recovery.writeBytes(pdu) }.isFailure) return
                }
            }
            src.delete()
        } catch (_: Exception) {
            // Keep the staged file for diagnostics/recovery rather than crashing the receiver.
        } finally {
            runCatching {
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.mms-download", src)
                context.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
        }
    }

    private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (out.size() < max) {
            val n = read(buffer, 0, minOf(buffer.size, max - out.size()))
            if (n < 0) break
            if (n == 0) {
                val one = read()
                if (one < 0) break
                out.write(one)
            } else out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }
}
