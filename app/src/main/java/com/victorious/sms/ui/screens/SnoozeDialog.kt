package com.victorious.sms.ui.screens

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.victorious.sms.sms.SnoozeAlarms
import com.victorious.sms.ui.theme.CharcoalSurface
import com.victorious.sms.ui.theme.Cyan
import com.victorious.sms.ui.theme.Magenta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

/** Snooze choices: label to absolute time. "Tonight 6 PM" only while it is still ahead. */
internal fun snoozeChoices(now: Long): List<Pair<String, Long>> {
    fun at(daysAhead: Int, hour: Int): Long = Calendar.getInstance().apply {
        timeInMillis = now; add(Calendar.DAY_OF_YEAR, daysAhead); set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    val out = ArrayList<Pair<String, Long>>()
    out.add("1 hour" to now + 3_600_000L)
    val tonight = at(0, 18)
    if (tonight > now + 60_000L) out.add("Tonight 6 PM" to tonight)
    out.add("Tomorrow 8 AM" to at(1, 8))
    out.add("Next week" to now + 7 * 24 * 3_600_000L)
    return out
}

/** "Muted until …", or "Muted until you unmute" for a mute with no end (roadmap 10a). */
internal fun muteLabel(untilMs: Long): String =
    if (untilMs == com.victorious.sms.sms.MutedChats.ALWAYS) "Muted until you unmute." else "Muted until " + snoozeWhen(untilMs) + "."

internal fun snoozeWhen(ts: Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ts))

/** Asks until when to snooze a chat, or offers to unsnooze it. Snoozing only hides and silences the chat; nothing is sent. */
@Composable
fun SnoozeDialog(
    inboxKey: String, title: String, snoozedUntil: Long?, onClose: () -> Unit, onChanged: (String) -> Unit,
    /** Set from the Inbox only (roadmap 8d): null hides the pin button, as inside a chat. */
    pinned: Boolean? = null, onTogglePin: () -> Unit = {},
    /** Set from the Inbox only (roadmap 9e): null hides the archive button. */
    archived: Boolean? = null, onToggleArchive: () -> Unit = {},
    /** Set from the Inbox only (roadmap 10a): false hides the mute buttons. [onMute] gets an end time, or null to unmute. */
    /** Set from the Inbox only (roadmap 10b): null hides the button. */
    unreadAction: MarkedUnread.Action? = null, onUnreadAction: (MarkedUnread.Action) -> Unit = {},
    canMute: Boolean = false, mutedUntil: Long? = null, onMute: (Long?) -> Unit = {},
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    var showMute by remember { mutableStateOf(false) }
    fun snooze(until: Long) = scope.launch {
        val r = withContext(Dispatchers.IO) { runCatching { SnoozeAlarms.snooze(ctx, inboxKey, until) } }
        r.fold({ onChanged("Snoozed until " + snoozeWhen(it.untilMs) + "."); onClose() }, { error = it.message ?: "The chat could not be snoozed." })
    }
    fun unsnooze() = scope.launch {
        val r = withContext(Dispatchers.IO) { runCatching { SnoozeAlarms.unsnooze(ctx, inboxKey) } }
        r.fold({ onChanged("Unsnoozed."); onClose() }, { error = it.message ?: "The chat could not be unsnoozed." })
    }
    fun pick() {
        val now = Calendar.getInstance()
        DatePickerDialog(ctx, { _, y, mo, d ->
            TimePickerDialog(ctx, { _, h, mi ->
                val c = Calendar.getInstance().apply { set(y, mo, d, h, mi, 0); set(Calendar.MILLISECOND, 0) }
                snooze(c.timeInMillis)
            }, now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE), android.text.format.DateFormat.is24HourFormat(ctx)).show()
        }, now.get(Calendar.YEAR), now.get(Calendar.MONTH), now.get(Calendar.DAY_OF_MONTH)).show()
    }
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = CharcoalSurface,
        title = { Text(if (snoozedUntil != null) "Snoozed chat" else "Snooze chat", color = Cyan) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, color = MaterialTheme.colorScheme.onBackground, fontSize = 13.sp)
                if (pinned != null) TextButton(onClick = onTogglePin) { Text(if (pinned) "Unpin" else "Pin to top", color = Cyan) }
                if (archived != null) TextButton(onClick = onToggleArchive) { Text(if (archived) "Move to Inbox" else "Archive", color = Cyan) }
                unreadAction?.let { a -> TextButton(onClick = { onUnreadAction(a) }) { Text(a.label, color = Cyan) } }
                if (canMute) {
                    if (mutedUntil != null) {
                        Text(muteLabel(mutedUntil), color = MaterialTheme.colorScheme.onBackground, fontSize = 12.sp)
                        TextButton(onClick = { onMute(null) }) { Text("Unmute", color = Magenta) }
                    } else if (!showMute) {
                        TextButton(onClick = { showMute = true }) { Text("Mute alerts…", color = Cyan) }
                    } else {
                        Text("Keep this chat in the Inbox but post no alerts for:", color = MaterialTheme.colorScheme.onBackground, fontSize = 12.sp)
                        com.victorious.sms.sms.MutedChats.choices(System.currentTimeMillis()).forEach { (label, at) ->
                            TextButton(onClick = { onMute(at) }) { Text("Mute " + label.replaceFirstChar { it.lowercase() }, color = Cyan) }
                        }
                    }
                }
                if (snoozedUntil != null) {
                    Text("Snoozed until " + snoozeWhen(snoozedUntil) + ".", color = MaterialTheme.colorScheme.onBackground, fontSize = 12.sp)
                    TextButton(onClick = { unsnooze() }) { Text("Unsnooze now", color = Magenta) }
                    Text("Or snooze until:", color = MaterialTheme.colorScheme.onBackground, fontSize = 12.sp)
                } else {
                    Text("Take this chat out of the Inbox and keep it quiet until:", color = MaterialTheme.colorScheme.onBackground, fontSize = 12.sp)
                }
                snoozeChoices(System.currentTimeMillis()).forEach { (label, at) -> TextButton(onClick = { snooze(at) }) { Text(label, color = Cyan) } }
                TextButton(onClick = { pick() }) { Text("Pick a time…", color = Cyan) }
                error?.let { Text(it, color = Magenta, fontSize = 12.sp) }
                Text("A new message does not end a snooze. Nothing is sent.", color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f), fontSize = 11.sp)
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel", color = Cyan) } },
    )
}

