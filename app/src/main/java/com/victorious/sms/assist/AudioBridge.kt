package com.victorious.sms.assist

import com.victorious.mail.AttachmentData
import com.victorious.sms.sms.MmsSendPdu
import java.io.File

/**
 * Victorious Framework: the rules for moving a voice note or audio message between channels. Pure logic, no Android calls.
 * Nothing here sends anything; every send is a separate step the owner confirms (the MMS composer's review screen, or the
 * confirm dialog for a Matrix room).
 */
object AudioBridge {
    /** The largest audio file VictorSMS uploads to a Matrix room or downloads to play. */
    const val MATRIX_MAX_BYTES = 20 * 1024 * 1024

    enum class Kind(val mime: String, val ext: String) {
        WAV("audio/wav", "wav"), MP3("audio/mpeg", "mp3"), M4A("audio/mp4", "m4a"), AMR("audio/amr", "amr"), OGG("audio/ogg", "ogg"),
    }

    sealed interface Check {
        data class Ok(val kind: Kind) : Check
        data class No(val reason: String) : Check
    }

    /** What the bytes really are, from their header. The file name and any stated type are never trusted. */
    fun sniff(b: ByteArray): Kind? {
        fun at(offset: Int, text: String) = b.size >= offset + text.length && text.indices.all { b[offset + it] == text[it].code.toByte() }
        return when {
            b.size > 12 && at(0, "RIFF") && at(8, "WAVE") -> Kind.WAV
            b.size >= 10 && (at(0, "ID3") || (b[0] == 0xff.toByte() && (b[1].toInt() and 0xe6) == 0xe2)) -> Kind.MP3
            b.size >= 16 && at(4, "ftyp") -> Kind.M4A
            b.size > 6 && at(0, "#!AMR\n") -> Kind.AMR
            b.size > 4 && at(0, "OggS") -> Kind.OGG
            else -> null
        }
    }

    /** A Matrix room takes any of these. Only the size and the header are checked here. */
    fun forMatrix(bytes: ByteArray): Check {
        if (bytes.isEmpty()) return Check.No("The voice note is empty.")
        if (bytes.size > MATRIX_MAX_BYTES) return Check.No("The voice note is larger than 20 MB, which is too big to send to a room.")
        val kind = sniff(bytes) ?: return Check.No("That file is not a recognised audio file.")
        return Check.Ok(kind)
    }

    /** An MMS carries AMR, MP3 or M4A only (the sender checks the header again). The carrier's own size limit is checked when the MMS is prepared. */
    fun forMms(bytes: ByteArray): Check {
        if (bytes.isEmpty()) return Check.No("The voice note is empty.")
        val kind = sniff(bytes) ?: return Check.No("That file is not a recognised audio file.")
        return when (kind) {
            Kind.WAV, Kind.OGG -> Check.No(
                "This voice note is " + kind.ext.uppercase() + ", which an MMS cannot carry. Voice notes are requested from your PC as MP3; " +
                    "if your voice wrapper ignores that, send it to a Matrix room or share it another way.",
            )
            Kind.M4A ->
                if (MmsSendPdu.matchesSignature(MmsSendPdu.Media(kind.mime, bytes))) Check.Ok(kind)
                else Check.No("This M4A file is not a type an MMS can carry. Send it to a Matrix room or share it another way.")
            else -> Check.Ok(kind)
        }
    }

    fun mmsAttachment(bytes: ByteArray): AttachmentData? =
        (forMms(bytes) as? Check.Ok)?.let { AttachmentData("voice-note." + it.kind.ext, it.kind.mime, bytes) }

    /** "0:07", "12:03". Null or negative time gives an empty label. */
    fun durationLabel(millis: Long?): String {
        if (millis == null || millis < 0) return ""
        val s = (millis + 500) / 1000
        return (s / 60).toString() + ":" + (s % 60).toString().padStart(2, '0')
    }

    /** The line shown on a received Matrix audio message, for example "Voice message · 0:07". */
    fun receivedLabel(voice: Boolean, millis: Long?, bytes: Long?): String {
        val parts = ArrayList<String>()
        parts.add(if (voice) "Voice message" else "Audio message")
        durationLabel(millis).takeIf { it.isNotEmpty() }?.let { parts.add(it) }
        if (millis == null && bytes != null && bytes >= 0) parts.add(((bytes + 1023) / 1024).toString() + " KB")
        return parts.joinToString(" · ")
    }

    /** True when a received audio file may be downloaded to play, going by its stated size (unknown size is checked after download). */
    fun downloadAllowed(statedBytes: Long?, actualBytes: Int? = null): Boolean {
        if (statedBytes != null && (statedBytes < 0 || statedBytes > MATRIX_MAX_BYTES)) return false
        return actualBytes == null || actualBytes in 1..MATRIX_MAX_BYTES
    }

    /** The SDK uploads from a file path, so a send makes one short-lived copy here. It is deleted right after the upload and at every app start. */
    fun sendTempDir(cacheDir: File) = File(cacheDir, "matrix_audio_send")

    fun clearSendTemp(cacheDir: File) { sendTempDir(cacheDir).deleteRecursively() }
}
