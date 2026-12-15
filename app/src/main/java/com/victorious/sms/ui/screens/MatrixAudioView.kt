package com.victorious.sms.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.victorious.sms.assist.AudioBridge
import com.victorious.sms.assist.AudioPlayback
import com.victorious.sms.matrix.MatrixManager
import com.victorious.sms.ui.theme.CharcoalSurface
import com.victorious.sms.ui.theme.Cyan
import com.victorious.sms.ui.theme.Magenta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.matrix.rustcomponents.sdk.MediaSource

/**
 * An audio or voice message in a Matrix chat (also what a bridged WhatsApp, Telegram or Signal voice note arrives as).
 * It downloads (and, in encrypted rooms, decrypts) only when you tap Play, plays from memory and writes nothing to disk.
 */
@Composable
fun MatrixAudioView(accountId: String, source: MediaSource, statedBytes: Long?, voice: Boolean, millis: Long?, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val manager = remember { MatrixManager.get(ctx) }
    val scope = rememberCoroutineScope()
    val token = remember(source) { Any() }
    var state by remember(source) { mutableStateOf("idle") } // idle, loading, playing, failed, toolarge
    DisposableEffect(token) { onDispose { AudioPlayback.stop(token) } }
    Row(modifier.background(CharcoalSurface, RoundedCornerShape(12.dp)).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton(enabled = state != "loading" && state != "toolarge", onClick = {
            if (state == "playing") { AudioPlayback.stop(token); state = "idle"; return@TextButton }
            if (!AudioBridge.downloadAllowed(statedBytes)) { state = "toolarge"; return@TextButton }
            state = "loading"
            scope.launch {
                val bytes = withContext(Dispatchers.IO) {
                    val client = manager.client(accountId) ?: return@withContext null
                    runCatching { client.getMediaContent(source) }.getOrNull()
                }
                state = when {
                    bytes == null -> "failed"
                    !AudioBridge.downloadAllowed(null, bytes.size) -> "toolarge"
                    AudioBridge.sniff(bytes) == null -> "failed"
                    AudioPlayback.play(token, bytes) { state = "idle" } -> "playing"
                    else -> "failed"
                }
            }
        }) { Text(if (state == "playing") "Stop" else "Play", color = Cyan, fontSize = 13.sp) }
        Text(
            when (state) {
                "loading" -> "Loading…"
                "failed" -> "Audio could not be played"
                "toolarge" -> "Audio is too large to play here"
                else -> AudioBridge.receivedLabel(voice, millis, statedBytes)
            },
            color = if (state == "failed" || state == "toolarge") Magenta else Cyan, fontSize = 12.sp,
            modifier = Modifier.padding(end = 8.dp),
        )
    }
}