/** Inbox key of a Matrix room; the Inbox and the room screen must agree on it so a snooze applies to both. */
internal fun matrixInboxKey(accountId: String, roomId: String): String = "mx:$accountId:$roomId"

/** Inbox key of an email conversation; same key as `InboxEntry.Mail`. */
internal fun mailInboxKey(accountId: String, threadKey: String): String =
    "mail:" + com.victorious.mail.ConversationKey(com.victorious.mail.Transport.EMAIL, accountId, threadKey).encode()

/**
 * Header button (and its dialog) that snoozes the chat with [inboxKey] from inside its own screen. Same store and dialog as the
 * Inbox long-press; snoozing only hides and silences the chat, nothing is sent.
 */
@Composable
fun SnoozeHeaderButton(inboxKey: String, title: String) {
    val ctx = LocalContext.current
    var show by remember { mutableStateOf(false) }
    var until by remember { mutableStateOf<Long?>(null) }
    val rev by SnoozeAlarms.revisions.collectAsState()
    LaunchedEffect(inboxKey, rev) {
        until = withContext(Dispatchers.IO) { SnoozeAlarms.active(ctx).firstOrNull { it.key == inboxKey }?.untilMs }
    }
    TextButton(onClick = { show = true }) { Text(if (until != null) "Snoozed" else "Snooze", color = Cyan) }
    if (show) {
        SnoozeDialog(inboxKey, title, until, onClose = { show = false },
            onChanged = { android.widget.Toast.makeText(ctx, it, android.widget.Toast.LENGTH_SHORT).show() })
    }
}
