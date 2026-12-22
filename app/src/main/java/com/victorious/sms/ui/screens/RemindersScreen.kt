package com.victorious.sms.ui.screens

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.victorious.comms.FollowKind
import com.victorious.comms.FollowState
import com.victorious.comms.FollowUp
import com.victorious.comms.MessageRef
import com.victorious.comms.ReminderPlace
import com.victorious.comms.StoredMessage
import com.victorious.sms.archive.ArchiveRuntime
import com.victorious.sms.sms.FollowUpReminders
import com.victorious.sms.ui.theme.Charcoal
import com.victorious.sms.ui.theme.CharcoalSurface
import com.victorious.sms.ui.theme.Cyan
import com.victorious.sms.ui.theme.Magenta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

private const val HOUR_MS = 3_600_000L

internal fun reminderWhen(ts: Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ts))

/** Choices for "Remind me" on a message: label to absolute time. "Pick a time" is handled separately. */
internal fun messageReminderChoices(now: Long): List<Pair<String, Long>> {
    fun at(daysAhead: Int, hour: Int): Long = Calendar.getInstance().apply {
        timeInMillis = now; add(Calendar.DAY_OF_YEAR, daysAhead); set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    val tonight = at(0, 18)
    val out = ArrayList<Pair<String, Long>>()
    out.add("In 1 hour" to now + HOUR_MS)
    if (tonight > now + 60_000L) out.add("Tonight 6 PM" to tonight)
    out.add("Tomorrow 8 AM" to at(1, 8))
    out.add("Next week" to now + 7 * 24 * HOUR_MS)
    return out
}

/** One saved message on the conversation screen. Long-press offers "Remind me" (a reminder on this message). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SavedMessageRow(conversation: Long, m: StoredMessage, focus: Boolean, onFocused: (Float) -> Unit, onChanged: () -> Unit) {
    var ask by remember(m.id) { mutableStateOf(false) }
    var note by remember(m.id) { mutableStateOf<String?>(null) }
    val base = if (focus) {
        Modifier.fillMaxWidth().padding(vertical = 3.dp).background(CharcoalSurface).border(1.dp, Cyan).padding(6.dp)
    } else Modifier.fillMaxWidth().padding(vertical = 3.dp)
    val mod = (if (focus) base.onGloballyPositioned { onFocused(it.positionInParent().y) } else base).combinedClickable(onLongClick = { ask = true }, onClick = {})
    Column(mod) {
        Text(
            (if (m.direction == com.victorious.comms.Direction.OUT) "You" else m.sender.ifBlank { "Them" }) + " · " + reminderWhen(m.ts) + if (m.origin == "live") "" else " · imported",
            color = Magenta, fontSize = 12.sp,
        )
        Text(m.body, color = MaterialTheme.colorScheme.onBackground)
        note?.let { Text(it, color = Cyan, fontSize = 12.sp) }
    }
    if (ask) {
        val ctx = LocalContext.current
        MessageReminderDialog(
            setAt = { dueAt -> FollowUpReminders.addAtTime(ctx, conversation, m.id, dueAt) },
            onClose = { ask = false },
            onSet = { text -> note = text; onChanged() },
        )
    }
}

/**
 * "Remind me about this message at…" with quick choices and a date/time picker. [setAt] stores the reminder (it runs off the main
 * thread and may throw; its message is shown). Used by saved conversations, the SMS thread and Matrix rooms (roadmap 7b).
 */
@Composable
internal fun MessageReminderDialog(setAt: (Long) -> FollowUp, onClose: () -> Unit, onSet: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    fun set(dueAt: Long) = scope.launch {
        val r = withContext(Dispatchers.IO) { runCatching { setAt(dueAt) } }
        r.fold({ onSet("Reminder set for " + reminderWhen(it.dueAt) + "."); onClose() }, { error = it.message ?: "The reminder could not be set." })
    }
    fun pick() {
        val now = Calendar.getInstance()
        DatePickerDialog(ctx, { _, y, mo, d ->
            TimePickerDialog(ctx, { _, h, mi ->
                val c = Calendar.getInstance().apply { set(y, mo, d, h, mi, 0); set(Calendar.MILLISECOND, 0) }
                set(c.timeInMillis)
            }, now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE), android.text.format.DateFormat.is24HourFormat(ctx)).show()
        }, now.get(Calendar.YEAR), now.get(Calendar.MONTH), now.get(Calendar.DAY_OF_MONTH)).show()
    }
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = CharcoalSurface,
        title = { Text("Remind me", color = Cyan) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Remind me about this message at:", color = MaterialTheme.colorScheme.onBackground, fontSize = 13.sp)
                messageReminderChoices(System.currentTimeMillis()).forEach { (label, at) ->
                    TextButton(onClick = { set(at) }) { Text(label, color = Cyan) }
                }
                TextButton(onClick = { pick() }) { Text("Pick a time…", color = Cyan) }
                error?.let { Text(it, color = Magenta, fontSize = 12.sp) }
                Text("It only reminds you. Nothing is sent.", color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f), fontSize = 11.sp)
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel", color = Cyan) } },
    )
}

