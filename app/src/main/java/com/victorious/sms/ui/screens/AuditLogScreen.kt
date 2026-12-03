package com.victorious.sms.ui.screens

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.victorious.sms.bridge.AuditEntry
import com.victorious.sms.bridge.AuditTrail
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Date

/** Settings → Remote action log (Victorious Framework). Newest first; shows who asked, what, and what was decided. */
@Composable
fun AuditLogScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val timestamp = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    var rows by remember { mutableStateOf<List<AuditEntry>?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var confirmClear by remember { mutableStateOf(false) }
    LaunchedEffect(context, reload) {
        rows = withContext(Dispatchers.IO) { runCatching { AuditTrail.recent(context) }.getOrDefault(emptyList()) }
    }
    Column(Modifier.fillMaxSize().background(colors.background).safeDrawingPadding()) {
        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("Back") }
            Text("Remote action log", style = MaterialTheme.typography.titleLarge, color = colors.onBackground)
        }
        Text(
            "Requests from other apps and paired phones, and what you decided. It never records phone numbers or message text.",
            modifier = Modifier.padding(horizontal = 16.dp), color = colors.onBackground,
            style = MaterialTheme.typography.bodySmall,
        )
        val shown = rows
        when {
            shown == null -> Text("Loading…", modifier = Modifier.padding(16.dp), color = colors.onBackground)
            shown.isEmpty() -> Text("No remote actions yet.", modifier = Modifier.padding(16.dp), color = colors.onBackground)
            else -> {
                TextButton(onClick = { confirmClear = true }, modifier = Modifier.padding(horizontal = 8.dp)) { Text("Clear log") }
                LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(shown, key = { it.key }) { entry ->
                        OutlinedCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(entry.outcome.replace('_', ' '), style = MaterialTheme.typography.titleMedium, color = colors.primary)
                                Text("${entry.op} from ${entry.source}", color = colors.onSurface)
                                val times = if (entry.count > 1) " (×${entry.count}, latest)" else ""
                                Text(timestamp.format(Date(entry.atMs)) + times, style = MaterialTheme.typography.labelMedium, color = colors.onSurface)
                            }
                        }
                    }
                }
            }
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear the remote action log?") },
            text = { Text("This removes every line shown. It cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    scope.launch {
                        withContext(Dispatchers.IO) { runCatching { AuditTrail.clear(context) } }
                        reload++
                    }
                }) { Text("Clear") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}
