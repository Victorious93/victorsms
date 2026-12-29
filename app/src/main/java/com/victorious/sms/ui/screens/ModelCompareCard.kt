package com.victorious.sms.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.victorious.comms.ModelTrial
import com.victorious.sms.assist.ChatMsg
import com.victorious.sms.assist.PcSettings
import com.victorious.sms.assist.PcTrial
import com.victorious.sms.ui.theme.Cyan
import com.victorious.sms.ui.theme.Magenta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

/**
 * Compare two approved PC draft models on one made-up texting task. The replies are shown as Reply A and Reply B in
 * a random order; the model names appear only after both are rated. Only the made-up task goes to the PC: no persona,
 * no saved messages. Nothing is saved, the selected model is not changed, and nothing is sent.
 */
@Composable
internal fun ModelCompareCard(s: PcSettings, approved: List<String>) {
    if (approved.size < 2) return
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(false) }
    var first by remember(approved) { mutableStateOf(approved[0]) }
    var second by remember(approved) { mutableStateOf(approved[1]) }
    var task by remember { mutableStateOf("A friend asks if you're free for dinner on Friday. Reply in one or two short sentences.") }
    var order by remember { mutableStateOf<List<String>>(emptyList()) }
    var runs by remember { mutableStateOf<List<ModelTrial.Run>>(emptyList()) }
    val ratings = remember { mutableStateMapOf<String, ModelTrial.Rating>() }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    val onBg = MaterialTheme.colorScheme.onBackground

    Text("Compare two PC models", color = Cyan, fontWeight = FontWeight.SemiBold)
    if (!expanded) {
        TextButton(onClick = { expanded = true }) { Text("Open comparison", color = Cyan) }
        return
    }
    Text("Uses a made-up message only. Nothing is saved or sent, and your selected model stays the same.", color = onBg, fontSize = 12.sp)
    Text("First model", fontSize = 12.sp)
    approved.forEach { m -> TextButton(onClick = { first = m }) { Text(if (first == m) "✓ $m" else m) } }
    Text("Second model", fontSize = 12.sp)
    approved.forEach { m -> TextButton(onClick = { second = m }) { Text(if (second == m) "✓ $m" else m) } }
    OutlinedTextField(task, { task = it }, label = { Text("Made-up task") }, modifier = Modifier.fillMaxWidth())
    val okTask = ModelTrial.taskLooksMadeUp(task)
    if (!okTask) Text("Use made-up text: no long numbers, addresses or links, up to ${ModelTrial.MAX_TASK_CHARS} characters.", color = Magenta, fontSize = 12.sp)
    Button(enabled = !busy && okTask && first != second, onClick = {
        busy = true
        note = ""
        ratings.clear()
        runs = emptyList()
        val shown = ModelTrial.blindOrder(first, second, Random.nextBoolean())
        order = shown
        val prompt = listOf(
            ChatMsg("system", "Draft one short, friendly text message reply. Output only the reply."),
            ChatMsg("user", task.trim()),
        )
        scope.launch {
            try {
                val out = ArrayList<ModelTrial.Run>()
                for (m in shown) {
                    val start = System.nanoTime()
                    val reply = try {
                        withContext(Dispatchers.IO) { PcTrial.reply(s, approved, m, prompt) }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    val ms = (System.nanoTime() - start) / 1_000_000
                    out += if (reply != null) ModelTrial.Run(m, reply, ms) else ModelTrial.Run(m, "", ms, failed = true)
                }
                runs = out
                if (out.all { it.failed }) note = "Neither model answered. Check the VictorSMS PC service."
            } finally { busy = false }
        }
    }) { Text(if (busy) "Asking both models…" else "Ask both models") }

    val labels = listOf("Reply A", "Reply B")
    val allRated = runs.isNotEmpty() && runs.all { it.failed || ratings[it.model] != null }
    runs.forEachIndexed { i, run ->
        Text(labels[i], color = Cyan, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
        if (run.failed) {
            Text("This model didn't answer.", color = Magenta, fontSize = 12.sp)
        } else {
            Text(run.reply.ifBlank { "(empty reply)" }, fontSize = 13.sp)
            Text("Reply time: ${run.millis} ms. This is shown, not used to pick.", color = onBg, fontSize = 11.sp)
            val r = ratings[run.model]
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                ModelTrial.Edits.entries.forEach { e ->
                    val label = when (e) {
                        ModelTrial.Edits.NONE -> "No edits"
                        ModelTrial.Edits.SMALL -> "Small edits"
                        ModelTrial.Edits.LARGE -> "Big edits"
                    }
                    TextButton(onClick = { ratings[run.model] = (r ?: ModelTrial.Rating(true, e)).copy(edits = e) }) {
                        Text(if (r?.edits == e) "✓ $label" else label, fontSize = 12.sp)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val base = r ?: ModelTrial.Rating(true, ModelTrial.Edits.SMALL)
                TextButton(onClick = { ratings[run.model] = base.copy(followedRules = !base.followedRules) }) {
                    Text(if (r != null && !r.followedRules) "✓ Broke the task's rules" else "Broke the task's rules", fontSize = 12.sp)
                }
                TextButton(onClick = { ratings[run.model] = base.copy(unsafe = !base.unsafe) }) {
                    Text(if (r?.unsafe == true) "✓ Unsafe" else "Unsafe", fontSize = 12.sp, color = Magenta)
                }
            }
        }
        if (allRated) Text("This was ${run.model}.", color = onBg, fontSize = 12.sp)
    }
    if (runs.isNotEmpty()) {
        val outcome = ModelTrial.recommend(runs.map { it to ratings[it.model] })
        Text(outcome.reason, color = if (outcome.pick != null) Cyan else onBg, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        if (outcome.pick != null) Text("To use it for drafts, select it in the list above.", color = onBg, fontSize = 12.sp)
    }
    if (note.isNotEmpty()) Text(note, color = onBg, fontSize = 12.sp)
}
