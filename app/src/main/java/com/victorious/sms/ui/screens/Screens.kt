package com.victorious.sms.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.victorious.sms.matrix.MatrixManager
import com.victorious.sms.matrix.MessageSource
import com.victorious.sms.matrix.RoomSummary
import com.victorious.sms.sms.SmsRepository
import com.victorious.sms.sms.SmsThread
import com.victorious.sms.matrix.TimelineModel
import com.victorious.sms.ui.theme.AccentGradient
import com.victorious.sms.ui.theme.Charcoal
import com.victorious.sms.ui.theme.CharcoalSurface
import com.victorious.sms.ui.theme.Cyan
import com.victorious.sms.ui.theme.Magenta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun Page(title: String, actions: @Composable () -> Unit = {}, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().background(Charcoal).safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                style = TextStyle(brush = AccentGradient, fontSize = 24.sp, fontWeight = FontWeight.Bold),
                modifier = Modifier.weight(1f),
            )
            actions()
        }
        Box(Modifier.fillMaxWidth().height(2.dp).background(AccentGradient))
        content()
    }
}

@Composable
fun SplashScreen(onReady: (loggedIn: Boolean) -> Unit) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) {
        val ok = withContext(Dispatchers.IO) { MatrixManager.get(ctx).restoreAll() }
        onReady(ok)
    }
    Box(Modifier.fillMaxSize().background(Charcoal), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = Cyan)
    }
}

