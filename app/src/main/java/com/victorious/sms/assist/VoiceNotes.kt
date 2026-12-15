package com.victorious.sms.assist

import android.content.Context
import com.victorious.sms.atrest.AtRest
import java.io.File
import java.io.FileNotFoundException

/**
 * Victorious Framework: generated voice notes are kept AES-GCM encrypted in files/voice_notes (same files key as personas).
 * To play or share one, [playable] writes a temporary decrypted copy into the app cache; those copies are removed before the
 * next one is made and at app start ([clearTemporary]). Nothing is ever written to disk unencrypted outside that cache copy.
 */
object VoiceNotes {
    const val MAX_BYTES = 32 * 1024 * 1024

    fun dir(context: Context) = File(context.applicationContext.filesDir, "voice_notes")

    fun save(context: Context, name: String, audio: ByteArray): File {
        require(audio.isNotEmpty() && audio.size <= MAX_BYTES) { "Unexpected audio size." }
        val f = File(dir(context), name)
        AtRest.protectedFiles(context).writeBytes(f, AtRest.Purpose.VOICE_NOTES, audio)
        return f
    }

    /** The decrypted bytes, held in memory only. Throws if the note cannot be read. */
    fun read(context: Context, note: File): ByteArray =
        AtRest.protectedFiles(context.applicationContext).readBytes(note, AtRest.Purpose.VOICE_NOTES) ?: throw FileNotFoundException("voice note missing")

    /** A temporary decrypted copy for the media player or the share sheet. Throws if the note cannot be read. */
    fun playable(context: Context, note: File): File {
        val app = context.applicationContext
        val bytes = read(app, note)
        clearTemporary(app)
        val out = File(tempDir(app), note.name).also { it.parentFile?.mkdirs() }
        out.writeBytes(bytes)
        return out
    }

    fun clearTemporary(context: Context) { tempDir(context.applicationContext).deleteRecursively() }

    // Inside the cache path the file provider already shares (see res/xml/file_paths.xml).
    internal fun tempDir(app: Context) = File(app.cacheDir, "received_attachment_shares/voice")
}
