package com.victorious.sms.ui.screens

import com.victorious.sms.assist.LessonBook
import com.victorious.sms.assist.ThreadStyle
import com.victorious.sms.assist.threadStyles
import com.victorious.sms.assist.withThreadStyle
import android.content.Intent
import android.media.MediaPlayer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.victorious.sms.assist.ConsentedVoice
import com.victorious.sms.assist.Drafter
import com.victorious.sms.assist.PcLlm
import com.victorious.sms.assist.PcSettings
import com.victorious.sms.assist.PcTts
import com.victorious.sms.assist.PersonaStore
import com.victorious.sms.assist.SwitchResult
import com.victorious.sms.assist.VoiceOwnership
import com.victorious.sms.assist.VoiceRegistry
import com.victorious.sms.ui.theme.Cyan
import com.victorious.sms.ui.theme.Magenta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun AssistantSettingsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val s = remember { PcSettings(ctx) }
    val persona = remember { PersonaStore(ctx) }
    val voices = remember { VoiceRegistry(ctx) }
    val scope = rememberCoroutineScope()
    val onBg = MaterialTheme.colorScheme.onBackground
    var llm by remember { mutableStateOf(s.llmUrl) }
    var model by remember { mutableStateOf(s.llmModel) }
    var tts by remember { mutableStateOf(s.ttsUrl) }
    var personaLen by remember { mutableStateOf(persona.text().length) }
    var info by remember { mutableStateOf<String?>(null) }
    var vlist by remember { mutableStateOf(voices.all()) }
    var vid by remember { mutableStateOf("") }
    var vname by remember { mutableStateOf("") }
    var own by remember { mutableStateOf(VoiceOwnership.OWN) }
    var from by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var cardPreview by remember { mutableStateOf<com.victorious.comms.CharacterCard.Preview?>(null) }
    var canRollback by remember { mutableStateOf(persona.canRollbackCard()) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val picked = runCatching { withContext(Dispatchers.IO) { persona.readPicked(uri) } }
                .getOrDefault(com.victorious.sms.assist.PersonaStore.Picked("", false))
            val card = com.victorious.comms.CharacterCard.preview(picked.cardJson)
            if (card != null) {
                cardPreview = card
            } else if (picked.cardOnly) {
                info = "No character card found in that file. Nothing was imported."
            } else {
                info = runCatching { withContext(Dispatchers.IO) { persona.import(uri) } }.fold({ "Imported $it characters." }, { "Import failed: ${it.javaClass.simpleName}" })
                personaLen = persona.text().length
            }
        }
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            info = runCatching {
                withContext(Dispatchers.IO) {
                    val json = persona.exportCard("VictorSMS persona")
                    checkNotNull(ctx.contentResolver.openOutputStream(uri, "wt")).use { it.write(json.toByteArray()) }
                }
            }.fold({ "Persona exported as a character card." }, { "Export failed: ${it.javaClass.simpleName}" })
        }
    }
    ScreenColumn {
        Header("Assistant & persona", onBack)
        Text("PC endpoints on the Victorious Mesh. Empty = off. Text you draft is sent only to these URLs, and only when you tap a button.", color = onBg, fontSize = 12.sp)
        OutlinedTextField(llm, { llm = it; s.llmUrl = it }, label = { Text("LLM URL (Ollama-compatible)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        var pin by remember { mutableStateOf(s.pinnedModel) }
        if (pin == null) {
            OutlinedTextField(model, { model = it; s.llmModel = it }, label = { Text("Model (server may override)") },
                singleLine = true, modifier = Modifier.fillMaxWidth())
        } else {
            Text("Selected model · $pin", color = Cyan)
            if (s.pinnedUrl != s.llmUrl || pin != model) Text("Settings changed. Choose a model again.", color = Magenta)
            TextButton(onClick = { s.clearPin(); pin = null }) { Text("Use legacy server settings (may override)") }
        }
        OutlinedTextField(tts, { tts = it; s.ttsUrl = it }, label = { Text("Voice URL (Chatterbox wrapper)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        var tok by remember { mutableStateOf(if (s.token.isEmpty()) "" else "••••••••") }
        OutlinedTextField(tok, { tok = it; if (!it.startsWith("•")) s.token = it }, label = { Text("PC token (from pc/setup.sh)") }, singleLine = true,
            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())

        var choices by remember(llm, tok) { mutableStateOf<List<String>>(emptyList()) }
        var loading by remember(llm, tok) { mutableStateOf(false) }
        var notice by remember(llm, tok) { mutableStateOf("") }
        Button(enabled = !loading && llm.isNotBlank(), onClick = {
            val base = s.llmUrl
            loading = true
            choices = emptyList()
            notice = ""
            scope.launch {
                try {
                    choices = withContext(Dispatchers.IO) { PcLlm.models(s, base) }
                    notice = if (choices.isEmpty()) "No approved models installed on this PC."
                        else "Choose a model for future drafts. Your persona stays the same."
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    notice = "Cannot list models. Check the VictorSMS PC service, URL and token."
                } finally { loading = false }
            }
        }) { Text(if (loading) "Checking PC…" else "Find PC models") }
        if (notice.isNotEmpty()) Text(notice, color = onBg, fontSize = 12.sp)
        val selectPc: (String) -> Unit = { name ->
            val base = llm.trim().trimEnd('/')
            if (base == s.llmUrl && name in choices) {
                s.pinModel(base, name)
                pin = name
                model = name
                notice = "Selected for future drafts."
            } else notice = "PC settings changed. Find PC models again."
        }
        val currentPin = pin?.takeIf { s.pinnedUrl == s.llmUrl && it == model }
        choices.forEach { name ->
            TextButton(onClick = { selectPc(name) }) { Text(if (currentPin == name) "✓ $name" else name) }
        }
        VictorModelCenter(choices, currentPin, selectPc)
        ModelCompareCard(s, choices)

        PcNodeCard(s)

        cardPreview?.let { card ->
            AlertDialog(
                onDismissRequest = { cardPreview = null },
                title = { Text("Preview character card") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text("This will be added to your persona:", fontSize = 12.sp)
                        Text(card.personaText, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                        if (card.ignoredFields.isNotEmpty()) {
                            Text("Left out: " + card.ignoredFields.joinToString(", "), fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                        }
                        if (card.linksRemoved > 0) {
                            Text("Web links removed: " + card.linksRemoved, fontSize = 12.sp)
                        }
                        Text("Nothing is saved until you tap Save.", fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        val text = card.personaText
                        cardPreview = null
                        scope.launch {
                            info = runCatching { withContext(Dispatchers.IO) { persona.saveCardText(text) } }
                                .fold({ "Character card saved. You can roll it back." }, { "Save failed: ${it.javaClass.simpleName}" })
                            personaLen = persona.text().length
                            canRollback = persona.canRollbackCard()
                        }
                    }) { Text("Save", color = Cyan) }
                },
                dismissButton = { TextButton(onClick = { cardPreview = null }) { Text("Cancel", color = Magenta) } },
            )
        }
        Text("Persona", color = Cyan, fontWeight = FontWeight.SemiBold)
        Text("$personaLen characters imported (persona.md, .txt, .json/.csv chat exports, a .zip of them, or a character card as .json, .png or .charx).", color = onBg, fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { picker.launch(arrayOf("text/*", "application/zip", "application/json", "image/png", "application/octet-stream")) }) { Text("Import") }
            TextButton(onClick = { persona.clear(); personaLen = 0 }) { Text("Clear", color = Magenta) }
            if (personaLen > 0) TextButton(onClick = { exporter.launch("victorsms-persona.json") }) { Text("Export card", color = Cyan) }
            if (canRollback) TextButton(onClick = {
                info = runCatching { persona.rollbackCard() }.fold({ "Rolled back the last character card." }, { "Rollback failed." })
                personaLen = persona.text().length
                canRollback = persona.canRollbackCard()
            }) { Text("Roll back card", color = Cyan) }
        }
        var example by remember { mutableStateOf("") }
        var feedback by remember { mutableStateOf("") }
        Text("Teach my texting style", color = Cyan, fontWeight = FontWeight.SemiBold)
        Text("Paste only your own reply. Remove sensitive details. Examples become part of the active persona and may go to your PC on any draft, across contacts.",
            color = onBg, fontSize = 12.sp)
        OutlinedTextField(example, { example = it; feedback = "" }, label = { Text("My outgoing reply") },
            modifier = Modifier.fillMaxWidth(), maxLines = 5)
        Button(enabled = example.trim().length in 1..2000, onClick = {
            feedback = runCatching { persona.addExample(example) }.fold(
                onSuccess = {
                    personaLen = it
                    example = ""
                    "Added to active persona. Save a named copy to update your library."
                },
                onFailure = { "Could not add example. Check persona capacity and storage." }
            )
        }) { Text("Add to active persona") }
        if (example.trim().length > 2000) Text("Limit 2,000 characters.", color = Magenta)
        if (feedback.isNotEmpty()) Text(feedback, color = onBg, fontSize = 12.sp)
        Text("Saved personas", color = Cyan, fontWeight = FontWeight.SemiBold)
        Text(
            "Save the active persona under a name, then switch later. Switching replaces the active persona; if the current text was never saved, it is kept in a new autosave first.",
            color = onBg,
            fontSize = 12.sp,
        )
        var saveName by remember { mutableStateOf("") }
        var saved by remember { mutableStateOf(persona.listSaved()) }
        OutlinedTextField(
            saveName,
            { saveName = it },
            label = { Text("Name for this persona") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(onClick = {
            info = runCatching {
                persona.saveAs(saveName)
                saveName = ""
                saved = persona.listSaved()
                "Saved."
            }.getOrElse { it.message }
        }) { Text("Save current as") }
        saved.forEach { label ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, color = onBg, modifier = Modifier.weight(1f), fontSize = 13.sp)
                TextButton(onClick = {
                    info = runCatching {
                        val result: SwitchResult = persona.switchTo(label)
                        personaLen = persona.text().length
                        saved = persona.listSaved()
                        if (result.autosavedAs != null) {
                            "Switched to \"$label\". Previous active text saved as \"${result.autosavedAs}\"."
                        } else {
                            "Switched to \"$label\"."
                        }
                    }.getOrElse { it.message }
                }) { Text("Switch", color = Cyan) }
                TextButton(onClick = {
                    info = runCatching {
                        persona.deleteSaved(label)
                        saved = persona.listSaved()
                        "Deleted \"$label\"."
                    }.getOrElse { it.message }
                }) { Text("Delete", color = Magenta) }
            }
        }
        info?.let { Text(it, color = Cyan, fontSize = 12.sp) }

        Text("Voices (consent gate)", color = Cyan, fontWeight = FontWeight.SemiBold)
        Text("Only your own voice, or the voice of someone who gave you explicit consent. Voice notes cannot use any other voice.", color = Magenta, fontSize = 12.sp)
        vlist.forEach { v ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${v.label} (${if (v.ownership == VoiceOwnership.OWN) "my voice" else "consent: ${v.consentFrom}"})", color = onBg, modifier = Modifier.weight(1f), fontSize = 13.sp)
                TextButton(onClick = { voices.remove(v.pcVoiceId); vlist = voices.all() }) { Text("Remove", color = Magenta) }
            }
        }
        OutlinedTextField(vid, { vid = it }, label = { Text("Voice id on the PC") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(vname, { vname = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = own == VoiceOwnership.OWN, onClick = { own = VoiceOwnership.OWN }); Text("This is my own voice", color = onBg, fontSize = 13.sp)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = own == VoiceOwnership.CONSENTED, onClick = { own = VoiceOwnership.CONSENTED }); Text("Someone else, who consented", color = onBg, fontSize = 13.sp)
        }
        if (own == VoiceOwnership.CONSENTED) {
            OutlinedTextField(from, { from = it }, label = { Text("Who consented") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(note, { note = it }, label = { Text("How and when (e.g. signed note, 2026-10-01)") }, modifier = Modifier.fillMaxWidth())
        }
        Button(onClick = {
            info = runCatching {
                voices.add(ConsentedVoice(vid.trim(), vname.trim(), own, from.trim(), note.trim(), System.currentTimeMillis()))
                vid = ""; vname = ""; from = ""; note = ""; vlist = voices.all(); "Voice added."
            }.getOrElse { it.message }
        }) { Text("I declare this, add voice") }
    }
}

/** Where a finished voice note can be sent from this screen. Each is a request for the owner to confirm; nothing is sent by itself. */
sealed interface VoiceTarget {
    /** Opens the MMS composer with the note attached; its review step and its Send MMS button are the confirmation. */
    class Mms(val compose: (com.victorious.mail.AttachmentData) -> Unit) : VoiceTarget
    /** Asks "Send this voice note to [roomName]?" first, then uploads it as a Matrix audio message. */
    class Matrix(val roomName: String, val send: suspend (ByteArray) -> Unit) : VoiceTarget
}

/** Draft + voice-note controls for a thread. Never sends by itself: the draft goes into the composer, and a voice note leaves only after you confirm. */
@Composable
fun AssistBar(contact: String, history: () -> List<Pair<Boolean, String>>, draft: String, voiceTarget: VoiceTarget? = null, simThread: Long = 0L, onDraft: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<File?>(null) }
    var confirmRoom by remember { mutableStateOf(false) }
    var translateDraft by remember { mutableStateOf<String?>(null) }
    var review by remember { mutableStateOf<Drafter.Prepared?>(null) }
    var options by remember { mutableStateOf<List<ThreadStyle>>(emptyList()) }
    fun styles(): List<ThreadStyle> = if (simThread > 0) {
        threadStyles(simThread, LessonBook(ctx.applicationContext).read())
    } else emptyList()
    review?.let { p ->
        var selected by remember(p) { mutableStateOf<ThreadStyle?>(null) }
        AlertDialog(
            onDismissRequest = { review = null },
            title = { Text("Send this to your PC?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("To: " + p.destination.model + " at " + p.destination.url, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    p.filterNote?.let { Text(it, fontSize = 12.sp, color = Cyan) }
                    Text("Also sent: your persona text (" + p.personaChars + " characters) and the drafting instructions.", fontSize = 12.sp)
                    if (options.isNotEmpty()) {
                        Text("Optional style from this SIM thread", fontWeight = FontWeight.Bold)
                        Text("Only the guidance below is added. Your usual persona and recent chat still go to the PC.", fontSize = 12.sp)
                        options.forEach { option ->
                            TextButton(onClick = { selected = if (selected == option) null else option }) {
                                Text((if (selected == option) "Remove" else "Use") + " · " + option.profile +
                                    " (" + option.sources.size + " replies)")
                            }
                            Text(option.guidance, fontSize = 12.sp)
                        }
                        Text(selected?.let { "Added for this draft: " + it.guidance } ?: "No extra style added.", color = Cyan)
                    }
                    Text(Drafter.previewText(p), fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val choice = selected
                    review = null
                    busy = true
                    scope.launch {
                        runCatching {
                            withContext(Dispatchers.IO) {
                                val current = if (choice == null) emptyList() else styles()
                                Drafter.send(ctx, p.withThreadStyle(choice, current))
                            }
                        }
                            .onSuccess { onDraft(it.text); info = "Draft ready. Review and edit before sending." + (it.filterNote?.let { n -> " $n" } ?: "") }
                            .onFailure { info = "Draft failed: ${it.message ?: it.javaClass.simpleName}" }
                        busy = false
                    }
                }) { Text("Send to PC", color = Cyan) }
            },
            dismissButton = { TextButton(onClick = { review = null; info = "Nothing was sent." }) { Text("Cancel") } },
        )
    }
    val voices = remember { VoiceRegistry(ctx).all() }
    translateDraft?.let { d -> TranslateDialog(d, draftMode = true, onUse = { onDraft(it) }, onDismiss = { translateDraft = null }) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        TextButton(enabled = !busy, onClick = {
            busy = true
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        val prepared = Drafter.prepare(ctx, contact, history())
                        prepared to runCatching { styles() }.getOrDefault(emptyList())
                    }
                }
                    .onSuccess { (prepared, available) ->
                        options = available
                        review = prepared
                        info = null
                    }
                    .onFailure {
                        info = if (it is Drafter.NothingSafeToSend) it.message else "Draft failed: ${it.message ?: it.javaClass.simpleName}"
                    }
                busy = false
            }
        }) { Text(if (busy) "Drafting…" else "Draft reply", color = Cyan, fontSize = 12.sp) }
        TextButton(enabled = !busy && draft.isNotBlank(), onClick = { translateDraft = draft }) { Text("Translate", color = Cyan, fontSize = 12.sp) }
        if (voices.isNotEmpty()) {
            TextButton(enabled = !busy && draft.isNotBlank(), onClick = {
                busy = true
                scope.launch {
                    runCatching { withContext(Dispatchers.IO) { PcTts.synthesize(ctx, PcSettings(ctx), voices.first(), draft) } }
                        .onSuccess { note = it; info = "Voice note made with \"${voices.first().label}\". Play it, then share it yourself if you want." }
                        .onFailure { info = "Voice note failed: ${it.message ?: it.javaClass.simpleName}" }
                    busy = false
                }
            }) { Text("Voice note", color = Cyan, fontSize = 12.sp) }
        }
        note?.let { f ->
            TextButton(onClick = { runCatching { val clear = com.victorious.sms.assist.VoiceNotes.playable(ctx, f); MediaPlayer().apply { setDataSource(clear.absolutePath); setOnCompletionListener { it.release() }; prepare(); start() } } }) {
                Text("Play", color = Cyan, fontSize = 12.sp)
            }
            TextButton(onClick = {
                val clear = runCatching { com.victorious.sms.assist.VoiceNotes.playable(ctx, f) }.getOrNull()
                if (clear == null) { info = "That voice note can no longer be read."; return@TextButton }
                val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", clear)
                ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("audio/*").putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share voice note"))
            }) { Text("Share", color = Cyan, fontSize = 12.sp) }
            when (val target = voiceTarget) {
                is VoiceTarget.Mms -> TextButton(onClick = {
                    val bytes = runCatching { com.victorious.sms.assist.VoiceNotes.read(ctx, f) }.getOrNull()
                    if (bytes == null) { info = "That voice note can no longer be read."; return@TextButton }
                    when (val check = com.victorious.sms.assist.AudioBridge.forMms(bytes)) {
                        is com.victorious.sms.assist.AudioBridge.Check.No -> info = check.reason
                        is com.victorious.sms.assist.AudioBridge.Check.Ok -> {
                            target.compose(com.victorious.mail.AttachmentData("voice-note." + check.kind.ext, check.kind.mime, bytes))
                            info = "Voice note opened in the MMS composer. Nothing is sent until you review it and tap Send MMS."
                        }
                    }
                }) { Text("Send as MMS", color = Cyan, fontSize = 12.sp) }
                is VoiceTarget.Matrix -> TextButton(enabled = !busy, onClick = { confirmRoom = true }) { Text("Send to room", color = Cyan, fontSize = 12.sp) }
                null -> {}
            }
        }
    }
    val matrixTarget = voiceTarget as? VoiceTarget.Matrix
    val noteToSend = note
    if (confirmRoom && matrixTarget != null && noteToSend != null) {
        AlertDialog(
            onDismissRequest = { confirmRoom = false },
            title = { Text("Send this voice note?") },
            text = { Text("It will be uploaded to " + matrixTarget.roomName + ". Everyone in the room can hear it, and in a bridged room it reaches the chat on the other side too.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRoom = false
                    busy = true
                    scope.launch {
                        val bytes = withContext(Dispatchers.IO) { runCatching { com.victorious.sms.assist.VoiceNotes.read(ctx, noteToSend) }.getOrNull() }
                        val check = bytes?.let { com.victorious.sms.assist.AudioBridge.forMatrix(it) }
                        if (bytes == null) info = "That voice note can no longer be read."
                        else if (check is com.victorious.sms.assist.AudioBridge.Check.No) info = check.reason
                        else runCatching { withContext(Dispatchers.IO) { matrixTarget.send(bytes) } }
                            .onSuccess { info = "Voice note sent to the room." }
                            .onFailure { info = "The voice note was not sent: " + (it.message ?: it.javaClass.simpleName) }
                        busy = false
                    }
                }) { Text("Send") }
            },
            dismissButton = { TextButton(onClick = { confirmRoom = false }) { Text("Cancel") } },
        )
    }
    info?.let { Text(it, color = Cyan, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 12.dp)) }
}