@Composable
fun LoginScreen(onLoggedIn: () -> Unit, onHelp: () -> Unit, onCancel: (() -> Unit)? = null, onSkip: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var hs by remember { mutableStateOf("matrix.org") }
    var user by remember { mutableStateOf("") }
    var pw by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    Page("VictorSMS", actions = {
        onCancel?.let { TextButton(onClick = it) { Text("Cancel", color = Cyan) } }
        TextButton(onClick = onHelp) { Text("Help", color = Cyan) }
    }) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Sign in to your Matrix homeserver", color = MaterialTheme.colorScheme.onBackground)
            OutlinedTextField(hs, { hs = it }, label = { Text("Homeserver") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(user, { user = it }, label = { Text("Username or @user:server") },
                singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(pw, { pw = it }, label = { Text("Password") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth())
            error?.let { Text(it, color = Magenta) }
            Button(
                enabled = !busy && hs.isNotBlank() && user.isNotBlank() && pw.isNotEmpty(),
                onClick = {
                    busy = true; error = null
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { MatrixManager.get(ctx).login(hs, user, pw) }
                            pw = ""
                            onLoggedIn()
                        } catch (e: Exception) {
                            // Never include credentials in the message.
                            error = "Login failed: ${e.javaClass.simpleName}"
                        } finally { busy = false }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (busy) "Signing in…" else "Sign in") }
            onSkip?.let { TextButton(onClick = it, modifier = Modifier.fillMaxWidth()) { Text("Skip: use SMS only", color = Cyan) } }
        }
    }
}

@Composable
fun RoomListScreen(
    onOpen: (accountId: String, roomId: String) -> Unit,
    onOpenSms: (threadId: Long, address: String) -> Unit,
    onNewSms: () -> Unit,
    onOpenBot: (kind: String) -> Unit = {},
    onOpenMail: (accountId: String, threadKey: String) -> Unit = { _, _ -> },
    onCompose: () -> Unit = {},
    onHelp: () -> Unit,
    onSettings: () -> Unit,
    onReminders: () -> Unit = {},
    onUnreadThreads: () -> Unit = {},
    onAddAccount: () -> Unit,
    onNoAccounts: () -> Unit,
) {
    val ctx = LocalContext.current
    val mgr = MatrixManager.get(ctx)
    val accounts by mgr.accountIds.collectAsState()
    val current by mgr.current.collectAsState()
    val roomsByAccount by mgr.rooms.collectAsState()
    val smsRepo = remember { SmsRepository(ctx) }
    var smsThreads by remember { mutableStateOf(emptyList<SmsThread>()) }
    var smsReady by remember { mutableStateOf(smsRepo.isDefaultSmsApp() && smsRepo.canRead()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(smsReady, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            smsRepo.observeThreads().collect { smsThreads = it }
        }
    }
    // Alias inbox: texts sent TO Victorious's Twilio alias numbers, polled from Twilio every 60 s.
    val twilio = remember { com.victorious.sms.twilio.TwilioCredentials(ctx) }
    var aliasThreads by remember { mutableStateOf(emptyList<com.victorious.sms.twilio.AliasMessage>()) }
    var filter by remember { mutableStateOf("all") }
    var query by remember { mutableStateOf("") }
    // Email: cached threads per account, refreshed from IMAP (and the outbox flushed) every minute while this screen is visible.
    val mailRepo = remember { com.victorious.sms.mail.MailRepository.get(ctx) }
    var mailRows by remember { mutableStateOf(emptyList<com.victorious.mail.InboxRow>()) }
    LaunchedEffect(Unit) {
        while (true) {
            mailRows = withContext(Dispatchers.IO) {
                runCatching { mailRepo.flushOutbox(); mailRepo.syncAll() }
                mailRepo.storedAccounts().flatMap { a -> com.victorious.mail.UnifiedInbox.mailRows(a.id, a.address, mailRepo.db.messages(a.id)) }
            }
            kotlinx.coroutines.delay(60_000)
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            if (twilio.isSet() && twilio.aliases.isNotEmpty()) {
                aliasThreads = withContext(Dispatchers.IO) {
                    runCatching {
                        val c = com.victorious.sms.twilio.TwilioClient(twilio)
                        twilio.aliases.flatMap { c.aliasMessages(it) }.distinctBy { it.alias + "|" + it.peer }
                    }.getOrDefault(aliasThreads)
                }
            } else aliasThreads = emptyList()
            kotlinx.coroutines.delay(60_000)
        }
    }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        smsReady = smsRepo.isDefaultSmsApp() && smsRepo.canRead()
    }
    val roleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        permLauncher.launch(SMS_PERMISSIONS)
    }
    // Unified inbox: SMS threads (newest first) then Matrix rooms from ALL accounts.
    val bots = listOf(
        InboxEntry.Bot("summarizer", "Summarizer / triage", "Ask your PC LLM to summarize or triage"),
        InboxEntry.Bot("fleet", "Fleet (droidcommand-AI)", "Send a command to droidcommand-AI"),
    )
    val aliasEntries = aliasThreads.map { InboxEntry.Alias(it) }
    val mailEntries = mailRows.map { InboxEntry.Mail(it) }
    val allEntries: List<InboxEntry> = smsThreads.map { InboxEntry.Sms(it) } + aliasEntries + mailEntries + roomsByAccount.values.flatten().map { InboxEntry.Matrix(it) }
    // Unread conversations per source, shown on the filter chips ("SMS (3)"). "all" stays plain; "unread" carries the total.
    // Saved drafts (roadmap 10c): a chat with unsent text shows "Draft: …" in place of its last message.
    val draftRev by ChatDrafts.revisions.collectAsState()
    var drafts by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(draftRev) { drafts = withContext(Dispatchers.IO) { ChatDrafts.all(ctx).mapValues { ChatDraftRules.preview(it.value.text) } } }
    // Mark as unread (roadmap 10b): a chat with a mark shows as unread until it is opened or marked read.
    val unreadRev by MarkedUnread.revisions.collectAsState()
    var unreadMarks by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    LaunchedEffect(unreadRev) { unreadMarks = withContext(Dispatchers.IO) { MarkedUnread.all(ctx) } }
    val isUnread: (InboxEntry) -> Boolean = { MarkedUnread.shownUnread(it.unread, unreadMarks, it.key) }
    val unreadCounts = UnreadCounts.of(allEntries.map { e -> (when (e) { is InboxEntry.Sms -> "sim"; is InboxEntry.Alias -> "alias"; is InboxEntry.Mail -> "mail"; is InboxEntry.Matrix -> "matrix"; else -> "other" }) to isUnread(e) })
    val q = query.trim().lowercase()
    // Chat snooze: snoozed chats leave the Inbox until their time or until unsnoozed. The "Snoozed (n)" row lists them.
    val snoozeRev by com.victorious.sms.sms.SnoozeAlarms.revisions.collectAsState()
    var snoozed by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var showSnoozed by remember { mutableStateOf(false) }
    var snoozeTarget by remember { mutableStateOf<InboxEntry?>(null) }
    var snoozeNote by remember { mutableStateOf<String?>(null) }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(snoozeRev, lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            snoozed = withContext(Dispatchers.IO) { com.victorious.sms.sms.SnoozeAlarms.active(ctx).associate { it.key to it.untilMs } }
        }
    }
    // Pinned chats (roadmap 8d): kept on this phone, shown first.
    val pinRev by PinnedChats.revisions.collectAsState()
    var pinned by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    LaunchedEffect(pinRev) { pinned = withContext(Dispatchers.IO) { PinnedChats.all(ctx) } }
    // Muted chats (roadmap 10a): stay in the Inbox with 🔕 and post no alerts. Re-read on resume so ended mutes drop off.
    val muteRev by com.victorious.sms.sms.MutedChats.revisions.collectAsState()
    var muted by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    LaunchedEffect(muteRev, lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            muted = withContext(Dispatchers.IO) { com.victorious.sms.sms.MutedChats.active(ctx) }
        }
    }
    // Archived chats (roadmap 9e): out of the Inbox until a new message arrives; the "Archived (n)" row lists them.
    val archiveRev by ArchivedChats.revisions.collectAsState()
    var archived by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var showArchived by remember { mutableStateOf(false) }
    LaunchedEffect(archiveRev) { archived = withContext(Dispatchers.IO) { ArchivedChats.all(ctx) } }
    // A chat with a newer message than when it was archived is back in the Inbox; its mark is dropped.
    val returnedKeys = ArchivedChats.returned(archived, allEntries.associate { it.key to it.dateMs })
    LaunchedEffect(returnedKeys) { if (returnedKeys.isNotEmpty()) withContext(Dispatchers.IO) { ArchivedChats.forget(ctx, returnedKeys) } }
    val isArchived: (InboxEntry) -> Boolean = { ArchivedChats.isArchived(archived, it.key, it.dateMs) }
    val archivedEntries = allEntries.filter { isArchived(it) && it.key !in snoozed }
    val snoozedEntries = allEntries.filter { it.key in snoozed }
    val visibleEntries = when {
        showSnoozed -> snoozedEntries
        showArchived -> archivedEntries
        else -> allEntries.filter { it.key !in snoozed && !isArchived(it) }
    }
    val sortedEntries = PinnedChats.order(visibleEntries.filter { e ->
        showSnoozed || showArchived || when (filter) {
            "sim" -> e is InboxEntry.Sms; "alias" -> e is InboxEntry.Alias; "mail" -> e is InboxEntry.Mail; "matrix" -> e is InboxEntry.Matrix; "unread" -> isUnread(e); else -> true
        } && (q.isEmpty() || listOf(e.title, e.subtitle, e.accountLabel, e.badge).any { it.lowercase().contains(q) })
    }, { it.key }, { it.dateMs }, if (showSnoozed || showArchived) emptyMap() else pinned)
    val pinnedShown = sortedEntries.count { it.key in pinned && !showSnoozed && !showArchived }
    val entries: List<InboxEntry> = sortedEntries.take(pinnedShown) +
        bots.filter { filter == "all" && q.isEmpty() && !showSnoozed && !showArchived } + sortedEntries.drop(pinnedShown)
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    Page("Inbox", actions = {
        TextButton(onClick = onNewSms) { Text("New text", color = Cyan) }
        Box {
            TextButton(onClick = { menu = true }) { Text(current ?: "Accounts", color = Cyan, maxLines = 1) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                accounts.forEach { id ->
                    DropdownMenuItem(text = { Text((if (id == current) "● " else "") + id) },
                        onClick = { mgr.switchTo(id); menu = false })
                }
                DropdownMenuItem(text = { Text("Add account") }, onClick = { menu = false; onAddAccount() })
                current?.let { cur ->
                    DropdownMenuItem(text = { Text("Remove / log out $cur", color = Magenta) }, onClick = {
                        menu = false
                        scope.launch {
                            withContext(Dispatchers.IO) { mgr.remove(cur) }
                            if (mgr.accountIds.value.isEmpty()) onNoAccounts()
                        }
                    })
                }
                DropdownMenuItem(text = { Text("Reminders") }, onClick = { menu = false; onReminders() })
                DropdownMenuItem(text = { Text("Unread threads") }, onClick = { menu = false; onUnreadThreads() })
                DropdownMenuItem(text = { Text("Settings") }, onClick = { menu = false; onSettings() })
                DropdownMenuItem(text = { Text("Help") }, onClick = { menu = false; onHelp() })
            }
        }
    }) {
        if (!smsReady) {
            Row(Modifier.fillMaxWidth().background(CharcoalSurface).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Make VictorSMS your SMS app to see texts here.", color = MaterialTheme.colorScheme.onBackground,
                    fontSize = 13.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    val i = smsRepo.requestDefaultRoleIntent()
                    if (i != null) roleLauncher.launch(i) else permLauncher.launch(SMS_PERMISSIONS)
                }) { Text("Set up", color = Cyan) }
            }
        }
        OutlinedTextField(query, { query = it }, placeholder = { Text("Search texts and email") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp).horizontalScroll(rememberScrollState())) {
            listOf("all" to "All", "sim" to "SMS", "mail" to "Email", "matrix" to "Matrix", "alias" to "Alias", "unread" to "Unread").forEach { (k, l0) ->
                val l = UnreadCounts.label(l0, unreadCounts[k] ?: 0)
                TextButton(onClick = { filter = k }) { Text(if (filter == k) "[$l]" else l, color = if (filter == k) Magenta else Cyan) }
            }
            TextButton(onClick = onCompose) { Text("＋ Email", color = Cyan) }
        }
        if (entries.isEmpty()) {
            Text("No conversations yet.", color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.padding(24.dp))
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(entries, key = { it.key }) { e ->
                Row(
                    Modifier.fillMaxWidth().combinedClickable(onLongClick = { if (e !is InboxEntry.Bot) snoozeTarget = e }, onClick = {
                        // Opening a chat ends its "Mark as unread" (roadmap 10b).
                        if (e.key in unreadMarks) scope.launch(Dispatchers.IO) { MarkedUnread.clear(ctx, e.key) }
                        when (e) {
                            is InboxEntry.Sms -> onOpenSms(e.t.threadId, e.t.address)
                            is InboxEntry.Matrix -> onOpen(e.r.accountId, e.r.id)
                            is InboxEntry.Bot -> onOpenBot(e.kind)
                            is InboxEntry.Alias -> onOpenSms(-1L, e.m.peer)
                            is InboxEntry.Mail -> onOpenMail(e.r.key.accountId, e.r.key.sourceThread)
                        }
                    }).padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        val until = snoozed[e.key]
                        Text((if (e.key in pinned) "📌 " else "") + (if (e.key in muted) "🔕 " else "") + (if (isUnread(e)) "● " else "") + e.title, color = MaterialTheme.colorScheme.onBackground, fontWeight = if (isUnread(e)) FontWeight.ExtraBold else FontWeight.SemiBold, maxLines = 1)
                        if (until != null) Text("Snoozed until " + snoozeWhen(until), color = Magenta, fontSize = 11.sp)
                        val draftLine = drafts[e.key]
                        if (draftLine != null) Text("Draft: $draftLine", color = Magenta, fontSize = 12.sp, maxLines = 1)
                        else Text(e.subtitle, color = Cyan.copy(alpha = 0.6f), fontSize = 12.sp, maxLines = 1)
                        if (e.accountLabel.isNotBlank()) Text(e.accountLabel, color = Magenta.copy(alpha = 0.7f), fontSize = 11.sp, maxLines = 1)
                    }
                    Text(
                        e.badge, color = Charcoal, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.background(if (e is InboxEntry.Alias || e is InboxEntry.Mail) Magenta else if (e.source == MessageSource.SMS) Cyan else Magenta, RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
            if (!showSnoozed && !showArchived && archivedEntries.isNotEmpty()) {
                item(key = "archived_row") {
                    Text("Archived (" + archivedEntries.size + ")", color = Cyan, modifier = Modifier.fillMaxWidth().clickable { showArchived = true }.padding(16.dp))
                }
            }
            if (showArchived) {
                item(key = "archived_back") {
                    Text("‹ Back to Inbox", color = Cyan, modifier = Modifier.fillMaxWidth().clickable { showArchived = false }.padding(16.dp))
                }
            }
            if (!showSnoozed && !showArchived && snoozedEntries.isNotEmpty()) {
                item(key = "snoozed_row") {
                    Text("Snoozed (" + snoozedEntries.size + ")", color = Cyan, modifier = Modifier.fillMaxWidth().clickable { showSnoozed = true }.padding(16.dp))
                }
            }
            if (showSnoozed) {
                item(key = "snoozed_back") {
                    Text("‹ Back to Inbox", color = Cyan, modifier = Modifier.fillMaxWidth().clickable { showSnoozed = false }.padding(16.dp))
                }
            }
            snoozeNote?.let { n -> item(key = "snooze_note") { Text(n, color = Magenta, fontSize = 12.sp, modifier = Modifier.padding(16.dp)) } }
        }
    }
    snoozeTarget?.let { t ->
        SnoozeDialog(
            t.key, t.title, snoozed[t.key], onClose = { snoozeTarget = null }, onChanged = { snoozeNote = it },
            pinned = t.key in pinned,
            archived = isArchived(t),
            unreadAction = MarkedUnread.action(t.unread, t.key in unreadMarks, t is InboxEntry.Sms || t is InboxEntry.Matrix),
            onUnreadAction = { action ->
                scope.launch {
                    val r = withContext(Dispatchers.IO) { runCatching { applyUnreadAction(ctx, t, action, smsRepo) } }
                    snoozeNote = r.fold({ if (action == MarkedUnread.Action.MARK_READ) "Marked as read." else "Marked as unread. Opening it clears the mark." },
                        { it.message ?: "The chat could not be changed." })
                    snoozeTarget = null
                }
            },
            canMute = true,
            mutedUntil = muted[t.key],
            onMute = { until ->
                scope.launch {
                    val r = withContext(Dispatchers.IO) {
                        runCatching { if (until == null) com.victorious.sms.sms.MutedChats.unmute(ctx, t.key) else com.victorious.sms.sms.MutedChats.mute(ctx, t.key, until) }
                    }
                    snoozeNote = r.fold({ if (until == null) "Unmuted. Alerts are back on." else muteLabel(until) + " It stays in the Inbox." }, { it.message ?: "The chat could not be muted." })
                    snoozeTarget = null
                }
            },
            onToggleArchive = {
                scope.launch {
                    val was = isArchived(t)
                    withContext(Dispatchers.IO) {
                        if (was) ArchivedChats.unarchive(ctx, t.key)
                        else {
                            // An archived chat is not pinned: it would otherwise sit at the top of a list it is not in.
                            if (t.key in pinned) PinnedChats.unpin(ctx, t.key)
                            ArchivedChats.archive(ctx, t.key, t.dateMs)
                        }
                    }
                    snoozeNote = if (was) "Back in the Inbox." else "Archived. A new message brings it back."
                    snoozeTarget = null
                }
            },
            onTogglePin = {
                scope.launch {
                    val wasPinned = t.key in pinned
                    val ok = withContext(Dispatchers.IO) {
                        if (wasPinned) { PinnedChats.unpin(ctx, t.key); true } else PinnedChats.pin(ctx, t.key)
                    }
                    snoozeNote = when {
                        wasPinned -> "Unpinned."
                        ok -> "Pinned to the top."
                        else -> "You can pin up to ${PinnedChats.MAX} chats. Unpin one first."
                    }
                    snoozeTarget = null
                }
            },
        )
    }
}

/**
 * Applies the Inbox's Mark as read / Mark as unread (roadmap 10b). Marking read clears the local mark and, for SMS threads,
 * the provider's unread state (texts and MMS) and the thread's alert; for Matrix rooms it sends the read receipt the owner's
 * privacy setting allows (private by default) and clears the room's unread flag. Marking unread adds the local mark and, for
 * Matrix, sets the room's unread flag. Nothing is sent to a person.
 */
internal suspend fun applyUnreadAction(ctx: android.content.Context, entry: InboxEntry, action: MarkedUnread.Action, smsRepo: SmsRepository) {
    val matrixRoom = (entry as? InboxEntry.Matrix)?.let { e ->
        runCatching { MatrixManager.get(ctx).client(e.r.accountId)?.getRoom(e.r.id) }.getOrNull()
    }
    when (action) {
        MarkedUnread.Action.MARK_READ -> {
            MarkedUnread.clear(ctx, entry.key)
            when (entry) {
                is InboxEntry.Sms -> {
                    smsRepo.markMmsReadThrough(entry.t.threadId, Long.MAX_VALUE)
                    com.victorious.sms.sms.IncomingSmsNotifications.markRead(ctx, entry.t.threadId, Long.MAX_VALUE)
                }
                is InboxEntry.Matrix -> {
                    val receipt = when (com.victorious.sms.matrix.ReadPrivacy.receiptFor(com.victorious.sms.matrix.ReadPrivacy.shares(ctx))) {
                        com.victorious.sms.matrix.ReadPrivacy.Receipt.PUBLIC -> org.matrix.rustcomponents.sdk.ReceiptType.READ
                        com.victorious.sms.matrix.ReadPrivacy.Receipt.PRIVATE -> org.matrix.rustcomponents.sdk.ReceiptType.READ_PRIVATE
                    }
                    runCatching { matrixRoom?.markAsRead(receipt) }
                    runCatching { matrixRoom?.setUnreadFlag(false) }
                }
                else -> Unit
            }
        }
        MarkedUnread.Action.MARK_UNREAD -> {
            MarkedUnread.mark(ctx, entry.key)
            runCatching { matrixRoom?.setUnreadFlag(true) }
        }
    }
}

@Composable
fun RoomScreen(
    accountId: String,
    roomId: String,
    threadRoot: String? = null,
    onOpenThread: (String) -> Unit = {},
    onBack: () -> Unit,
) {
    val ctx = LocalContext.current
    val room = remember(roomId) { runCatching { MatrixManager.get(ctx).client(accountId)?.getRoom(roomId) }.getOrNull() }
    // With threadRoot this screen shows one thread and sends into it (roadmap 7c); otherwise the room's main timeline.
    val model = remember(roomId, threadRoot) { room?.let { TimelineModel(it, threadRoot) } }
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf("") }
    var actionsFor by remember(roomId) { mutableStateOf<String?>(null) }
    // The text Draft reply last put in the composer, so a sent AI draft is recorded as BOT_APPROVED or BOT_EDITED (#206 pattern).
    var aiDraft by remember(roomId, threadRoot) { mutableStateOf<String?>(null) }
    var originsRev by remember { mutableStateOf(0) }
    var replyingTo by remember(roomId) { mutableStateOf<com.victorious.sms.matrix.UiMessage?>(null) }
    // Editing and deleting the owner's own messages (roadmap 8a). Delete asks once before it goes out.
    var editing by remember(roomId) { mutableStateOf<com.victorious.sms.matrix.UiMessage?>(null) }
    var deleteFor by remember(roomId) { mutableStateOf<com.victorious.sms.matrix.UiMessage?>(null) }
    var editNote by remember(roomId) { mutableStateOf<String?>(null) }
    // Pictures and files (roadmap 8b): picked, shown in a review step, sent only on the owner's Send.
    var pendingMedia by remember(roomId) { mutableStateOf<com.victorious.mail.AttachmentData?>(null) }
    var mediaBusy by remember(roomId) { mutableStateOf(false) }
    val pickMedia = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            runCatching { withContext(Dispatchers.IO) { com.victorious.sms.mail.AttachmentInput.load(ctx, listOf(uri), emptyList()).single() } }
                .onSuccess { pendingMedia = it; editNote = null }
                .onFailure { editNote = it.message ?: "That file could not be read." }
        }
    }
    var translateText by remember(roomId) { mutableStateOf<String?>(null) }
    // Reminders on single messages (roadmap 7b). Tapping one opens this room's main timeline.
    val reminderPlace = remember(accountId, roomId) { com.victorious.comms.ReminderPlace.MatrixRoom(accountId, roomId) }
    val reminders = rememberPlaceReminders(reminderPlace)
    var remindFor by remember(roomId) { mutableStateOf<com.victorious.sms.matrix.UiMessage?>(null) }
    var reminderNote by remember(roomId) { mutableStateOf<String?>(null) }
    val shares = remember { com.victorious.sms.matrix.ReadPrivacy.shares(ctx) }
    // While this chat is on screen it never alerts, and its alert (if any) is cleared.
    DisposableEffect(accountId, roomId) {
        val key = com.victorious.sms.matrix.MatrixAlertRules.key(accountId, roomId)
        val manager = MatrixManager.get(ctx)
        manager.openRoomKey = key
        com.victorious.sms.matrix.MatrixAlerts.cancel(ctx, key)
        onDispose { if (manager.openRoomKey == key) manager.openRoomKey = null }
    }
    var typingLine by remember(roomId) { mutableStateOf<String?>(null) }
    var lastTypingSent by remember(roomId) { mutableStateOf(0L) }
    LaunchedEffect(model) { model?.let { withContext(Dispatchers.IO) { it.open() } } }
    DisposableEffect(model) { onDispose { model?.close() } }
    // Others typing: shown above the text box. Names come from the timeline's senders when known.
    DisposableEffect(room) {
        val me = runCatching { room?.ownUserId() }.getOrNull().orEmpty()
        val handle = runCatching {
            room?.subscribeToTypingNotifications(object : org.matrix.rustcomponents.sdk.TypingNotificationsListener {
                override fun call(typingUserIds: List<String>) {
                    typingLine = com.victorious.sms.matrix.ReadPrivacy.typingLine(typingUserIds, me, model?.senderNames().orEmpty())
                }
            })
        }.getOrNull()
        onDispose {
            runCatching { handle?.cancel() }
            // The screen's own scope ends with it, so the "stopped typing" notice goes out on its own short job.
            if (shares) kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch { runCatching { room?.typingNotice(false) } }
        }
    }
    // Saved drafts (roadmap 10c), main timeline only: the unsent text comes back when the room is opened again. Not saved while
    // editing a sent message, since the box then holds that message.
    val draftKey = matrixInboxKey(accountId, roomId)
    var draftRestored by remember(roomId, threadRoot) { mutableStateOf(threadRoot != null) }
    LaunchedEffect(roomId, threadRoot) {
        if (threadRoot == null) {
            val saved = withContext(Dispatchers.IO) { ChatDrafts.get(ctx, draftKey) }
            if (saved != null && draft.isEmpty()) draft = saved
            draftRestored = true
        }
    }
    LaunchedEffect(roomId, draft, draftRestored, editing) {
        if (threadRoot == null && draftRestored && editing == null) {
            kotlinx.coroutines.delay(600)
            withContext(Dispatchers.IO) { ChatDrafts.save(ctx, draftKey, draft) }
        }
    }
    val latestDraft by androidx.compose.runtime.rememberUpdatedState(draft)
    val latestSavable by androidx.compose.runtime.rememberUpdatedState(threadRoot == null && draftRestored && editing == null)
    DisposableEffect(roomId, threadRoot) {
        onDispose {
            if (latestSavable) {
                val text = latestDraft
                kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch { ChatDrafts.save(ctx.applicationContext, draftKey, text) }
            }
        }
    }
    // Opening the room ends an Inbox "Mark as unread" (roadmap 10b); the room's own flag is cleared with the read receipt below.
    LaunchedEffect(accountId, roomId) { if (threadRoot == null) withContext(Dispatchers.IO) { MarkedUnread.clear(ctx, matrixInboxKey(accountId, roomId)) } }
    val roomName = room?.displayName() ?: roomId
    // Search in this room (roadmap 10e, extended to Matrix): searches the messages loaded on screen.
    var searchOpen by remember(roomId, threadRoot) { mutableStateOf(false) }
    var searchQuery by remember(roomId, threadRoot) { mutableStateOf("") }
    var searchAt by remember(roomId, threadRoot) { mutableStateOf(0) }
    Page(if (threadRoot == null) roomName else "Thread · $roomName", actions = {
        // Snooze belongs to the room, not to one thread (roadmap 7a).
        if (threadRoot == null) SnoozeHeaderButton(matrixInboxKey(accountId, roomId), roomName)
        TextButton(onClick = { searchOpen = !searchOpen; if (!searchOpen) { searchQuery = ""; searchAt = 0 } }) {
            Text(if (searchOpen) "Close search" else "Search", color = Cyan)
        }
        TextButton(onClick = onBack) { Text("Back", color = Cyan) }
    }) {
        if (model == null) {
            Text("Room not available.", color = Magenta, modifier = Modifier.padding(24.dp)); return@Page
        }
        val msgs by model.messages.collectAsState()
        val searchHits = if (searchOpen) ChatSearch.matches(msgs.map { if (it.deleted) "" else it.body }, searchQuery) else emptyList()
        val currentHitKey = searchHits.getOrNull(searchAt.coerceAtMost((searchHits.size - 1).coerceAtLeast(0)))?.let { msgs[it].key }
        val listState = androidx.compose.foundation.lazy.rememberLazyListState()
        LaunchedEffect(currentHitKey) {
            val idx = msgs.indexOfFirst { it.key == currentHitKey }
            if (idx >= 0) listState.animateScrollToItem(msgs.size - 1 - idx)
        }
        val originEntries = remember(originsRev, msgs) { com.victorious.sms.assist.DraftOrigins.read(ctx) }
        val aiLabels = remember(originEntries, msgs) { com.victorious.sms.assist.matrixLabels(roomId, msgs, originEntries) }
        // Reading the chat marks it read: a private receipt unless the owner chose to share read state.
        LaunchedEffect(msgs.lastOrNull()?.key) {
            if (msgs.isEmpty()) return@LaunchedEffect
            if (threadRoot != null) {
                // Opening a thread marks it seen on this phone only; the room's own read state is left alone.
                withContext(Dispatchers.IO) { com.victorious.sms.matrix.ThreadReads.markSeen(ctx, com.victorious.sms.matrix.ThreadReads.key(accountId, roomId, threadRoot)) }
                return@LaunchedEffect
            }
            val receipt = when (com.victorious.sms.matrix.ReadPrivacy.receiptFor(shares)) {
                com.victorious.sms.matrix.ReadPrivacy.Receipt.PUBLIC -> org.matrix.rustcomponents.sdk.ReceiptType.READ
                com.victorious.sms.matrix.ReadPrivacy.Receipt.PRIVATE -> org.matrix.rustcomponents.sdk.ReceiptType.READ_PRIVATE
            }
            withContext(Dispatchers.IO) {
                runCatching { room?.markAsRead(receipt) }
                runCatching { room?.setUnreadFlag(false) }
            }
        }
        Column(Modifier.fillMaxSize().imePadding()) {
            if (searchOpen) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(searchQuery, { searchQuery = it; searchAt = 0 }, placeholder = { Text("Search this chat") }, singleLine = true,
                        modifier = Modifier.weight(1f))
                    ChatSearch.label(searchQuery, searchHits.size, searchAt)?.let { Text(it, color = Cyan, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 6.dp)) }
                    // ‹ goes to older matches, › to newer ones.
                    TextButton(enabled = searchHits.size > 1, onClick = { searchAt = ChatSearch.step(searchAt, searchHits.size, 1) }) { Text("‹", color = Cyan) }
                    TextButton(enabled = searchHits.size > 1, onClick = { searchAt = ChatSearch.step(searchAt, searchHits.size, -1) }) { Text("›", color = Cyan) }
                }
                Text("Searches the messages loaded in this room. Use Load older to include earlier messages.", color = Cyan, fontSize = 11.sp,
                    modifier = Modifier.padding(horizontal = 12.dp))
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState, reverseLayout = true) {
                items(msgs.asReversed(), key = { it.key }) { m ->
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                        horizontalAlignment = if (m.mine) Alignment.End else Alignment.Start,
                    ) {
                        if (m.key == currentHitKey) Text("Search match", color = Magenta, fontSize = 11.sp)
                        Text(m.sender, color = if (m.mine) Cyan else Magenta, fontSize = 11.sp)
                        m.replyTo?.let { q ->
                            Text(
                                if (q.sender.isBlank()) "↩ Reply to ${q.text}" else "↩ ${q.sender}: ${q.text}",
                                fontSize = 11.sp, color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f), maxLines = 1,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                            )
                        }
                        m.image?.let { MatrixImageView(accountId, it, m.imageBytes, name = m.imageName, mime = m.imageMime) }
                        m.file?.let { MatrixFileView(accountId, it, m.fileName, m.fileMime, m.fileBytes, m.video) }
                        m.audio?.let { MatrixAudioView(accountId, it, m.audioBytes, m.voice, m.audioMillis) }
                        // A deleted message shows a muted line and offers no actions.
                        if (m.deleted) Text(
                            m.body, fontSize = 13.sp,
                            fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
                            modifier = Modifier.background(CharcoalSurface, RoundedCornerShape(12.dp)).padding(10.dp),
                        )
                        // Tapping the text opens the reaction and reply row for this message; tapping again closes it.
                        else if ((m.image == null && m.audio == null && m.file == null) || m.body.isNotBlank()) Text(
                            m.body, color = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.background(CharcoalSurface, RoundedCornerShape(12.dp))
                                .then(if (m.key == currentHitKey) Modifier.border(2.dp, Magenta, RoundedCornerShape(12.dp)) else Modifier)
                                .clickable { actionsFor = if (actionsFor == m.key) null else m.key }.padding(10.dp),
                        )
                        else TextButton(onClick = { actionsFor = if (actionsFor == m.key) null else m.key }) {
                            Text("React or reply", fontSize = 11.sp, color = Cyan)
                        }
                        if (m.edited && !m.deleted) Text("(edited)", fontSize = 10.sp, color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f))
                        if (threadRoot == null && m.threadReplies > 0 && m.eventId != null) {
                            val unread = remember(m.key, m.threadLatestMs) {
                                com.victorious.sms.matrix.ThreadReads.isUnread(
                                    ctx, com.victorious.sms.matrix.ThreadReads.key(accountId, roomId, m.eventId), m.threadLatestMs, m.threadLatestMine,
                                )
                            }
                            TextButton(onClick = { onOpenThread(m.eventId) }) {
                                Text(
                                    (if (m.threadReplies == 1) "1 reply" else "${m.threadReplies} replies") + if (unread) " · new" else "",
                                    fontSize = 12.sp, color = if (unread) Magenta else Cyan,
                                )
                            }
                        }
                        if (m.reactions.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 2.dp)) {
                            m.reactions.forEach { r ->
                                Text(
                                    "${r.key} ${r.count}", fontSize = 12.sp,
                                    color = if (r.mine) Charcoal else MaterialTheme.colorScheme.onBackground,
                                    modifier = Modifier.padding(end = 4.dp)
                                        .background(if (r.mine) Cyan else CharcoalSurface, RoundedCornerShape(10.dp))
                                        .clickable(enabled = m.itemId != null) {
                                            m.itemId?.let { id -> scope.launch(Dispatchers.IO) { runCatching { model.react(id, r.key) } } }
                                        }
                                        .padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }
                        if (actionsFor == m.key) Row(
                            Modifier.horizontalScroll(rememberScrollState()).padding(top = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            com.victorious.sms.matrix.Reactions.QUICK.forEach { emoji ->
                                Text(
                                    emoji, fontSize = 20.sp,
                                    modifier = Modifier.clickable(enabled = m.itemId != null) {
                                        actionsFor = null
                                        m.itemId?.let { id -> scope.launch(Dispatchers.IO) { runCatching { model.react(id, emoji) } } }
                                    }.padding(6.dp),
                                )
                            }
                            // Only a message the server has can be replied to; one still sending gets reactions only.
                            if (m.eventId != null) TextButton(onClick = { replyingTo = m; actionsFor = null }) { Text("Reply", color = Cyan) }
                            if (threadRoot == null && m.eventId != null) TextButton(onClick = { actionsFor = null; onOpenThread(m.eventId) }) {
                                Text("Reply in thread", color = Cyan)
                            }
                            if (m.body.isNotBlank()) TextButton(onClick = { translateText = m.body; actionsFor = null }) { Text("Translate", color = Cyan) }
                            if (m.eventId != null) TextButton(onClick = { remindFor = m; actionsFor = null }) { Text("Remind me", color = Cyan) }
                            if (m.editable && m.itemId != null) TextButton(onClick = {
                                editing = m; replyingTo = null; draft = m.body; actionsFor = null; editNote = null
                            }) { Text("Edit", color = Cyan) }
                            if (com.victorious.sms.matrix.MessageEdits.canDelete(m.mine, m.itemId != null, m.deleted)) TextButton(onClick = {
                                deleteFor = m; actionsFor = null
                            }) { Text("Delete", color = Magenta) }
                        }
                        m.eventId?.let { ev -> reminders["matrix:$roomId|$ev"] }?.let {
                            Text("Reminder: " + reminderWhen(it), color = Cyan, fontSize = 11.sp)
                        }
                        aiLabels[m.key]?.let { a ->
                            com.victorious.comms.DraftProvenance.label(a)?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp) }
                        }
                    }
                }
                item { TextButton(onClick = { scope.launch(Dispatchers.IO) { model.loadMore() } }) { Text("Load older", color = Cyan) } }
            }
            AssistBar(
                room?.displayName() ?: roomId, { msgs.map { it.mine to it.body } }, draft,
                VoiceTarget.Matrix(room?.displayName() ?: roomId) { bytes -> model.sendAudio(ctx.cacheDir, bytes) },
            ) { draft = it; aiDraft = it }
            typingLine?.let { Text(it, fontSize = 11.sp, color = Cyan, modifier = Modifier.padding(horizontal = 16.dp)) }
            reminderNote?.let { Text(it, fontSize = 11.sp, color = Magenta, modifier = Modifier.padding(horizontal = 16.dp)) }
            editNote?.let { Text(it, fontSize = 11.sp, color = Magenta, modifier = Modifier.padding(horizontal = 16.dp)) }
            editing?.let {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Editing your message", fontSize = 11.sp, color = Cyan, modifier = Modifier.weight(1f))
                    TextButton(onClick = { editing = null; draft = "" }) { Text("Cancel", color = Magenta) }
                }
            }
            replyingTo?.let { r ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Replying to ${r.sender}: " + com.victorious.sms.matrix.Reactions.quote(
                            r.body.ifBlank { if (r.image != null) "Photo" else if (r.audio != null) "Audio" else "" }),
                        fontSize = 11.sp, color = Cyan, maxLines = 1, modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { replyingTo = null }) { Text("Cancel", color = Magenta) }
                }
            }
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(draft, { text ->
                    if (text.isEmpty()) aiDraft = null
                    draft = text
                    val now = System.currentTimeMillis()
                    if (com.victorious.sms.matrix.ReadPrivacy.shouldSendTyping(shares, text, lastTypingSent, now)) {
                        lastTypingSent = now
                        scope.launch(Dispatchers.IO) { runCatching { room?.typingNotice(true) } }
                    }
                }, placeholder = { Text("Message") }, modifier = Modifier.weight(1f))
                if (editing == null) TextButton(enabled = !mediaBusy, onClick = { pickMedia.launch(arrayOf("*/*")) }) { Text("Attach", color = Cyan) }
                Spacer(Modifier.padding(4.dp))
                Button(enabled = draft.isNotBlank(), onClick = {
                    val text = draft; draft = ""
                    val author = com.victorious.comms.DraftProvenance.author(aiDraft, text); aiDraft = null
                    val sentAt = System.currentTimeMillis()
                    if (shares) { lastTypingSent = 0L; scope.launch(Dispatchers.IO) { runCatching { room?.typingNotice(false) } } }
                    val edit = editing; editing = null
                    if (edit != null) {
                        val id = edit.itemId
                        val changed = com.victorious.sms.matrix.MessageEdits.newText(edit.body, text)
                        if (id != null && changed != null) scope.launch(Dispatchers.IO) {
                            runCatching { model.edit(id, changed) }.onFailure { editNote = "The edit did not go through. Try again." }
                        }
                    } else {
                        val answers = replyingTo?.eventId; replyingTo = null
                        scope.launch(Dispatchers.IO) {
                            val ok = runCatching { if (answers != null) model.reply(text, answers) else model.send(text) }.isSuccess
                            // Record the AI-draft origin for the label only when the send was handed to the SDK. Never resends.
                            if (ok && author != com.victorious.comms.Author.OWNER) {
                                com.victorious.sms.assist.DraftOrigins.record(ctx, com.victorious.sms.assist.DraftOrigins.matrixKey(roomId, text), author, sentAt)
                                withContext(Dispatchers.Main) { originsRev++ }
                            }
                        }
                    }
                }) { Text(if (editing != null) "Save" else "Send") }
            }
        }
    }
    pendingMedia?.let { a ->
        val kind = com.victorious.sms.matrix.MediaSend.kindOf(a.mime)
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { if (!mediaBusy) pendingMedia = null },
            title = { Text("Send to ${room?.displayName() ?: roomId}?", color = Cyan) },
            text = {
                Column {
                    if (kind == com.victorious.sms.matrix.MediaSend.Kind.IMAGE) {
                        val preview = remember(a) { decodeBounded(a.bytes, 512) }
                        preview?.let {
                            androidx.compose.foundation.Image(
                                it.asImageBitmap(), contentDescription = "Picture to send",
                                modifier = Modifier.fillMaxWidth().height(200.dp),
                            )
                        }
                    }
                    Text(
                        com.victorious.sms.matrix.MediaSend.summary(a.filename, a.bytes.size, kind),
                        color = MaterialTheme.colorScheme.onBackground, fontSize = 13.sp,
                    )
                    Text("Everyone in this chat, and the app it is bridged to, will get it.", color = MaterialTheme.colorScheme.onBackground, fontSize = 12.sp)
                }
            },
            confirmButton = {
                TextButton(enabled = !mediaBusy, onClick = {
                    mediaBusy = true
                    scope.launch {
                        val result = withContext(Dispatchers.IO) { runCatching { model?.sendMedia(ctx.cacheDir, a.filename, a.mime, a.bytes) } }
                        mediaBusy = false; pendingMedia = null
                        editNote = if (result.isFailure) "The ${if (kind == com.victorious.sms.matrix.MediaSend.Kind.IMAGE) "picture" else "file"} was not sent. Try again." else null
                    }
                }) { Text(if (mediaBusy) "Sending…" else "Send", color = Cyan) }
            },
            dismissButton = { TextButton(enabled = !mediaBusy, onClick = { pendingMedia = null }) { Text("Cancel", color = Magenta) } },
        )
    }
    deleteFor?.let { m ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { deleteFor = null },
            title = { Text("Delete this message?", color = Cyan) },
            text = {
                Text(
                    "It is removed for everyone in this chat. People may already have read it, and a bridged app " +
                        "(WhatsApp, Signal and others) may keep its own copy.",
                    color = MaterialTheme.colorScheme.onBackground, fontSize = 13.sp,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val id = m.itemId; deleteFor = null
                    if (id != null) scope.launch(Dispatchers.IO) {
                        runCatching { model?.delete(id) }.onFailure { editNote = "The message was not deleted. Try again." }
                    }
                }) { Text("Delete", color = Magenta) }
            },
            dismissButton = { TextButton(onClick = { deleteFor = null }) { Text("Cancel", color = Cyan) } },
        )
    }
    translateText?.let { t -> TranslateDialog(t, draftMode = false, onUse = null, onDismiss = { translateText = null }) }
    remindFor?.let { m ->
        val ev = m.eventId
        if (ev != null) LiveMessageReminderDialog(
            com.victorious.comms.MessageRef.MatrixEvent(roomId, ev), reminderPlace, room?.displayName() ?: roomId,
            m.body.ifBlank { if (m.image != null) "Photo" else if (m.audio != null) "Audio" else "" },
            onClose = { remindFor = null }, onSet = { reminderNote = it },
        )
    }
}

