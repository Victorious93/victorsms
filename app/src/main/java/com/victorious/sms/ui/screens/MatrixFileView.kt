package com.victorious.sms.ui.screens

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.victorious.sms.matrix.ReceivedFileOpener
import com.victorious.sms.matrix.ReceivedFiles
import com.victorious.sms.ui.theme.CharcoalSurface
import com.victorious.sms.ui.theme.Cyan
import com.victorious.sms.ui.theme.Magenta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.matrix.rustcomponents.sdk.MediaSource

/**
 * Open and Save buttons for something another person sent in a Matrix chat. Nothing is downloaded until one is
 * tapped. Open hands one staged copy to an app the owner picks; Save writes it where the owner chooses. Programs and
 * app installers are offered Save only.
 */
@Composable
fun ReceivedFileActions(accountId: String, source: MediaSource, name: String, statedMime: String?, statedBytes: Long?) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val safe = remember(name) { ReceivedFiles.safeName(name) }
    val mime = remember(statedMime, safe) { ReceivedFiles.safeMime(statedMime, safe) }
    val risky = remember(safe, statedMime) { ReceivedFiles.isRisky(safe, statedMime) }
    val tooLarge = !ReceivedFiles.downloadAllowed(statedBytes)
    var busy by remember(source) { mutableStateOf(false) }
    var note by remember(source) { mutableStateOf<String?>(null) }
    val saveTo = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(mime)) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true; note = "Downloading…"
        scope.launch {
            val bytes = withContext(Dispatchers.IO) { ReceivedFileOpener.download(ctx, accountId, source, statedBytes) }
            note = if (bytes == null) "The file could not be downloaded." else withContext(Dispatchers.IO) {
                runCatching { ReceivedFileOpener.save(ctx, uri, bytes); "Saved." }.getOrElse { it.message ?: "The file could not be saved." }
            }
            busy = false
        }
    }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!risky) TextButton(enabled = !busy && !tooLarge, onClick = {
                busy = true; note = "Downloading…"
                scope.launch {
                    val bytes = withContext(Dispatchers.IO) { ReceivedFileOpener.download(ctx, accountId, source, statedBytes) }
                    note = if (bytes == null) "The file could not be downloaded." else {
                        val staged = withContext(Dispatchers.IO) { runCatching { ReceivedFileOpener.openIntent(ctx, safe, statedMime, bytes) } }
                        staged.fold(
                            onSuccess = { intent ->
                                try { ctx.startActivity(intent); null } catch (_: ActivityNotFoundException) { "No app on this phone opens this kind of file. Use Save." }
                            },
                            onFailure = { it.message ?: "The file could not be opened." },
                        )
                    }
                    busy = false
                }
            }) { Text("Open", color = Cyan, fontSize = 13.sp) }
            TextButton(enabled = !busy && !tooLarge, onClick = { saveTo.launch(safe) }) { Text("Save", color = Cyan, fontSize = 13.sp) }
        }
        when {
            tooLarge -> Text("Too large to download here (over 25 MB).", color = Magenta, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 8.dp))
            risky && note == null -> Text("Apps and programs can only be saved, not opened from a chat.", color = Color.Gray, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 8.dp))
        }
        note?.let { Text(it, color = if (it == "Saved." || it == "Downloading…") Cyan else Magenta, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 8.dp)) }
    }
}

/** A file or video someone sent in a Matrix chat: its name and size, then Open and Save. */
@Composable
fun MatrixFileView(accountId: String, source: MediaSource, name: String, statedMime: String?, statedBytes: Long?, video: Boolean, modifier: Modifier = Modifier) {
    Column(modifier.widthIn(max = 300.dp).background(CharcoalSurface, RoundedCornerShape(12.dp)).padding(start = 10.dp, top = 8.dp, end = 4.dp)) {
        Text(ReceivedFiles.label(name, statedBytes, video), color = Cyan, fontSize = 13.sp)
        ReceivedFileActions(accountId, source, name, statedMime, statedBytes)
    }
}
