package com.victorious.sms.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.victorious.sms.assist.Lesson
import com.victorious.sms.assist.LessonBook
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** No bridge, activity result to the caller, or inbox access. */
@Composable
internal fun TeachingProgress(onBack: () -> Unit) {
    val app = LocalContext.current.applicationContext
    val book = remember(app) { LessonBook(app) }
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf<List<Lesson>?>(null) }
    var selected by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<List<Lesson>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    fun reload() {
        if (busy || pending != null) return
        selected = null
        data = null
        notice = ""
        busy = true
        scope.launch {
            try {
                data = withContext(Dispatchers.IO) { book.read() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                notice = "Could not read saved lessons. Tap Refresh to try again."
            } finally { busy = false }
        }
    }
    LaunchedEffect(book) { reload() }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val snapshot = pending
        pending = null
        if (uri != null && !snapshot.isNullOrEmpty()) {
            busy = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val bytes = book.export(snapshot.first().profile, snapshot)
                        checkNotNull(app.contentResolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
                    }
                    notice = "Examples exported. Keep the file private."
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    notice = "Export failed. Refresh and check the examples and destination."
                } finally { busy = false }
            }
        }
    }
    val groups = remember(data) { data.orEmpty().groupBy { it.profile } }
    val ready = !busy && pending == null
    Column(Modifier.fillMaxSize().systemBarsPadding().padding(16.dp)) {
        Row {
            TextButton(onClick = onBack) { Text("Back") }
            TextButton(enabled = ready, onClick = { reload() }) { Text("Refresh") }
        }
        Text("Teach Mode progress", style = MaterialTheme.typography.titleLarge)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (notice.isNotEmpty()) Text(notice)
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text("Only replies you approved in Teach Mode appear here. Open a SIM conversation and tap Teach off or Teach on to add or delete examples.")
                if (data?.isEmpty() == true) Text("No approved replies yet.")
            }
            groups.forEach { (name, rows) ->
                val summary = lessonProgress(rows)
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text(name, style = MaterialTheme.typography.titleMedium)
                            Text("${summary.train} training · ${summary.exam} exam")
                            Text(summary.hint)
                            TextButton(enabled = ready, onClick = {
                                selected = if (selected == name) null else name
                                notice = ""
                            }) { Text(if (selected == name) "Hide examples" else "Review examples") }
                        }
                    }
                }
                if (selected == name) {
                    items(rows.asReversed(), key = { it.id }) { row ->
                        Text(row.split, style = MaterialTheme.typography.labelMedium)
                        Text(row.context)
                        Text(row.reply)
                    }
                    if (summary.complete) item {
                        Text("JSONL includes the situations and replies above in readable text. Choose private storage. A cloud folder may sync the file.")
                        OutlinedButton(enabled = ready, onClick = {
                            notice = ""
                            pending = rows
                            try {
                                export.launch("reviewed-replies.jsonl")
                            } catch (_: android.content.ActivityNotFoundException) {
                                pending = null
                                notice = "No document picker is available."
                            }
                        }) { Text("Export $name for PC") }
                    }
                }
            }
        }
    }
}
