package com.victorious.sms.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.victorious.sms.matrix.MatrixManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.matrix.rustcomponents.sdk.MediaSource

/** Decoded images, kept in memory only (never written to disk by VictorSMS). */
private object MatrixImageCache {
    val bitmaps = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
}

/** Decodes untrusted image bytes with bounds checked first; null for anything not a sane image. */
internal fun decodeBounded(bytes: ByteArray, maxSide: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds) }
    val sample = ImageSampling.inSampleSize(bounds.outWidth, bounds.outHeight, maxSide)
    if (sample == 0) return null
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    return runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) }.getOrNull()
}

/**
 * Downloads (and, for encrypted rooms, decrypts) one image through the Matrix SDK and decodes it. A server thumbnail is
 * tried first for the list; [full] fetches the original, within [ImageSampling.MAX_DOWNLOAD_BYTES].
 */
private suspend fun loadImage(manager: MatrixManager, accountId: String, source: MediaSource, statedBytes: Long?, full: Boolean): Bitmap? {
    val side = if (full) ImageSampling.FULL_SIDE else ImageSampling.LIST_SIDE
    val key = runCatching { source.url() }.getOrDefault("") + "@" + side
    MatrixImageCache.bitmaps.get(key)?.let { return it }
    val client = manager.client(accountId) ?: return null
    val bytes = withContext(Dispatchers.IO) {
        val thumb = if (full) null else runCatching { client.getMediaThumbnail(source, side.toULong(), side.toULong()) }.getOrNull()
        thumb?.takeIf { it.isNotEmpty() && ImageSampling.fullDownloadAllowed(null, it.size) }
            ?: if (ImageSampling.fullDownloadAllowed(statedBytes)) {
                runCatching { client.getMediaContent(source) }.getOrNull()?.takeIf { ImageSampling.fullDownloadAllowed(null, it.size) }
            } else null
    } ?: return null
    val bitmap = withContext(Dispatchers.Default) { decodeBounded(bytes, side) } ?: return null
    MatrixImageCache.bitmaps.put(key, bitmap)
    return bitmap
}

/**
 * An image in a Matrix chat. Tap to see it full screen, for example to scan a bridge's QR code from another phone. The
 * full-screen view (and an image that cannot be shown here) offers Open in another app and Save; [name] and [mime] are
 * the sender's stated file name and type.
 */
@Composable
fun MatrixImageView(accountId: String, source: MediaSource, statedBytes: Long?, modifier: Modifier = Modifier, name: String = "", mime: String? = null) {
    val ctx = LocalContext.current
    val manager = remember { MatrixManager.get(ctx) }
    var bitmap by remember(source) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(source) { mutableStateOf(false) }
    var open by remember(source) { mutableStateOf(false) }
    LaunchedEffect(source) {
        bitmap = loadImage(manager, accountId, source, statedBytes, full = false)
        failed = bitmap == null
    }
    val shown = bitmap
    when {
        shown != null -> Image(
            bitmap = shown.asImageBitmap(), contentDescription = "Image",
            contentScale = ContentScale.Fit, filterQuality = FilterQuality.None,
            modifier = modifier.widthIn(max = 280.dp).heightIn(max = 320.dp).clip(RoundedCornerShape(12.dp)).clickable { open = true },
        )
        failed -> Column(modifier.padding(8.dp)) {
            Text("Image could not be shown here", fontSize = 12.sp, color = Color.Gray)
            ReceivedFileActions(accountId, source, name.ifBlank { "image" }, mime, statedBytes)
        }
        else -> Text("Loading image…", fontSize = 12.sp, color = Color.Gray, modifier = modifier.padding(8.dp))
    }
    if (open) {
        var big by remember(source) { mutableStateOf<Bitmap?>(null) }
        LaunchedEffect(source) { big = loadImage(manager, accountId, source, statedBytes, full = true) ?: bitmap }
        Dialog(onDismissRequest = { open = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().background(Color.Black).clickable { open = false }, contentAlignment = Alignment.Center) {
                (big ?: shown)?.let {
                    // No smoothing: a QR code stays sharp when it is scaled up.
                    Image(it.asImageBitmap(), "Image", contentScale = ContentScale.Fit, filterQuality = FilterQuality.None,
                        modifier = Modifier.fillMaxWidth().padding(16.dp))
                }
                Column(Modifier.align(Alignment.BottomCenter).padding(16.dp).background(Color(0xCC000000), RoundedCornerShape(12.dp)).padding(4.dp)) {
                    ReceivedFileActions(accountId, source, name.ifBlank { "image" }, mime, statedBytes)
                }
            }
        }
    }
}
