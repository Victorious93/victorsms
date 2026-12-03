package com.victorious.sms.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.victorious.sms.bridge.ReviewAudioItem
import com.victorious.sms.sms.MmsPartKind
import com.victorious.sms.sms.MmsThreadItem
import com.victorious.sms.sms.MmsThreadPart
import com.victorious.sms.sms.MmsThreadReader
import com.victorious.sms.ui.theme.CharcoalSurface
import com.victorious.sms.ui.theme.Cyan
import com.victorious.sms.ui.theme.Magenta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One MMS in the thread: its text parts, image thumbnails, audio players and a placeholder for anything else. */
@Composable
internal fun MmsBubble(item: MmsThreadItem, reader: MmsThreadReader) {
    Column(Modifier.background(CharcoalSurface, RoundedCornerShape(12.dp)).padding(10.dp)) {
        if (item.parts.isEmpty()) Text("[MMS: no readable content]", color = MaterialTheme.colorScheme.onSurfaceVariant)
        item.parts.forEach { part ->
            when (part.kind) {
                MmsPartKind.TEXT -> Text(part.text.orEmpty(), color = MaterialTheme.colorScheme.onBackground)
                MmsPartKind.IMAGE -> MmsImagePart(part, reader)
                MmsPartKind.AUDIO -> MmsAudioPart(part, reader)
                MmsPartKind.UNSUPPORTED -> Text("[Unsupported attachment${if (part.name.isNotBlank()) ": ${part.name}" else ""}]",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            }
        }
    }
    item.statusLabel()?.let {
        Text(it + (item.simLabel?.let { s -> " · $s" } ?: ""), fontSize = 12.sp, modifier = Modifier.padding(top = 3.dp),
            color = if (item.box == com.victorious.sms.sms.MmsBox.FAILED) Magenta else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun MmsImagePart(part: MmsThreadPart, reader: MmsThreadReader) {
    var bitmap by remember(part.id) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(part.id) { mutableStateOf(false) }
    var open by remember(part.id) { mutableStateOf(false) }
    LaunchedEffect(part.id) {
        bitmap = withContext(Dispatchers.IO) { reader.thumbnail(part.id, THUMB_EDGE) }
        failed = bitmap == null
    }
    val b = bitmap
    when {
        b != null -> Image(b.asImageBitmap(), contentDescription = "Picture in message", contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxWidth().heightIn(max = 200.dp).clickable { open = true })
        failed -> Text("[Picture could not be shown]", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        else -> Text("Loading picture…", color = Cyan, fontSize = 13.sp)
    }
    if (open) FullImageDialog(part, reader) { open = false }
}

@Composable
private fun FullImageDialog(part: MmsThreadPart, reader: MmsThreadReader, onClose: () -> Unit) {
    var bitmap by remember(part.id) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(part.id) { bitmap = withContext(Dispatchers.IO) { reader.thumbnail(part.id, FULL_EDGE) } }
    AlertDialog(
        onDismissRequest = onClose,
        text = {
            val b = bitmap
            if (b != null) Image(b.asImageBitmap(), contentDescription = "Picture", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth())
            else Text("Loading picture…", color = Cyan)
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close", color = Cyan) } },
    )
}

@Composable
private fun MmsAudioPart(part: MmsThreadPart, reader: MmsThreadReader) {
    var bytes by remember(part.id) { mutableStateOf<ByteArray?>(null) }
    var failed by remember(part.id) { mutableStateOf(false) }
    LaunchedEffect(part.id) {
        bytes = withContext(Dispatchers.IO) { reader.bytes(part.id, MmsThreadReader.MAX_AUDIO_BYTES) }
        failed = bytes == null
    }
    val data = bytes
    Column(horizontalAlignment = Alignment.Start) {
        when {
            // The same player as the draft review: stops when the screen is left and releases the MediaPlayer.
            data != null -> ReviewAudioItem(data, true, MmsThreadReader.MAX_AUDIO_BYTES) { }
            failed -> Text("[Voice note could not be loaded]", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            else -> Text("Loading voice note…", color = Cyan, fontSize = 13.sp)
        }
    }
}

private const val THUMB_EDGE = 480
private const val FULL_EDGE = 1600