@Composable
fun HelpScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val text = remember {
        runCatching { ctx.assets.open("MANUAL.md").bufferedReader().use { it.readText() } }
            .getOrDefault("Manual not bundled in this build.")
    }
    Page("Help / Manual", actions = { TextButton(onClick = onBack) { Text("Back", color = Cyan) } }) {
        Text(
            text, color = MaterialTheme.colorScheme.onBackground, fontFamily = FontFamily.Monospace, fontSize = 13.sp,
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        )
    }
}

val SMS_PERMISSIONS = buildList {
    add(android.Manifest.permission.READ_SMS); add(android.Manifest.permission.SEND_SMS)
    add(android.Manifest.permission.RECEIVE_SMS)
    if (android.os.Build.VERSION.SDK_INT >= 33) add(android.Manifest.permission.POST_NOTIFICATIONS)
}.toTypedArray()

sealed class InboxEntry {
    abstract val key: String; abstract val title: String; abstract val subtitle: String; abstract val source: MessageSource; open val badge: String get() = source.label; open val dateMs: Long get() = 0L; open val unread: Boolean get() = false
    /** SIM / mail account / Matrix account / alias, shown under the title so two people with one name stay distinguishable. */
    open val accountLabel: String get() = ""
    data class Sms(val t: SmsThread) : InboxEntry() {
        override val key get() = smsInboxKey(t.threadId)
        override val title get() = t.address
        override val subtitle get() = t.snippet
        override val source get() = MessageSource.SMS
        override val dateMs get() = t.dateMs
        override val unread get() = t.unread
        override val accountLabel get() = "SMS · this phone"
    }
    /** Latest text with someone on one of Victorious's Twilio alias numbers. */
    data class Alias(val m: com.victorious.sms.twilio.AliasMessage) : InboxEntry() {
        override val key get() = "alias:${m.alias}:${m.peer}"
        override val title get() = m.peer
        override val subtitle get() = m.body
        override val source get() = MessageSource.SMS
        override val badge get() = "Alias …" + m.alias.takeLast(4)
        override val dateMs get() = m.dateMs
    }
    data class Matrix(val r: RoomSummary) : InboxEntry() {
        override val key get() = matrixInboxKey(r.accountId, r.id)
        override val title get() = r.name
        override val subtitle get() = if (r.unreadCount > 0) "${r.unreadCount} new · ${r.accountId}" else r.accountId
        override val source get() = r.source
        override val accountLabel get() = r.accountId
        override val dateMs get() = r.lastActivityMs
        override val unread get() = r.unreadCount > 0 || r.markedUnread
    }
    /** An email conversation (thread) in one account. Replies always use this account. */
    data class Mail(val r: com.victorious.mail.InboxRow) : InboxEntry() {
        override val key get() = "mail:" + r.key.encode() // = mailInboxKey for EMAIL rows
        override val title get() = r.title
        override val subtitle get() = r.snippet
        override val source get() = MessageSource.MATRIX
        override val badge get() = "Email"
        override val dateMs get() = r.dateMs
        override val unread get() = r.unread
        override val accountLabel get() = r.accountLabel + " · " + r.peerAddress
    }
    data class Bot(val kind: String, override val title: String, override val subtitle: String) : InboxEntry() {
        override val key get() = "bot:$kind"
        override val source get() = MessageSource.MATRIX
        override val badge get() = "Bot"
    }
}
