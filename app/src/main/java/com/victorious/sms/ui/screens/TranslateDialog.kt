
package com.victorious.sms.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.victorious.sms.assist.Translation
import com.victorious.sms.assist.Translator
import com.victorious.sms.ui.theme.Charcoal
import com.victorious.sms.ui.theme.CharcoalSurface
import com.victorious.sms.ui.theme.Cyan
import com.victorious.sms.ui.theme.Magenta
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Translate one message, or the draft. Opened only by an owner tap, and the PC is contacted only when the owner taps Translate.
 * The translation is held in this dialog's memory and is gone when it closes. A translated draft reaches the compose box only
 * through "Use in composer"; nothing is ever sent from here.
 */
@Composable
fun TranslateDialog(text: String, draftMode: Boolean, onUse: ((String) -> Unit)?, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var language by remember { mutableStateOf(Translator.defaultLanguage(ctx)) }
    var custom by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    var resultLanguage by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var copied by remember { mutableStateOf(false) }

    fun choose(name: String) {
        language = name
        result = null
        error = null
        copied = false
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = CharcoalSurface,
        titleContentColor = Cyan,
        textContentColor = MaterialTheme.colorScheme.onBackground,
        title = { Text(if (draftMode) "Translate draft" else "Translate message") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Translate into", color = Cyan, fontSize = 12.sp)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Translation.LANGUAGES.forEach { name ->
                        FilterChip(
                            selected = language == name, onClick = { choose(name) }, label = { Text(name, fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = Charcoal, labelColor = Cyan, selectedContainerColor = Cyan, selectedLabelColor = Charcoal,
                            ),
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        custom, { custom = it.take(Translation.MAX_LANGUAGE_CHARS + 10) }, label = { Text("Other language") },
                        singleLine = true, modifier = Modifier.weight(1f),
                    )
                    TextButton(enabled = custom.isNotBlank(), onClick = {
                        when (val c = Translation.checkLanguage(custom)) {
                            is Translation.LanguageCheck.Ok -> { choose(c.name); custom = "" }
                            is Translation.LanguageCheck.No -> error = c.reason
                        }
                    }) { Text("Use", color = Cyan) }
                }
                Text("Target: " + language, color = MaterialTheme.colorScheme.onBackground, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                Text(
                    if (draftMode) "Your draft is sent to your own PC to be translated. Nothing is sent to anyone."
                    else "This message is sent to your own PC to be translated. Nothing else leaves the phone.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp),
                )
                result?.let { r ->
                    Text("Translation (" + resultLanguage + ")", color = Magenta, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
                    Text(
                        r, color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState()).padding(top = 2.dp),
                    )
                }
                if (busy) Text("Translating on your PC…", color = Cyan, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
                error?.let { Text(it, color = Magenta, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp)) }
                if (copied) Text("Copied.", color = Cyan, fontSize = 12.sp)
            }
        },
        confirmButton = {
            Row {
                val shown = result
                if (shown == null) {
                    TextButton(enabled = !busy, onClick = {
                        busy = true; error = null
                        val target = language
                        scope.launch {
                            try {
                                val out = withContext(Dispatchers.IO) { Translator.translate(ctx, text, target) }
                                result = out; resultLanguage = target
                                Translator.saveDefaultLanguage(ctx, target)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Translator.TranslationException) {
                                error = e.message
                            } catch (e: Exception) {
                                error = Translation.errorText(e)
                            } finally { busy = false }
                        }
                    }) { Text("Translate", color = Cyan) }
                } else {
                    TextButton(onClick = {
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Translation", shown))
                        copied = true
                    }) { Text("Copy", color = Cyan) }
                    if (draftMode && onUse != null) TextButton(onClick = { onUse(shown); onDismiss() }) { Text("Use in composer", color = Cyan) }
                    TextButton(enabled = !busy, onClick = { result = null; copied = false }) { Text("Translate again", color = Cyan) }
                }
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Close", color = Magenta) } },
    )
}
