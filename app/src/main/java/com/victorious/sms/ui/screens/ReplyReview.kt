package com.victorious.sms.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.victorious.sms.assist.ChatMsg
import com.victorious.sms.assist.PcLlm
import com.victorious.sms.assist.PcSettings
import com.victorious.sms.assist.PersonaStore
import com.victorious.sms.assist.ReplyHistory
import com.victorious.sms.sms.SmsMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class Replay(val destination: PcLlm.Destination, val messages: List<ChatMsg>)

/** No composer, send callback, persistent history cache or automatic inference. */
@Composable
internal fun ReplyReview(messages: List<SmsMessage>) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }) { Text("Review sent replies") }
    if (!open) return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings = remember { PcSettings(ctx) }
    val persona = remember { PersonaStore(ctx) }
    val rows = remember(messages) { messages.asReversed().filter(ReplyHistory::candidate) }
    var selected by remember { mutableStateOf<SmsMessage?>(null) }
    val target = selected
    var example by remember(target) { mutableStateOf(target?.body.orEmpty()) }
    var preview by remember(target) { mutableStateOf<Replay?>(null) }
    var prediction by remember(target) { mutableStateOf("") }
    var notice by remember(target) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var saved by remember(target) { mutableStateOf(false) }

    Dialog(onDismissRequest = { open = false }) {
        Surface(shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxWidth().fillMaxHeight(0.86f).padding(16.dp)) {
                Text(if (target == null) "Sent SMS" else "Review reply", style = MaterialTheme.typography.titleLarge)
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (target == null) {
                        item { Text("Only choose messages you personally wrote. Nothing is added automatically.") }
                        if (rows.isEmpty()) item { Text("No eligible sent messages in this thread.") }
                        items(rows) { row ->
                            OutlinedButton(onClick = { selected = row }, modifier = Modifier.fillMaxWidth()) {
                                Text(row.body.take(240), maxLines = 3)
                            }
                        }
                    } else if (target !in rows) {
                        item { Text("This message changed or was removed. Pick another reply.") }
                    } else {
                        item {
                            Text("Your original reply", style = MaterialTheme.typography.labelLarge)
                            Text(target.body)
                        }
                        item {
                            Text("Shadow Mode", style = MaterialTheme.typography.titleMedium)
                            Text("Compare a prediction with your original reply. Preview the persona and up to six earlier texts locally first.")
                            if (prediction.isNotEmpty()) {
                                Text("Model reply", style = MaterialTheme.typography.labelLarge)
                                Text(prediction)
                            }
                            if (preview == null && prediction.isEmpty() && !saved) {
                                OutlinedButton(onClick = {
                                    val model = settings.pinnedModel
                                    val prompt = ReplyHistory.replay(messages, target, persona.text())
                                    notice = when {
                                        model == null || settings.pinnedUrl != settings.llmUrl ->
                                            "Choose a PC model in Assistant & persona first."
                                        prompt == null -> "No earlier context, or the reply already appears in the examples or earlier texts."
                                        else -> {
                                            preview = Replay(PcLlm.Destination(settings.llmUrl, model), prompt)
                                            ""
                                        }
                                    }
                                }) { Text("Preview test") }
                            }
                        }
                        val request = preview
                        if (request != null) {
                            item {
                                Text("Review before sharing", style = MaterialTheme.typography.titleMedium)
                                Text(request.destination.model + " · " + request.destination.url)
                                Text("The following text goes to this server when you run the test. No SMS will be sent.")
                            }
                            items(request.messages.flatMap { it.content.chunked(1500) }) { chunk -> Text(chunk) }
                            item {
                                Button(enabled = !busy, onClick = {
                                    busy = true
                                    notice = ""
                                    scope.launch {
                                        try {
                                            prediction = withContext(Dispatchers.IO) {
                                                PcLlm.chat(settings, request.messages, request.destination)
                                            }
                                            preview = null
                                        } catch (cancel: CancellationException) {
                                            throw cancel
                                        } catch (e: Exception) {
                                            notice = if (e is com.victorious.sms.assist.LocalOnlyException) com.victorious.sms.assist.LocalOnlyMode.MESSAGE
                                                else "Test failed. Check your PC and selected model."
                                            preview = null
                                        } finally { busy = false }
                                    }
                                }) { Text(if (busy) "Testing…" else "Run on selected PC") }
                                TextButton(enabled = !busy, onClick = { preview = null }) { Text("Cancel preview") }
                            }
                        }
                        item { if (notice.isNotBlank()) Text(notice) }
                        if (request == null && !saved) item {
                            Text("Teach my style", style = MaterialTheme.typography.titleMedium)
                            Text("Remove secrets and personal details. This example can be used across contacts and shared with your PC in future drafts.")
                            OutlinedTextField(example, { example = it }, label = { Text("Example to keep") },
                                supportingText = { Text("${example.trim().length} / 2000") }, maxLines = 6)
                            Button(enabled = example.trim().length in 1..2000 && !busy, onClick = {
                                notice = runCatching { persona.addExample(example) }.fold(
                                    onSuccess = { saved = true; "Added to the active persona on this device." },
                                    onFailure = { "Could not add this reply. Check available space and persona size." }
                                )
                            }) { Text("Add edited example") }
                        }
                    }
                }
                Row {
                    if (target != null) TextButton(enabled = !busy, onClick = { selected = null }) { Text("Back") }
                    TextButton(onClick = { open = false }) { Text("Close") }
                }
            }
        }
    }
}
