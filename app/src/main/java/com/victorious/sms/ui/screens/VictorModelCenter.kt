package com.victorious.sms.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.victorious.sms.assist.VictorFiles
import com.victorious.sms.assist.VictorModel
import com.victorious.sms.assist.victorModels
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

private val transferLock = Mutex()

@Composable
internal fun VictorModelCenter(approved: List<String>, selected: String?, select: (String) -> Unit) {
    val context = LocalContext.current.applicationContext
    val store = remember { VictorFiles(File(context.noBackupFilesDir, "victorchat")) }
    val scope = rememberCoroutineScope()
    var expanded by rememberSaveable { mutableStateOf(false) }
    var id by rememberSaveable { mutableStateOf("080-open") }
    val model = victorModels.firstOrNull { it.id == id } ?: victorModels.first()
    var stored by remember { mutableStateOf(emptySet<String>()) }
    var job by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var pending by rememberSaveable { mutableStateOf("") }

    suspend fun refresh() {
        stored = withContext(Dispatchers.IO) {
            transferLock.withLock {
                store.clearParts()
                victorModels.filter { store.present(it) }.map { it.id }.toSet()
            }
        }
    }
    LaunchedEffect(expanded) { if (expanded) refresh() }

    fun runTransfer(item: VictorModel, action: String, uri: Uri? = null) {
        if (job != null) return
        status = ""
        progress = 0
        job = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    transferLock.withLock {
                        val owner = currentCoroutineContext()
                        val update: (Long) -> Unit = { bytes ->
                            owner.ensureActive()
                            progress = (100 * bytes / item.bytes).toInt()
                        }
                        val resolver = context.contentResolver
                        when (action) {
                            "Download" -> store.fetch(item, update)
                            "Import" -> checkNotNull(resolver.openInputStream(requireNotNull(uri))).use {
                                store.install(item, it, update)
                            }
                            "Remove" -> check(store.file(item).delete())
                            "Export" -> {
                                val dest = requireNotNull(uri)
                                check(store.present(item))
                                checkNotNull(resolver.openOutputStream(dest, "wt")).use { out ->
                                    store.file(item).inputStream().use { src ->
                                        val buffer = ByteArray(128 * 1024)
                                        var total = 0L
                                        while (true) {
                                            val n = src.read(buffer)
                                            if (n == -1) break
                                            out.write(buffer, 0, n)
                                            total += n
                                            update(total)
                                        }
                                        check(total == item.bytes)
                                    }
                                }
                            }
                        }
                    }
                }
                status = when (action) {
                    "Remove" -> "Private copy removed."
                    "Export" -> "File exported. Open it in a compatible GGUF app."
                    else -> "Verified and saved privately on this phone."
                }
            } catch (e: CancellationException) {
                status = if (action == "Export") "Cancelled. Discard any incomplete export." else "Cancelled."
                throw e
            } catch (e: Exception) {
                status = when {
                    e.message == "storage" -> "Free up at least ${item.mb + 68} MB and retry."
                    action == "Export" -> "Export failed. Discard any incomplete export."
                    e is IllegalArgumentException -> "File does not match the selected model. Check edition and quantization."
                    else -> "Transfer failed. Check storage, file access or connection and retry."
                }
            } finally {
                job = null
                if (scope.isActive) scope.launch { refresh() }
            }
        }
    }
    fun picked(uri: Uri?, action: String) {
        val item = victorModels.find { it.id == pending }
        pending = ""
        if (item != null && uri != null) runTransfer(item, action, uri)
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { picked(it, "Import") }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
        picked(it, "Export")
    }
    val idle = job == null && pending.isEmpty()
    OutlinedButton(onClick = { expanded = !expanded }, enabled = idle, modifier = Modifier.fillMaxWidth()) {
        Text(if (expanded) "Close VictorChat Model Center" else "VictorChat Model Center")
    }
    if (!expanded) return
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Small chat models", style = MaterialTheme.typography.titleMedium)
            Text("Q4_K_M · Open editions are community modifications. Phone copies are for export. Drafts still use your approved PC model.",
                style = MaterialTheme.typography.bodySmall)
            for (item in victorModels) {
                val saved = if (item.id in stored) " · Saved" else ""
                TextButton(enabled = idle, onClick = { id = item.id; status = "" }) {
                    Text((if (item == model) "✓ " else "") + item.title + " · " + item.mb + " MB" + saved)
                }
            }
            Text(model.filename, style = MaterialTheme.typography.bodyMedium)
            Text("Source · " + model.repo + "\nSHA-256 · " + model.sha, style = MaterialTheme.typography.bodySmall)
            if (job != null) {
                LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                Text("Transfer $progress% · Keep this screen open")
                TextButton(onClick = { job?.cancel() }) { Text("Cancel") }
            } else if (model.id in stored) {
                Row {
                    Button(enabled = idle, onClick = { pending = id; exporter.launch(model.filename) }) { Text("Export") }
                    TextButton(enabled = idle, onClick = { confirm = "Remove" }) { Text("Remove") }
                }
            } else {
                Row {
                    Button(enabled = idle, onClick = { confirm = "Download" }) { Text("Download") }
                    TextButton(enabled = idle, onClick = { pending = id; importer.launch(arrayOf("*/*")) }) { Text("Import") }
                }
            }
            if (status.isNotBlank()) Text(status)
            val matches = approved.filter(model::matches)
            if (matches.isEmpty()) Text("Use Find PC models to check for approved matches.",
                style = MaterialTheme.typography.bodySmall)
            matches.forEach { tag ->
                OutlinedButton(enabled = idle && tag != selected, onClick = { select(tag) }) {
                    Text(if (tag == selected) "Selected on PC · $tag" else "Use PC model · $tag")
                }
            }
        }
    }
    if (confirm.isNotEmpty()) {
        AlertDialog(onDismissRequest = { confirm = "" }, title = { Text("$confirm ${model.title}?") },
            text = { Text(if (confirm == "Download") "Download ${model.mb} MB from Hugging Face? Mobile data charges may apply. Leaving this screen stops the transfer."
                else "Delete this phone's private copy? Exported files and PC models will stay in place.") },
            confirmButton = { TextButton(onClick = { val action = confirm; confirm = ""; runTransfer(model, action) }) { Text(confirm) } },
            dismissButton = { TextButton(onClick = { confirm = "" }) { Text("Cancel") } })
    }
}
