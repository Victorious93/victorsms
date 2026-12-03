package com.victorious.sms.sms

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.Telephony
import com.victorious.sms.bridge.MediaReviewPreview
import java.io.ByteArrayOutputStream
import java.io.IOException

/** What one MMS part is, for the thread view. Unknown kinds are shown as a placeholder, never opened. */
enum class MmsPartKind { TEXT, IMAGE, AUDIO, UNSUPPORTED }

/** [size] is what the provider reports (or -1). [text] is bounded; media bytes are loaded separately, on demand. */
data class MmsThreadPart(val id: Long, val kind: MmsPartKind, val contentType: String, val name: String, val text: String?, val size: Long)

enum class MmsBox { INBOX, SENT, OUTBOX, FAILED }

data class MmsThreadItem(
    val id: Long, val dateMs: Long, val box: MmsBox, val simLabel: String?, val parts: List<MmsThreadPart>,
) {
    val outgoing get() = box != MmsBox.INBOX
    fun statusLabel(): String? = when (box) {
        MmsBox.INBOX -> null
        MmsBox.OUTBOX -> "MMS sending"
        MmsBox.SENT -> "MMS sent · Delivery unconfirmed"
        MmsBox.FAILED -> "MMS failed"
    }
}

/**
 * Reads received and sent MMS for one conversation from the system provider so the thread can show them with the texts.
 * Every read is bounded; nothing is logged; media bytes are only read when a part is shown. Blocked senders are left out.
 */
internal class MmsThreadReader(
    private val context: Context,
    /** Whether a sender is blocked (the same Blocklist as everywhere else). Injected so it can be tested. */
    private val isBlocked: (String) -> Boolean = { a -> runCatching { com.victorious.sms.block.Blocklist(context).decideNumber(a) == com.victorious.sms.block.BlockAction.BLOCK }.getOrDefault(false) },
    private val simLabel: (Int) -> String? = { id -> runCatching { SmsSubscriptions(context).active()?.firstOrNull { it.id == id }?.label }.getOrNull() },
) {
    fun read(threadId: Long, limit: Int = MAX_MESSAGES): List<MmsThreadItem> {
        if (threadId <= 0) return emptyList()
        val cr = context.contentResolver
        val rows = runCatching {
            cr.query(
                Telephony.Mms.CONTENT_URI,
                arrayOf(Telephony.Mms._ID, Telephony.Mms.DATE, Telephony.Mms.MESSAGE_BOX, Telephony.Mms.SUBSCRIPTION_ID),
                "${Telephony.Mms.THREAD_ID} = ? AND ${Telephony.Mms.MESSAGE_BOX} IN (1,2,4,5)", arrayOf(threadId.toString()),
                "${Telephony.Mms.DATE} DESC, ${Telephony.Mms._ID} DESC",
            )?.use { c ->
                buildList { while (c.moveToNext() && size < limit) add(listOf(c.getLong(0), c.getLong(1), c.getLong(2), c.getLong(3))) }
            }
        }.getOrNull().orEmpty()
        return rows.mapNotNull { (id, date, box, sub) ->
            val kind = when (box.toInt()) { 1 -> MmsBox.INBOX; 2 -> MmsBox.SENT; 4 -> MmsBox.OUTBOX; 5 -> MmsBox.FAILED; else -> return@mapNotNull null }
            if (kind == MmsBox.INBOX && sender(id)?.let(isBlocked) == true) return@mapNotNull null
            MmsThreadItem(id, date * 1000, kind, if (kind == MmsBox.INBOX || sub < 0) null else simLabel(sub.toInt()), parts(id))
        }.reversed()
    }

    private fun sender(id: Long): String? = runCatching {
        context.contentResolver.query(Uri.parse("content://mms/$id/addr"), arrayOf(Telephony.Mms.Addr.ADDRESS),
            "${Telephony.Mms.Addr.TYPE} = ?", arrayOf("137"), null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()

    private fun parts(id: Long): List<MmsThreadPart> = runCatching {
        context.contentResolver.query(Uri.parse("content://mms/$id/part"),
            arrayOf(Telephony.Mms.Part._ID, Telephony.Mms.Part.CONTENT_TYPE, Telephony.Mms.Part.NAME, Telephony.Mms.Part.TEXT),
            null, null, "${Telephony.Mms.Part.SEQ} ASC")?.use { c ->
            buildList {
                while (c.moveToNext() && size < MAX_PARTS) {
                    val type = c.getString(1).orEmpty().lowercase().substringBefore(';').trim()
                    if (type == "application/smil") continue
                    val kind = kindOf(type)
                    val name = AttachmentName.clean(c.getString(2))
                    val text = if (kind == MmsPartKind.TEXT) c.getString(3).orEmpty().take(MAX_TEXT_CHARS) else null
                    add(MmsThreadPart(c.getLong(0), kind, type, name, text, -1))
                }
            }
        }
    }.getOrNull().orEmpty()

    /** Reads at most [limit] bytes of one part, or null if it is larger, missing or unreadable. */
    fun bytes(partId: Long, limit: Int): ByteArray? = runCatching {
        require(partId > 0 && limit in 1..MAX_MEDIA_BYTES)
        context.contentResolver.openInputStream(Uri.parse("content://mms/part/$partId"))?.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                if (out.size() + n > limit) throw IOException("too large")
                out.write(buf, 0, n)
            }
            out.toByteArray().takeIf { it.isNotEmpty() }
        }
    }.getOrNull()

    /** A downsampled bitmap (long edge at most [maxEdge]) from a bounded read; null if it is not a real JPEG/PNG/GIF. */
    fun thumbnail(partId: Long, maxEdge: Int): Bitmap? {
        val bytes = bytes(partId, MAX_IMAGE_BYTES) ?: return null
        return decodeImage(bytes, maxEdge)
    }

    companion object {
        const val MAX_MESSAGES = 200
        const val MAX_PARTS = 16
        const val MAX_TEXT_CHARS = 5_000
        const val MAX_IMAGE_BYTES = 4 * 1024 * 1024
        const val MAX_AUDIO_BYTES = 1024 * 1024
        const val MAX_MEDIA_BYTES = MAX_IMAGE_BYTES

        fun kindOf(type: String): MmsPartKind = when {
            type == "text/plain" -> MmsPartKind.TEXT
            type == "image/jpeg" || type == "image/png" || type == "image/gif" -> MmsPartKind.IMAGE
            type == "audio/amr" || type == "audio/mpeg" || type == "audio/mp4" || type == "audio/3gpp" -> MmsPartKind.AUDIO
            else -> MmsPartKind.UNSUPPORTED
        }

        /** Signature-checked and sampled so a hostile image cannot be decoded at full size. */
        fun decodeImage(bytes: ByteArray, maxEdge: Int): Bitmap? {
            if (listOf("image/jpeg", "image/png", "image/gif").none { MmsSendPdu.matchesSignature(MmsSendPdu.Media(it, bytes)) }) return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = MediaReviewPreview.sampleSize(bounds.outWidth, bounds.outHeight) ?: return null
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxEdge) sample *= 2
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        }
    }
}

/** A name that is safe to show: no path, no control characters, bounded. */
internal object AttachmentName {
    fun clean(name: String?): String =
        name.orEmpty().filterNot { it.isISOControl() || it == '/' || it == '\\' }.trim().take(60)
}
