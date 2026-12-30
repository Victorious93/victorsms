package com.victorious.sms.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.victorious.sms.assist.Lesson
import com.victorious.sms.assist.LessonBook
import com.victorious.sms.assist.PersonaStore
import com.victorious.sms.assist.TeachMode
import com.victorious.sms.assist.teachable
import com.victorious.sms.assist.threadStyles
import com.victorious.sms.sms.SmsMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** No send callback or inference client. Pending turns live only in the open screen. */
@Composable
internal fun TeachPanel(thread: Long, messages: List<SmsMessage>, mode: TeachMode, update: (TeachMode) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val pending = remember(mode, messages) { mode.candidates(messages) }
    val learning = mode.session != null
    TextButton(onClick = { open = true }) {
        Text(if (learning) "Teach on · ${pending.size}" else "Teach off")
    }
    val ctx = LocalContext.current
    val book = remember { LessonBook(ctx.applicationContext) }
    var name by remember { mutableStateOf("Personal") }
    if (!open) return
    val scope = rememberCoroutineScope()
    var rows by remember { mutableStateOf<List<Lesson>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    var chosen by remember(mode.session) { mutableStateOf<Long?>(null) }
    val target = pending.firstOrNull { it.receipt?.id == chosen }
    var reply by remember(target) { mutableStateOf(target?.body.orEmpty()) }
    var context by remember(target) { mutableStateOf("") }
    val profile = name.trim()
    val saved = remember(rows, profile) { rows.filter { it.profile == profile } }
    val draftStyle = remember(thread, saved) { threadStyles(thread, saved).firstOrNull() }
    val fixed = saved.firstOrNull { it.thread == thread }?.split
    var exam by remember(profile, fixed) { mutableStateOf(fixed == "exam") }
    var exportRows by remember { mutableStateOf<List<Lesson>?>(null) }
    var remove by remember { mutableStateOf<Lesson?>(null) }
    val currentMode by rememberUpdatedState(mode)

    fun runTask(success: String, done: () -> Unit = {}, operation: () -> List<Lesson>) {
        if (busy) return
        busy = true
        notice = ""
        scope.launch {
            try {
                rows = withContext(Dispatchers.IO) { operation() }
                done()
                notice = success
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                notice = "Check the name and text. Avoid duplicate examples and overlap between sets."
            } catch (_: Exception) {
                notice = "Could not complete the operation. Check device storage and try again."
            } finally { busy = false }
        }
    }
    LaunchedEffect(book) { runTask("") { book.read() } }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val snapshot = exportRows
        exportRows = null
        if (uri != null && !snapshot.isNullOrEmpty()) {
            runTask("Exported reviewed examples. Keep the file private.") {
                val bytes = book.export(snapshot.first().profile, snapshot)
                checkNotNull(ctx.contentResolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
                book.read()
            }
        }
    }

    Dialog(onDismissRequest = { if (!busy) open = false }) {
        Surface(shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxWidth().fillMaxHeight(0.88f).padding(16.dp)) {
                Text("Teach Mode", style = MaterialTheme.typography.titleLarge)
                if (notice.isNotEmpty()) Text(notice, style = MaterialTheme.typography.bodyMedium)
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Review my new replies", Modifier.weight(1f))
                            Switch(learning, { chosen = null; update(mode.learning(it)) }, enabled = !busy)
                        }
                        Text("On this screen only. Turning it off clears pending replies. Saved lessons stay on this phone.")
                    }
                    item {
                        OutlinedTextField(name, { name = it.take(64); notice = "" }, enabled = !busy,
                            label = { Text("Training profile") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Text("Each profile has its own examples. This does not change the active draft persona.")
                    }
                    items(rows.map { it.profile }.distinct().filter { it != profile }) { other ->
                        TextButton(enabled = !busy, onClick = { name = other }) { Text("Switch to $other") }
                    }
                    if (learning && target == null) {
                        item { Text("Only successful SIM texts you type yourself appear here. Drafts and likely secrets are skipped.") }
                        items(pending, key = { it.receipt!!.id }) { row ->
                            val id = row.receipt!!.id
                            Row {
                                OutlinedButton(enabled = !busy, modifier = Modifier.weight(1f),
                                    onClick = { chosen = id; notice = "" }) { Text(row.body.take(120), maxLines = 2) }
                                TextButton(enabled = !busy, onClick = { update(mode.dismiss(id)) }) { Text("Skip") }
                            }
                        }
                    }
                    if (target != null) item {
                        val id = target.receipt!!.id
                        Text("Remove personal details. Describe the incoming situation in your own words.")
                        OutlinedTextField(context, { context = it.take(2000) }, enabled = !busy,
                            label = { Text("Situation") }, maxLines = 4)
                        OutlinedTextField(reply, { reply = it.take(2000) }, enabled = !busy,
                            label = { Text("My edited reply") }, maxLines = 5)
                        if (fixed == null) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Reserve thread for exam", Modifier.weight(1f))
                                Switch(exam, { exam = it }, enabled = !busy)
                            }
                        } else Text("This thread stays in the $fixed set.")
                        val split = if (exam) "exam" else "train"
                        if (context.isNotBlank() && (!teachable(context) || !teachable(reply)))
                            Text("Remove possible codes, numbers or links and check both fields.")
                        Button(enabled = !busy && profile.isNotEmpty() && teachable(context) && teachable(reply),
                            onClick = {
                                val prompt = context
                                val answer = reply
                                runTask("Example saved to $profile.", {
                                    chosen = null
                                    update(currentMode.dismiss(id))
                                }) { book.add(profile, thread, split, prompt, answer) }
                            }) { Text("Approve for $split · $profile") }
                        if (!exam) {
                            Text("For immediate use instead, add just the reply to the active draft persona. It may go to your PC across contacts. This skips the training set.")
                            TextButton(enabled = !busy && teachable(reply), onClick = {
                                val answer = reply
                                val unchanged = rows
                                runTask("Added to the active draft persona.", {
                                    chosen = null
                                    update(currentMode.dismiss(id))
                                }) {
                                    PersonaStore(ctx).addExample(answer)
                                    unchanged
                                }
                            }) { Text("Use reply in drafts only") }
                        }
                        TextButton(enabled = !busy, onClick = { chosen = null }) { Text("Back to replies") }
                    }
                    item {
                        Text("Saved in $profile", style = MaterialTheme.typography.titleMedium)
                        Text("${saved.count { it.split == "train" }} training · ${saved.count { it.split == "exam" }} exam")
                        if (draftStyle != null) {
                            Text("Ready for Draft reply in this SIM thread")
                            Text(draftStyle.guidance)
                            Text("Choose $profile in the PC preview to use this style once. The active persona stays the same.")
                        } else if (fixed != "exam") {
                            Text("Approve at least two training replies here. When a pattern appears, you can use it in Draft reply.")
                        }
                        if (saved.isNotEmpty()) {
                            Text("Export writes all these examples as readable JSONL. Choose private local storage. A cloud folder may sync them.")
                            OutlinedButton(enabled = !busy && exportRows == null, onClick = {
                                exportRows = saved
                                export.launch("reviewed-replies.jsonl")
                            }) { Text("Export $profile for PC") }
                        }
                    }
                    items(saved.asReversed(), key = { it.id }) { lesson ->
                        Text(lesson.split, style = MaterialTheme.typography.labelMedium)
                        Text(lesson.context)
                        Text(lesson.reply)
                        TextButton(enabled = !busy, onClick = { remove = lesson }) { Text("Delete example") }
                    }
                }
                TextButton(enabled = !busy, onClick = { open = false }) { Text("Close") }
            }
        }
    }
    remove?.let { lesson ->
        AlertDialog(onDismissRequest = { remove = null }, title = { Text("Delete this example?") },
            text = { Text("Existing exports and trained models are unchanged.") },
            confirmButton = { TextButton(onClick = {
                remove = null
                runTask("Example deleted.") { book.delete(lesson.id) }
            }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { remove = null }) { Text("Cancel") } })
    }
}
