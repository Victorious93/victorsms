package com.victorious.sms.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.victorious.sms.sms.MmsDownloadFailure
import com.victorious.sms.sms.MmsDownloader
import com.victorious.sms.sms.MmsPendingDownload
import com.victorious.sms.sms.MmsPendingDownloads
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/** The owner-facing words for one failed download. No sender, number, link or content is ever shown. */
internal fun MmsPendingDownload.reasonLabel(now: Long): String = when {
    noAnswer(now) -> "No answer from the download"
    failure == MmsDownloadFailure.NOTHING_RECEIVED -> "Nothing arrived"
    else -> "The carrier or phone reported an error"
}

/**
 * Picture messages that did not download, with "Try again" (one new download, only on a tap) and "Dismiss".
 * Shows nothing when the list is empty.
 */
@Composable
internal fun FailedMmsDownloadsSection(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { MmsPendingDownloads.of(context.applicationContext) }
    var refresh by remember { mutableIntStateOf(0) }
    var rows by remember { mutableStateOf<List<MmsPendingDownload>>(emptyList()) }
    var note by remember { mutableStateOf<String?>(null) }
    val timestamp = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    LaunchedEffect(refresh) {
        rows = withContext(Dispatchers.IO) { runCatching { store.failedDownloads() }.getOrDefault(emptyList()) }
    }
    if (rows.isEmpty() && note == null) return
    val colors = MaterialTheme.colorScheme
    val now = System.currentTimeMillis()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Picture messages that did not download", style = MaterialTheme.typography.titleMedium, color = colors.onBackground)
        Text("The carrier keeps these for a limited time, often a few days. Nothing is retried unless you tap Try again.",
            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.primary) }
        rows.forEach { row ->
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(row.reasonLabel(now), style = MaterialTheme.typography.labelLarge, color = colors.error)
                    Text("Arrived ${timestamp.format(Date(row.firstSeen))} · tried ${row.attempts} " +
                        if (row.attempts == 1) "time" else "times", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    Row {
                        TextButton(onClick = {
                            scope.launch {
                                val started = withContext(Dispatchers.IO) { runCatching { MmsDownloader.retry(context.applicationContext, row.id, store) }.getOrDefault(false) }
                                note = if (started) "Downloading again. It will appear in the conversation if it arrives." else "This download is no longer available."
                                refresh++
                            }
                        }) { Text("Try again") }
                        TextButton(onClick = {
                            scope.launch {
                                withContext(Dispatchers.IO) { runCatching { store.remove(row.id) } }
                                note = null
                                refresh++
                            }
                        }) { Text("Dismiss") }
                    }
                }
            }
        }
    }
}
