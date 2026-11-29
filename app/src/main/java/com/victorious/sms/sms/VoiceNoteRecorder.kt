package com.victorious.sms.sms

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.os.Build
import com.victorious.mail.AttachmentData
import com.victorious.sms.mail.AttachmentInput
import java.io.File

/** Main-thread-owned recorder. No background service, sharing, or sending. */
internal class VoiceNoteRecorder(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var limit = 0

    @Suppress("DEPRECATION")
    fun start(maxBytes: Int, onLimitOrError: () -> Unit) {
        check(recorder == null)
        require(maxBytes in 1_024..MAX_BYTES) { "Not enough space for another recording." }
        require(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            "Microphone permission is required."
        }
        val target = File.createTempFile("voice-note-", ".amr", context.cacheDir)
        file = target
        limit = maxBytes
        try {
            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
            recorder = r
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.AMR_NB)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AMR_NB)
            r.setAudioChannels(1)
            r.setAudioSamplingRate(8000)
            r.setAudioEncodingBitRate(12200)
            r.setOutputFile(target.absolutePath)
            // If the platform reaches its own limit unexpectedly, discard rather than attach a partial recording.
            r.setMaxDuration(MAX_DURATION_MS + 5_000)
            r.setMaxFileSize(maxBytes.toLong())
            r.setOnInfoListener { source, what, _ ->
                if (recorder === source && (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED ||
                        what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED)) onLimitOrError()
            }
            r.setOnErrorListener { source, _, _ -> if (recorder === source) onLimitOrError() }
            r.prepare()
            r.start()
        } catch (e: Exception) {
            cancel()
            throw e
        }
    }

    /** Return a bounded, valid AMR attachment only after a successful stop. Always clean up the private cache. */
    fun finish(): AttachmentData {
        val r = checkNotNull(recorder)
        val target = checkNotNull(file)
        recorder = null
        file = null
        try {
            r.stop()
            r.release()
            require(target.length() in 7L..limit.toLong()) { "Recording is empty or exceeds the attachment limit." }
            val bytes = target.inputStream().use { AttachmentInput.readBounded(it, limit) }
            require(isAmr(bytes)) { "Recording was incomplete." }
            return AttachmentData("voice-note.amr", "audio/amr", bytes)
        } finally {
            runCatching { r.release() }
            target.delete()
        }
    }

    fun cancel() {
        val r = recorder
        recorder = null
        if (r != null) {
            runCatching { r.stop() }
            runCatching { r.release() }
        }
        file?.delete()
        file = null
    }

    companion object {
        const val MAX_DURATION_MS = 60_000
        const val MAX_BYTES = 256 * 1024
        fun isAmr(bytes: ByteArray): Boolean =
            bytes.size > 6 && bytes.copyOfRange(0, 6).contentEquals("#!AMR\n".toByteArray(Charsets.US_ASCII))
    }
}
