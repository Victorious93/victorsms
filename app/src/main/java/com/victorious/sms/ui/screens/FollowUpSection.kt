package com.victorious.sms.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import com.victorious.comms.FollowState
import com.victorious.comms.FollowUp
import com.victorious.sms.sms.FollowUpReminders
import com.victorious.sms.ui.theme.Cyan
import com.victorious.sms.ui.theme.Magenta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

private data class FollowUiState(val open: FollowUp?, val replied: Boolean)

private const val HOUR = 3_600_000L

/** "Remind me if there is no reply": sets, shows and cancels one reminder for a conversation. It only reminds; nothing is sent. */
@Composable
fun FollowUpSection(conversation: Long) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var rev by remember { mutableIntStateOf(0) }
    var ui by remember { mutableStateOf<FollowUiState?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(conversation, rev) {
        ui = withContext(Dispatchers.IO) {
            val f = FollowUpReminders.open(ctx, conversation)
            FollowUiState(f, f != null && f.state == FollowState.WAITING && FollowUpReminders.hasReply(ctx, f))
        }
    }
    fun set(delayMs: Long) = scope.launch {
        error = withContext(Dispatchers.IO) {
            runCatching { FollowUpReminders.add(ctx, conversation, delayMs) }.fold({ null }, { it.message ?: "The reminder could not be set." })
        }
        rev++
    }
    fun finish(uid: String) = scope.launch { withContext(Dispatchers.IO) { FollowUpReminders.dismiss(ctx, uid) }; rev++ }
    fun when_(ts: Long) = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ts))

    val state = ui ?: return
    val body = MaterialTheme.colorScheme.onBackground
    Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Follow-up reminder", color = Cyan, fontWeight = FontWeight.SemiBold)
        val open = state.open
        when {
            open == null -> {
                Text("Remind me if nobody has replied in this conversation after:", color = body, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { set(4 * HOUR) }) { Text("4 hours", color = Cyan) }
                    OutlinedButton(onClick = { set(24 * HOUR) }) { Text("1 day", color = Cyan) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { set(72 * HOUR) }) { Text("3 days", color = Cyan) }
                    OutlinedButton(onClick = { set(168 * HOUR) }) { Text("1 week", color = Cyan) }
                }
                if (!NotificationManagerCompat.from(ctx).areNotificationsEnabled()) {
                    Text("Notifications are off for VictorSMS, so a reminder would only show here. Turn them on in Android settings.", color = Magenta, fontSize = 12.sp)
                }
            }
            open.state == FollowState.WAITING -> {
                Text("Reminder set for " + when_(open.dueAt) + ".", color = body, fontSize = 12.sp)
                if (state.replied) Text("A reply has already arrived, so you will not be reminded.", color = Cyan, fontSize = 12.sp)
                OutlinedButton(onClick = { finish(open.uid) }) { Text("Cancel reminder", color = Magenta) }
            }
            else -> {
                Text("Reminded on " + when_(open.updated) + ": no reply had arrived by then.", color = Magenta, fontSize = 12.sp)
                Button(onClick = { finish(open.uid) }) { Text("Dismiss") }
            }
        }
        error?.let { Text(it, color = Magenta, fontSize = 12.sp) }
        Text("It only reminds you. Nothing is sent.", color = body.copy(alpha = 0.6f), fontSize = 11.sp)
    }
}
