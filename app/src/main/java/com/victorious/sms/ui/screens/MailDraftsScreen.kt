package com.victorious.sms.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.victorious.sms.mail.MailDb
import com.victorious.sms.mail.MailRepository
import com.victorious.sms.ui.theme.CharcoalSurface
import com.victorious.sms.ui.theme.Cyan
import com.victorious.sms.ui.theme.Magenta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/** Saved mail drafts, newest first. Tap a draft to continue it; Delete asks first. Nothing is sent from here. */
@Composable
fun MailDraftsScreen(onOpen: (draftId: String) -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val repo = remember { MailRepository.get(ctx) }
    val scope = rememberCoroutineScope()
    var drafts by remember { mutableStateOf<List<MailDb.DraftSummary>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<MailDb.DraftSummary?>(null) }
    fun refresh() {
        scope.launch {
            drafts = withContext(Dispatchers.IO) { runCatching { repo.db.draftSummaries() }.getOrDefault(emptyList()) }
            loaded = true
        }
    }
    LaunchedEffect(Unit) { refresh() }
    Page("Drafts", actions = { TextButton(onClick = onBack) { Text("Back", color = Cyan) } }) {
        LazyColumn(Modifier.fillMaxSize()) {
            if (loaded && drafts.isEmpty()) item { Text("No saved drafts.", color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.padding(24.dp)) }
            items(drafts, key = { it.id }) { d ->
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).background(CharcoalSurface, RoundedCornerShape(8.dp))
                        .clickable { onOpen(d.id) }.padding(12.dp),
                ) {
                    Text(if (d.to.isEmpty()) "(No recipients)" else d.to.joinToString(", "), color = Cyan, fontSize = 13.sp, maxLines = 1)
                    Text(d.subject.ifBlank { "(No subject)" }, color = MaterialTheme.colorScheme.onBackground, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    if (d.snippet.isNotEmpty()) Text(d.snippet, color = MaterialTheme.colorScheme.onBackground, fontSize = 12.sp, maxLines = 2)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(d.updatedMs)), color = Cyan, fontSize = 11.sp, modifier = Modifier.weight(1f))
                        if (d.attachmentCount > 0) Text(if (d.attachmentCount == 1) "1 attachment" else d.attachmentCount.toString() + " attachments", color = Cyan, fontSize = 11.sp, modifier = Modifier.padding(end = 8.dp))
                        TextButton(onClick = { confirm = d }) { Text("Delete", color = Magenta) }
                    }
                    d.problem?.let { Text(it, color = Magenta, fontSize = 12.sp) }
                }
            }
        }
    }
    confirm?.let { d ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Delete this draft?") },
            text = { Text("The draft and its saved attachments will be removed from this phone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    scope.launch { withContext(Dispatchers.IO) { runCatching { repo.db.deleteDraft(d.id) } }; refresh() }
                }) { Text("Delete", color = Magenta) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel", color = Cyan) } },
        )
    }
}
