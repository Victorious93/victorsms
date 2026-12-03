package com.victorious.sms.bridge

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.MediaDataSource
import android.media.MediaPlayer
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.victorious.sms.sms.MmsSendPdu
import com.victorious.sms.ui.theme.Cyan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Preview the exact stored bytes, not a path or URL supplied by another app. */
internal object MediaReviewPreview {
    private const val MAX_SOURCE_PIXELS = 64_000_000L
    private const val MAX_PREVIEW_EDGE = 1024

    fun sampleSize(width: Int, height: Int): Int? {
        if (width <= 0 || height <= 0 || width.toLong() * height > MAX_SOURCE_PIXELS) return null
        var sample = 1
        while ((maxOf(width, height).toLong() + sample - 1) / sample > MAX_PREVIEW_EDGE) sample *= 2
        return sample
    }

    fun image(bytes: ByteArray): Bitmap? {
        if (bytes.isEmpty() || bytes.size > DraftHandoff.MAX_INLINE_MEDIA) return null
        // Check the signature ourselves: a permissive decoder (including test doubles) is not a format check.
        if (listOf("image/jpeg", "image/png", "image/gif").none { MmsSendPdu.matchesSignature(MmsSendPdu.Media(it, bytes)) }) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val sample = sampleSize(bounds.outWidth, bounds.outHeight) ?: return null
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    /** Local, read-only playback source. Never writes a temporary audio file. */
    class AudioBytes(private val bytes: ByteArray, maxBytes: Int = DraftHandoff.MAX_INLINE_MEDIA) : MediaDataSource() {
        init { require(bytes.isNotEmpty() && bytes.size <= maxBytes) }

        override fun getSize(): Long = bytes.size.toLong()

        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            require(position >= 0 && offset >= 0 && size >= 0 && offset <= buffer.size && size <= buffer.size - offset)
            if (size == 0) return 0
            if (position >= bytes.size) return -1
            val start = position.toInt()
            val count = minOf(size, bytes.size - start)
            bytes.copyInto(buffer, offset, start, start + count)
            return count
        }

        override fun close() = Unit
    }
}

@Composable
internal fun ReviewMediaItem(name: String, mime: String, bytes: ByteArray, enabled: Boolean, onPreviewed: () -> Unit) {
    Column {
        Text("Attachment: $name ($mime, ${bytes.size} bytes)", color = Cyan)
        if (mime.startsWith("image/")) {
            var bitmap by remember(bytes) { mutableStateOf<Bitmap?>(null) }
            var finished by remember(bytes) { mutableStateOf(false) }
            LaunchedEffect(bytes) {
                bitmap = withContext(Dispatchers.IO) { runCatching { MediaReviewPreview.image(bytes) }.getOrNull() }
                finished = true
                if (bitmap != null) onPreviewed()
            }
            val preview = bitmap
            if (preview != null) {
                Image(preview.asImageBitmap(), contentDescription = "Attachment preview: $name",
                    modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp), contentScale = ContentScale.Fit)
            } else {
                Text(if (finished) "Image preview failed. Decline this draft." else "Loading image preview…")
            }
        } else {
            ReviewAudioItem(bytes, enabled, onPreviewed = onPreviewed)
        }
    }
}

@Composable
internal fun ReviewAudioItem(bytes: ByteArray, enabled: Boolean, maxBytes: Int = DraftHandoff.MAX_INLINE_MEDIA, onPreviewed: () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val player = remember(bytes) { arrayOfNulls<MediaPlayer>(1) }
    var active by remember(bytes) { mutableStateOf(false) }
    var status by remember(bytes) { mutableStateOf<String?>(null) }
    fun stop() {
        val current = player[0]
        player[0] = null
        runCatching { current?.release() }
        active = false
    }
    DisposableEffect(bytes, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) stop()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            stop()
        }
    }
    LaunchedEffect(enabled) { if (!enabled) stop() }
    TextButton(enabled = enabled, onClick = {
        if (active) {
            stop()
        } else if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            try {
                val media = MediaPlayer()
                player[0] = media
                active = true
                status = "Preparing audio…"
                media.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                media.setDataSource(MediaReviewPreview.AudioBytes(bytes, maxBytes))
                media.setOnPreparedListener { ready ->
                    if (player[0] === ready) {
                        try {
                            ready.start()
                            status = "Playing audio"
                        } catch (_: Exception) {
                            stop()
                            status = "Audio could not be played."
                        }
                    }
                }
                media.setOnCompletionListener { completed ->
                    if (player[0] === completed) {
                        stop()
                        status = "Playback finished."
                        onPreviewed()
                    }
                }
                media.setOnErrorListener { failed, _, _ ->
                    if (player[0] === failed) {
                        stop()
                        status = "Audio preview failed. Decline this draft."
                    }
                    true
                }
                media.prepareAsync()
            } catch (_: Exception) {
                stop()
                status = "Audio preview failed. Decline this draft."
            }
        }
    }) { Text(if (active) "Stop audio" else "Play attachment") }
    status?.let { Text(it) }
}
