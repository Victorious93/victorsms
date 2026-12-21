package com.victorious.sms.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.victorious.sms.matrix.MatrixManager
import com.victorious.sms.matrix.ThreadReads
import com.victorious.sms.ui.theme.Charcoal
import com.victorious.sms.ui.theme.CharcoalSurface
import com.victorious.sms.ui.theme.Cyan
import com.victorious.sms.ui.theme.Magenta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.matrix.rustcomponents.sdk.ProfileDetails

/** One Matrix thread with replies you have not seen. */
data class UnreadThreadRow(
    val accountId: String,
    val roomId: String,
    val roomName: String,
    val rootEventId: String,
    val replies: Int,
    val latestFrom: String,
    val latestMs: Long,
)

/**
 * Unread Threads (Victorious Framework, 2026-12-21; roadmap 7c): Matrix threads, across all accounts, whose newest
 * reply is someone else's and newer than your last look at that thread on this phone. Reads the first page of each
 * room's thread list from the homeserver when opened (the 30 most recent rooms); nothing is sent and no receipt goes out.
 */
@Composable
fun UnreadThreadsScreen(onOpen: (accountId: String, roomId: String, rootEventId: String) -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    var rows by remember { mutableStateOf<List<UnreadThreadRow>?>(null) }
    var skipped by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        val rooms = MatrixManager.get(ctx).rooms.value.values.flatten().sortedByDescending { it.lastActivityMs }.take(MAX_ROOMS)
        var failed = 0
        val found = withContext(Dispatchers.IO) {
            rooms.flatMap { summary ->
                runCatching {
                    val service = summary.room.threadListService()
                    try {
                        service.paginate()
                        service.items().mapNotNull { item ->
                            val latest = item.latestEvent ?: return@mapNotNull null
                            val root = item.rootEvent.eventId
                            val latestMs = latest.timestamp.toLong()
                            val key = ThreadReads.key(summary.accountId, summary.id, root)
                            if (!ThreadReads.isUnread(ctx, key, latestMs, latest.isOwn)) return@mapNotNull null
                            val who = (latest.senderProfile as? ProfileDetails.Ready)?.displayName ?: latest.sender
                            UnreadThreadRow(summary.accountId, summary.id, summary.name, root, item.numReplies.toInt(), who, latestMs)
                        }
                    } finally {
                        runCatching { service.close() }
                    }
                }.getOrElse { failed++; emptyList() }
            }.sortedByDescending { it.latestMs }
        }
        skipped = failed
        rows = found
    }
    val body = MaterialTheme.colorScheme.onBackground
    Column(Modifier.fillMaxSize().background(Charcoal).safeDrawingPadding().padding(16.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text("Unread threads", color = Cyan, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = onBack) { Text("Back", color = Cyan) }
        }
        Text("Threads in Matrix chats with replies you have not opened yet.", color = body.copy(alpha = 0.7f), fontSize = 12.sp)
        if (skipped > 0) Text("$skipped chat(s) could not be checked right now.", color = Magenta, fontSize = 12.sp)
        val list = rows
        when {
            list == null -> Text("Checking your chats…", color = body, modifier = Modifier.padding(top = 8.dp))
            list.isEmpty() -> Text("No unread threads.", color = body, modifier = Modifier.padding(top = 8.dp))
            else -> LazyColumn {
                items(list, key = { it.accountId + it.roomId + it.rootEventId }) { r ->
                    Column(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp).background(CharcoalSurface, RoundedCornerShape(8.dp))
                            .clickable { onOpen(r.accountId, r.roomId, r.rootEventId) }.padding(8.dp),
                    ) {
                        Text(r.roomName.ifBlank { "Chat" }, color = Cyan, fontWeight = FontWeight.SemiBold)
                        Text(
                            (if (r.replies == 1) "1 reply" else "${r.replies} replies") + " · latest from ${r.latestFrom} · " + reminderWhen(r.latestMs),
                            color = body, fontSize = 12.sp,
                        )
                    }
                }
            }
        }
    }
}

private const val MAX_ROOMS = 30