/**
 * Open reminders of one SMS thread or Matrix room, as message reference (`sms:12`, `matrix:!r|$e`) to the earliest due time.
 * Refreshed when reminders change; empty for a null [place] or while the saved conversations are locked.
 */
@Composable
internal fun rememberPlaceReminders(place: ReminderPlace?): Map<String, Long> {
    val ctx = LocalContext.current
    val rev by FollowUpReminders.revisions.collectAsState()
    var map by remember(place) { mutableStateOf(emptyMap<String, Long>()) }
    LaunchedEffect(place, rev) {
        map = if (place == null) emptyMap() else withContext(Dispatchers.IO) {
            runCatching { reminderMarks(FollowUpReminders.openForPlace(ctx, place)) }.getOrDefault(emptyMap())
        }
    }
    return map
}

/** Message reference to the earliest due time among [open] reminders (pure, for tests). */
internal fun reminderMarks(open: List<FollowUp>): Map<String, Long> =
    open.mapNotNull { f -> f.messageRef?.let { it to f.dueAt } }.groupBy({ it.first }, { it.second }).mapValues { (_, v) -> v.min() }

/** The "Remind me" dialog for a message in an SMS thread or a Matrix room. */
@Composable
internal fun LiveMessageReminderDialog(ref: MessageRef, place: ReminderPlace, title: String, preview: String, onClose: () -> Unit, onSet: (String) -> Unit) {
    val ctx = LocalContext.current
    MessageReminderDialog(
        setAt = { dueAt -> FollowUpReminders.addForLiveMessage(ctx, ref, place, title, preview, dueAt) },
        onClose = onClose,
        onSet = onSet,
    )
}

private data class ReminderRow(val f: FollowUp, val title: String, val snippet: String?, val present: Boolean)

/** All reminders: upcoming and fired, both "if nobody replied" and message reminders, with Cancel / Dismiss. Read-only otherwise. */
@Composable
fun RemindersScreen(onOpen: (Long, Long?) -> Unit, onOpenPlace: (String) -> Unit = {}, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var rev by remember { mutableIntStateOf(0) }
    var rows by remember { mutableStateOf<List<ReminderRow>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(rev) {
        val r = withContext(Dispatchers.IO) {
            runCatching {
                if (ArchiveRuntime.isLocked()) error("locked")
                val a = ArchiveRuntime.get(ctx).archive
                val fu = com.victorious.comms.FollowUps(a)
                fu.list(200).map { f ->
                    val title = if (f.outsideArchive) f.title else a.conversation(f.conversation)?.title.orEmpty()
                    ReminderRow(f, title, if (f.kind == FollowKind.AT_TIME) fu.snippet(f) else null, fu.messagePresent(f))
                }
            }
        }
        r.fold({ rows = it; problem = null }, { rows = emptyList(); problem = "Reminders cannot be read right now because the saved conversations are locked or unavailable. Nothing was changed." })
    }
    fun finish(uid: String) = scope.launch { withContext(Dispatchers.IO) { runCatching { FollowUpReminders.dismiss(ctx, uid) } }; rev++ }
    val body = MaterialTheme.colorScheme.onBackground
    Column(Modifier.fillMaxSize().background(Charcoal).safeDrawingPadding().padding(16.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text("Reminders", color = Cyan, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = onBack) { Text("Back", color = Cyan) }
        }
        Text("Reminders only remind you. Nothing is sent.", color = body.copy(alpha = 0.7f), fontSize = 12.sp)
        problem?.let { Text(it, color = Magenta, fontSize = 12.sp, modifier = Modifier.padding(vertical = 8.dp)) }
        val list = rows
        when {
            list == null -> Text("Loading…", color = body)
            list.isEmpty() && problem == null -> Text("No reminders. Tap a text or a Matrix message and choose Remind me, long-press a message in a saved conversation, or set a follow-up reminder on a conversation.", color = body, modifier = Modifier.padding(top = 8.dp))
            else -> {
                val upcoming = list.filter { it.f.state.open }
                val finished = list.filter { !it.f.state.open }
                LazyColumn {
                    if (upcoming.isNotEmpty()) item { Text("Upcoming and fired", color = Magenta, modifier = Modifier.padding(top = 8.dp)) }
                    items(upcoming, key = { it.f.uid }) { r -> ReminderItem(r, body, onOpen, onOpenPlace) { finish(r.f.uid) } }
                    if (finished.isNotEmpty()) item { Text("Earlier", color = Magenta, modifier = Modifier.padding(top = 12.dp)) }
                    items(finished, key = { it.f.uid }) { r -> ReminderItem(r, body, onOpen, onOpenPlace, null) }
                }
            }
        }
    }
}

@Composable
private fun ReminderItem(
    r: ReminderRow,
    body: androidx.compose.ui.graphics.Color,
    onOpen: (Long, Long?) -> Unit,
    onOpenPlace: (String) -> Unit,
    onFinish: (() -> Unit)?,
) {
    val f = r.f
    Column(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).background(CharcoalSurface, RoundedCornerShape(8.dp))
            .clickable {
                val place = f.place
                if (place != null) onOpenPlace(place) else onOpen(f.conversation, if (r.present) f.archiveMessageId else null)
            }.padding(8.dp),
    ) {
        Text(r.title.ifBlank { "Conversation" }, color = Cyan, fontWeight = FontWeight.SemiBold)
        val kind = when {
            f.kind != FollowKind.AT_TIME -> "Follow-up reminder (if nobody replied)"
            f.place?.startsWith("matrixroom:") == true -> "Message reminder · Matrix"
            f.outsideArchive -> "Message reminder · text"
            else -> "Message reminder"
        }
        val state = when (f.state) {
            FollowState.WAITING -> "set for " + reminderWhen(f.dueAt)
            FollowState.NOTIFIED -> "reminded " + reminderWhen(f.updated)
            FollowState.ANSWERED -> "a reply arrived, so no reminder was shown"
            FollowState.DISMISSED -> "cancelled or dismissed"
        }
        Text(kind + " · " + state, color = body, fontSize = 12.sp)
        if (f.kind == FollowKind.AT_TIME) {
            if (!r.present) Text("Message no longer on this phone", color = Magenta, fontSize = 12.sp)
            else r.snippet?.let { Text(it, color = body, fontSize = 12.sp) }
        }
        if (f.note.isNotBlank()) Text(f.note, color = body, fontSize = 12.sp)
        if (onFinish != null) {
            OutlinedButton(onClick = onFinish) { Text(if (f.state == FollowState.WAITING) "Cancel" else "Dismiss", color = Magenta) }
        }
    }
}
