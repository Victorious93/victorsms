package com.victorious.sms.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.victorious.sms.assist.TeachMode
import com.victorious.sms.sms.CarrierMms
import com.victorious.sms.sms.IncomingSmsNotifications
import com.victorious.sms.sms.MmsReceipt
import com.victorious.sms.sms.SmsMessage
import com.victorious.sms.sms.SmsRepository
import com.victorious.sms.sms.SmsSubmission
import com.victorious.sms.sms.SmsSubmissionState
import com.victorious.sms.sms.SmsSubscriptions
import com.victorious.sms.ui.theme.Charcoal
import com.victorious.sms.ui.theme.CharcoalSurface
import com.victorious.sms.ui.theme.Cyan
import com.victorious.sms.ui.theme.Magenta
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/** Inbox key of an SMS thread; the Inbox and the thread screen must agree on it so a snooze applies to both. */
internal fun smsInboxKey(threadId: Long): String = "sms:$threadId"

/** One SMS thread (threadId >= 0) or a new message to [address] (threadId < 0). */
@Composable
fun SmsThreadScreen(threadId: Long, address: String, initialBody: String = "", onBack: () -> Unit) {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val repo = remember { SmsRepository(ctx) }
    val subscriptions = remember { SmsSubscriptions(ctx) }
    val scope = rememberCoroutineScope()
    var to by rememberSaveable { mutableStateOf(address) }
    var msgs by remember { mutableStateOf(emptyList<SmsMessage>()) }
    var draft by rememberSaveable { mutableStateOf(initialBody) }
    var teach by remember(threadId, to) { mutableStateOf(TeachMode()) }
    // Fail closed for restored, prefilled, copied and AI-generated drafts, including edits.
    var manual by remember(threadId, to) { mutableStateOf(draft.isEmpty()) }
    var requestKey by rememberSaveable { mutableStateOf(UUID.randomUUID().toString()) }
    var sending by remember { mutableStateOf(false) }
    var selectedSim by remember(to) { mutableStateOf(subscriptions.preferred(to)) }
    var status by remember { mutableStateOf<String?>(null) }
    var showMms by remember { mutableStateOf(false) }
    // Snooze from inside the thread (roadmap 7a): same inbox key and dialog as the Inbox long-press.
    var showSnooze by remember { mutableStateOf(false) }
    var snoozedUntil by remember { mutableStateOf<Long?>(null) }
    val snoozeRev by com.victorious.sms.sms.SnoozeAlarms.revisions.collectAsState()
    LaunchedEffect(threadId, snoozeRev) {
        snoozedUntil = if (threadId < 0) null else withContext(Dispatchers.IO) {
            com.victorious.sms.sms.SnoozeAlarms.active(ctx).firstOrNull { it.key == smsInboxKey(threadId) }?.untilMs
        }
    }
    // Opening the thread ends an Inbox "Mark as unread" (roadmap 10b).
    LaunchedEffect(threadId) { if (threadId > 0) withContext(Dispatchers.IO) { MarkedUnread.clear(ctx, smsInboxKey(threadId)) } }
    var translateText by remember { mutableStateOf<String?>(null) }
    var translateActionsFor by remember { mutableStateOf<String?>(null) }
    // Reminders on single messages (roadmap 7b): the thread is where tapping the reminder brings you back.
    val reminderPlace = remember(threadId, to) { if (threadId > 0 && to.isNotBlank()) com.victorious.comms.ReminderPlace.SmsThread(threadId, to.trim()) else null }
    val reminders = rememberPlaceReminders(reminderPlace)
    var remindFor by remember { mutableStateOf<Pair<com.victorious.comms.MessageRef, String>?>(null) }
    var mmsInitial by remember { mutableStateOf(emptyList<com.victorious.mail.AttachmentData>()) }
    var mmsItems by remember(threadId) { mutableStateOf(emptyList<com.victorious.sms.sms.MmsThreadItem>()) }
    val mmsReader = remember { com.victorious.sms.sms.MmsThreadReader(ctx) }
    var mmsReceipts by remember(to) { mutableStateOf(emptyList<MmsReceipt>()) }
    LaunchedEffect(to) {
        while (true) {
            mmsReceipts = withContext(Dispatchers.IO) { runCatching { CarrierMms.recent(ctx, to) }.getOrDefault(emptyList()) }
            delay(3_000)
        }
    }
    val twilio = remember { com.victorious.sms.twilio.TwilioCredentials(ctx) }
    var identity by remember(to) { mutableStateOf(twilio.resolve(to)) }
    var aliasMsgs by remember { mutableStateOf(emptyList<SmsMessage>()) }
    // Alias rows by their shown id: Twilio SID and status, so an AI-draft label and the delivery words can be shown.
    var aliasInfo by remember { mutableStateOf(emptyMap<Long, Pair<String, String>>()) }
    var aliasOrigins by remember { mutableStateOf(emptyMap<String, com.victorious.comms.Author>()) }
    var aliasOriginsRev by remember { mutableStateOf(0) }
    var pickIdentity by remember { mutableStateOf(false) }
    var mediaUrl by remember { mutableStateOf("") }
    // Paid action pending confirmation: (title, price text, action)
    var confirm by remember { mutableStateOf<AliasConfirm?>(null) }
    // The text Draft reply last put in the composer; typing keeps it so an edited draft is recorded as one.
    var aiDraft by remember(threadId, to) { mutableStateOf<String?>(null) }
    fun editDraft(text: String, typed: Boolean = false) {
        manual = text.isEmpty() || (typed && manual)
        if (!typed || text.isEmpty()) aiDraft = null
        draft = text
        requestKey = UUID.randomUUID().toString()
    }
    // Saved drafts (roadmap 10c): an unsent text comes back when the thread is opened again. A restored draft counts as not
    // typed by the owner (editDraft without typed), like other restored drafts. Saving waits until the restore was tried.
    var draftRestored by remember(threadId) { mutableStateOf(threadId <= 0) }
    LaunchedEffect(threadId) {
        if (threadId > 0) {
            val saved = withContext(Dispatchers.IO) { ChatDrafts.get(ctx, smsInboxKey(threadId)) }
            if (saved != null && draft.isEmpty()) editDraft(saved)
            draftRestored = true
        }
    }
    LaunchedEffect(threadId, draft, draftRestored) {
        if (threadId > 0 && draftRestored) {
            delay(600)
            withContext(Dispatchers.IO) { ChatDrafts.save(ctx, smsInboxKey(threadId), draft) }
        }
    }
    val latestDraft by androidx.compose.runtime.rememberUpdatedState(draft)
    val latestRestored by androidx.compose.runtime.rememberUpdatedState(draftRestored)
    androidx.compose.runtime.DisposableEffect(threadId) {
        onDispose {
            if (threadId > 0 && latestRestored) {
                val text = latestDraft
                kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch { ChatDrafts.save(ctx.applicationContext, smsInboxKey(threadId), text) }
            }
        }
    }
    LaunchedEffect(threadId, to, lifecycle) {
        msgs = emptyList()
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            repo.observeMessages(threadId, to).collect { messages ->
                msgs = messages
                val throughId = messages.filter { it.unread }.maxOfOrNull { it.id }
                if (threadId > 0 && throughId != null) {
                    withContext(Dispatchers.IO) {
                        runCatching { IncomingSmsNotifications.markRead(ctx, threadId, throughId) }
                    }
                }
            }
        }
    }
    LaunchedEffect(threadId, lifecycle) {
        if (threadId > 0) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            repo.observeMms(threadId).collect { items ->
                mmsItems = items
                // Reading the thread marks its received MMS read, like its texts.
                val last = items.filter { !it.outgoing }.maxOfOrNull { it.id }
                if (last != null) withContext(Dispatchers.IO) { runCatching { repo.markMmsReadThrough(threadId, last); IncomingSmsNotifications.markRead(ctx, repo.mmsInboxEntry(last) ?: return@runCatching) } }
            }
        }
    }
    // Alias messages with this person (both directions), fetched from Twilio. Never logged.
    LaunchedEffect(to, twilio.aliases, aliasOriginsRev) {
        while (twilio.isSet() && twilio.aliases.isNotEmpty() && to.isNotBlank()) {
            aliasMsgs = withContext(Dispatchers.IO) {
                runCatching {
                    val c = com.victorious.sms.twilio.TwilioClient(twilio)
                    twilio.aliases.flatMap { a -> c.aliasMessages(a, peer = com.victorious.sms.twilio.PhoneNumbers.normalize(to)) }
                        .map { SmsMessage(-(it.dateMs + it.sid.hashCode()), it.peer, "[alias …${it.alias.takeLast(4)}] " + it.body +
                            (if (it.numMedia > 0) " (+${it.numMedia} media)" else ""), it.dateMs, it.outgoing) }
                }.getOrDefault(aliasMsgs)
            }
            aliasInfo = withContext(Dispatchers.IO) {
                runCatching {
                    val c = com.victorious.sms.twilio.TwilioClient(twilio)
                    twilio.aliases.flatMap { a -> c.aliasMessages(a, peer = com.victorious.sms.twilio.PhoneNumbers.normalize(to)) }
                        .associate { -(it.dateMs + it.sid.hashCode()) to (it.sid to it.status) }
                }.getOrDefault(aliasInfo)
            }
            aliasOrigins = withContext(Dispatchers.IO) { com.victorious.sms.assist.DraftOrigins.authors(ctx) }
            delay(30_000)
        }
    }
    // iPhone reactions (roadmap 10d), opt-in: "Liked “…”" texts become an emoji under the text they quote. Only the phone's own
    // SMS rows (positive ids) take part; alias texts and pending sends stay as they are.
    val iphoneReactionsOn = remember { com.victorious.sms.sms.IphoneReactions.enabled(ctx) }
    val reactionView = remember(msgs, iphoneReactionsOn) {
        if (!iphoneReactionsOn) null
        else com.victorious.sms.sms.IphoneReactions.apply(msgs.filter { it.id > 0 }.sortedWith(compareBy({ it.dateMs }, { it.id }))
            .map { com.victorious.sms.sms.IphoneReactions.Msg(it.id, it.body, it.dateMs, incoming = !it.outgoing) })
    }
    val shown = mergeThread((msgs + aliasMsgs).distinctBy { it.id }, mmsItems)
        .filter { e -> val sms = e.sms; sms == null || reactionView?.hidden?.contains(sms.id) != true }
    // Search in this chat (roadmap 10e): every word must appear; matches newest first; ‹ › step through and scroll to them.
    var searchOpen by remember(threadId) { mutableStateOf(false) }
    var searchQuery by remember(threadId) { mutableStateOf("") }
    var searchAt by remember(threadId) { mutableStateOf(0) }
    val searchTexts = shown.map { e ->
        e.sms?.body ?: e.mms?.parts.orEmpty().filter { it.kind == com.victorious.sms.sms.MmsPartKind.TEXT }.mapNotNull { it.text }.joinToString("\n")
    }
    val searchHits = if (searchOpen) ChatSearch.matches(searchTexts, searchQuery) else emptyList()
    val currentHitKey = searchHits.getOrNull(searchAt.coerceAtMost((searchHits.size - 1).coerceAtLeast(0)))?.let { shown[it].key }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(currentHitKey) {
        val idx = shown.indexOfFirst { it.key == currentHitKey }
        if (idx >= 0) listState.animateScrollToItem(shown.size - 1 - idx)
    }
    val now = receiptClock(msgs.mapNotNull { it.receipt })
    Column(Modifier.fillMaxSize().background(Charcoal).safeDrawingPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (threadId >= 0) to else "New SMS", color = Cyan, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f))
            if (threadId >= 0) {
                TextButton(onClick = {
                    com.victorious.sms.block.Blocklist(ctx).set(to, com.victorious.sms.block.BlockAction.BLOCK)
                    status = "Blocked $to. Manage in Settings → Blocking & spam."
                }) { Text("Block", color = Magenta) }
            }
            if (threadId >= 0) {
                TextButton(onClick = { searchOpen = !searchOpen; if (!searchOpen) { searchQuery = ""; searchAt = 0 } }) {
                    Text(if (searchOpen) "Close search" else "Search", color = Cyan)
                }
            }
            if (threadId >= 0) {
                TextButton(onClick = { showSnooze = true }) { Text(if (snoozedUntil != null) "Snoozed" else "Snooze", color = Cyan) }
            }
            TextButton(onClick = onBack) { Text("Back", color = Cyan) }
        }
        if (showSnooze && threadId >= 0) {
            SnoozeDialog(smsInboxKey(threadId), to, snoozedUntil, onClose = { showSnooze = false }, onChanged = { status = it })
        }
        if (searchOpen && threadId >= 0) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(searchQuery, { searchQuery = it; searchAt = 0 }, placeholder = { Text("Search this chat") }, singleLine = true,
                    modifier = Modifier.weight(1f))
                ChatSearch.label(searchQuery, searchHits.size, searchAt)?.let { Text(it, color = Cyan, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 6.dp)) }
                // ‹ goes to older matches, › to newer ones.
                TextButton(enabled = searchHits.size > 1, onClick = { searchAt = ChatSearch.step(searchAt, searchHits.size, 1) }) { Text("‹", color = Cyan) }
                TextButton(enabled = searchHits.size > 1, onClick = { searchAt = ChatSearch.step(searchAt, searchHits.size, -1) }) { Text("›", color = Cyan) }
            }
        }
        if (threadId < 0) {
            OutlinedTextField(to, { to = it; requestKey = UUID.randomUUID().toString() },
                label = { Text("To") }, enabled = !sending, singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp))
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState, reverseLayout = true) {
            items(shown.asReversed(), key = { it.key }) { entry ->
                val mmsItem = entry.mms
                if (mmsItem != null) {
                    Column(Modifier.fillMaxWidth().clickable { translateActionsFor = if (translateActionsFor == entry.key) null else entry.key }
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                        horizontalAlignment = if (mmsItem.outgoing) Alignment.End else Alignment.Start) {
                        if (entry.key == currentHitKey) Text("Search match", color = Magenta, fontSize = 11.sp)
                        MmsBubble(mmsItem, mmsReader)
                        val mmsText = mmsItem.parts.filter { it.kind == com.victorious.sms.sms.MmsPartKind.TEXT }.mapNotNull { it.text }.filter { it.isNotBlank() }.joinToString("\n")
                        if (mmsText.isNotBlank()) TextButton(onClick = { translateText = mmsText }) { Text("Translate", color = Cyan, fontSize = 12.sp) }
                        if (translateActionsFor == entry.key && mmsText.isNotBlank()) {
                            TextButton(onClick = { status = if (MessageCopy.copy(ctx, mmsText)) "Copied." else "Nothing to copy."; translateActionsFor = null }) {
                                Text("Copy text", color = Cyan, fontSize = 12.sp)
                            }
                        }
                        if (translateActionsFor == entry.key && reminderPlace != null && mmsItem.id > 0) {
                            TextButton(onClick = {
                                remindFor = com.victorious.comms.MessageRef.MmsProviderMessage(mmsItem.id) to mmsText.ifBlank { "Picture message" }
                                translateActionsFor = null
                            }) { Text("Remind me", color = Cyan, fontSize = 12.sp) }
                        }
                        reminders["mms:" + mmsItem.id]?.let { Text("Reminder: " + reminderWhen(it), color = Cyan, fontSize = 12.sp) }
                    }
                    return@items
                }
                val m = entry.sms!!
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalAlignment = if (m.outgoing) Alignment.End else Alignment.Start) {
                    // Tapping a text opens a Translate button under it; tapping again closes it. Nothing is sent until Translate is tapped in the dialog.
                    Text(m.body, color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.background(CharcoalSurface, RoundedCornerShape(12.dp))
                            .then(if (entry.key == currentHitKey) Modifier.border(2.dp, Magenta, RoundedCornerShape(12.dp)) else Modifier)
                            .clickable { translateActionsFor = if (translateActionsFor == entry.key) null else entry.key }.padding(10.dp))
                    if (translateActionsFor == entry.key) Row {
                        if (m.body.isNotBlank()) {
                            TextButton(onClick = { translateText = m.body; translateActionsFor = null }) { Text("Translate", color = Cyan, fontSize = 12.sp) }
                        }
                        if (m.body.isNotBlank()) {
                            TextButton(onClick = { status = if (MessageCopy.copy(ctx, m.body)) "Copied." else "Nothing to copy."; translateActionsFor = null }) {
                                Text("Copy text", color = Cyan, fontSize = 12.sp)
                            }
                        }
                        // Only rows of the phone's SMS store (positive ids) can be reminded about; pending sends and alias texts cannot.
                        if (reminderPlace != null && m.id > 0) {
                            TextButton(onClick = { remindFor = com.victorious.comms.MessageRef.SmsProviderMessage(m.id) to m.body; translateActionsFor = null }) {
                                Text("Remind me", color = Cyan, fontSize = 12.sp)
                            }
                        }
                    }
                    reactionView?.reactions?.get(m.id)?.let { r ->
                        Text(r.joinToString(" "), fontSize = 14.sp, modifier = Modifier.padding(top = 2.dp))
                    }
                    reminders["sms:" + m.id]?.let { Text("Reminder: " + reminderWhen(it), color = Cyan, fontSize = 12.sp) }
                    if (m.receipt == null && m.id < 0 && m.outgoing) aliasInfo[m.id]?.let { (sid, st) ->
                        val made = aliasOrigins[com.victorious.sms.assist.DraftOrigins.aliasKey(sid)]?.let { a -> com.victorious.comms.DraftProvenance.label(a) }
                        val delivery = com.victorious.sms.twilio.AliasDelivery.label(true, st)
                        val line = listOfNotNull(made, delivery).joinToString(" · ")
                        if (line.isNotEmpty()) Text(line, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 3.dp), fontSize = 12.sp)
                    }
                    m.receipt?.let { receipt ->
                        val made = com.victorious.comms.DraftProvenance.label(receipt.author)?.let { "$it · " }.orEmpty()
                        Text("$made${receipt.statusLabel(now)} · ${receipt.sim.label}", color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 3.dp), fontSize = 12.sp)
                        if (!sending && draft.isBlank() && receipt.state(now) in setOf(
                                SmsSubmissionState.FAILED, SmsSubmissionState.PARTIAL, SmsSubmissionState.UNKNOWN,
                            )) {
                            TextButton(onClick = { editDraft(m.body) }) { Text("Copy to draft") }
                        }
                    }
                }
            }
        }
        status?.let { Text(it, color = Magenta, modifier = Modifier.padding(horizontal = 12.dp)) }
        if (threadId >= 0) androidx.compose.runtime.key(threadId, to) {
            Row(Modifier.fillMaxWidth()) {
                TextButton(onClick = { teach = teach.copy(takeover = !teach.takeover) }) {
                    Text(if (teach.takeover) "Resume AI" else "Take over")
                }
                if (threadId > 0) TeachPanel(threadId, msgs, teach) { teach = it }
                if (!teach.takeover) ReplyReview(msgs)
            }
        }
        // Removing AssistBar cancels its scope. A stale result cannot overwrite a manual edit.
        if (!teach.takeover) androidx.compose.runtime.key(threadId, to, identity) {
            val revision = requestKey
            AssistBar(to, { msgs.map { it.outgoing to it.body } }, draft, VoiceTarget.Mms { mmsInitial = listOf(it); showMms = true },
                simThread = if (identity == com.victorious.sms.twilio.Identity.Sim) threadId else 0L,
            ) {
                if (!sending && !teach.takeover && revision == requestKey) { editDraft(it); aiDraft = it }
            }
        }
        // Identity in use, always visible. Tap to change for this thread.
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Sending as: " + com.victorious.sms.twilio.IdentityResolver.label(identity),
                color = if (identity is com.victorious.sms.twilio.Identity.Alias) Magenta else Cyan, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f))
            if (twilio.isSet() && twilio.aliases.isNotEmpty()) {
                TextButton(enabled = !sending, onClick = { pickIdentity = true }) { Text("Change", color = Cyan, fontSize = 12.sp) }
                val id = identity
                if (id is com.victorious.sms.twilio.Identity.Alias && to.isNotBlank()) {
                    TextButton(onClick = {
                        val dest = com.victorious.sms.twilio.PhoneNumbers.normalize(to)
                        if (twilio.myPhone.isBlank()) { status = "Set your real phone number in Settings → Twilio alias number first."; return@TextButton }
                        scope.launch {
                            val price = withContext(Dispatchers.IO) { runCatching { com.victorious.sms.twilio.TwilioClient(twilio).voicePricePerMinute(dest) }.getOrNull() }
                            confirm = AliasConfirm("Masked call from alias …${id.number.takeLast(4)}?", price?.let { "about $it per leg (2 legs: your phone + the callee)" }, null) {
                                com.victorious.sms.twilio.TwilioClient(twilio).bridgeCall(id.number, twilio.myPhone, dest)
                                "Calling your phone; answer to connect. They will see your alias."
                            }
                        }
                    }) { Text("Masked call", color = Magenta, fontSize = 12.sp) }
                }
            }
        }
        if (identity == com.victorious.sms.twilio.Identity.Sim && to.isNotBlank()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                SmsSimPicker(selectedSim, onSelected = {
                    subscriptions.setPreferred(to, it)
                    selectedSim = it
                }, enabled = !sending)
            }
        }
        if (identity == com.victorious.sms.twilio.Identity.Sim && to.isNotBlank()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(enabled = !sending, onClick = { showMms = true }) { Text("Photo / audio MMS", color = Cyan) }
                mmsReceipts.firstOrNull()?.let { Text(it.status() + " · " + it.simLabel, fontSize = 11.sp, modifier = Modifier.weight(1f)) }
            }
        }
        if (identity is com.victorious.sms.twilio.Identity.Alias) {
            OutlinedTextField(mediaUrl, { mediaUrl = it.trim() }, label = { Text("MMS image URL (public https, optional)") }, singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp))
        }
        com.victorious.sms.sms.SmsSegments.label(draft, identity is com.victorious.sms.twilio.Identity.Alias)?.let {
            Text(it, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 16.dp))
        }
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(draft, { editDraft(it, typed = true) }, placeholder = { Text("Text message") },
                modifier = Modifier.weight(1f), enabled = !sending)
            Spacer(Modifier.padding(4.dp))
            Button(enabled = !sending && (draft.isNotBlank() || mediaUrl.isNotBlank()) && to.isNotBlank(), onClick = {
                if (sending) return@Button
                val text = draft; val dest = to; val id = identity; val media = mediaUrl.ifBlank { null }
                val sim = selectedSim
                val key = requestKey
                val started = teach.session
                val typedByOwner = manual
                val author = com.victorious.comms.DraftProvenance.author(aiDraft, text)
                sending = true
                scope.launch {
                    try {
                        if (id is com.victorious.sms.twilio.Identity.Alias) {
                            val price = withContext(Dispatchers.IO) { runCatching { com.victorious.sms.twilio.TwilioClient(twilio).smsPrice("US") }.getOrNull() }
                            val recipient = com.victorious.sms.twilio.PhoneNumbers.normalize(dest)
                            val warning = com.victorious.sms.twilio.UnknownSends.WARNING
                                .takeIf { twilio.unknownSends.contains(id.number, recipient, text, media) }
                            confirm = AliasConfirm(if (media != null) "Send MMS from alias …${id.number.takeLast(4)}?" else "Send SMS from alias …${id.number.takeLast(4)}?",
                                price?.let { if (media != null) "SMS rate about $it; MMS is billed at Twilio's (higher) MMS rate" else "about $it" }, warning) {
                                val sid = com.victorious.sms.twilio.TwilioClient(twilio).sendMessage(id.number, recipient, text, media)
                                // Record the AI-draft origin for the label. A failure here only means no label.
                                if (sid.isNotBlank()) runCatching { com.victorious.sms.assist.DraftOrigins.record(ctx, com.victorious.sms.assist.DraftOrigins.aliasKey(sid), author) }
                                aliasOriginsRev++
                                editDraft("")
                                mediaUrl = ""
                                "Sent via Twilio from your alias."
                            }
                        } else {
                            when (val result = withContext(Dispatchers.IO) {
                                repo.send(dest, text, author, sim, key)
                            }) {
                                is SmsSubmission.Tracked -> {
                                    teach = teach.submitted(started, result.receipt, typedByOwner)
                                    editDraft("")
                                    status = null
                                }
                                is SmsSubmission.Refused -> status = result.reason
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        status = "Check SMS activity before sending again."
                    } finally {
                        sending = false
                    }
                }
            }) { Text("Send") }
        }
    }

    translateText?.let { t -> TranslateDialog(t, draftMode = false, onUse = null, onDismiss = { translateText = null }) }
    val remind = remindFor
    if (remind != null && reminderPlace != null) {
        LiveMessageReminderDialog(remind.first, reminderPlace, to, remind.second, onClose = { remindFor = null }, onSet = { status = it })
    }

    if (showMms) MmsComposeDialog(to, selectedSim, onDismiss = { showMms = false; mmsInitial = emptyList() }, onStatus = { status = it }, initial = mmsInitial)

    if (pickIdentity) {
        val options = listOf(com.victorious.sms.twilio.Identity.Sim) + twilio.aliases.sorted().map { com.victorious.sms.twilio.Identity.Alias(it) }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pickIdentity = false },
            title = { Text("Send this thread as") },
            text = {
                Column {
                    options.forEach { o ->
                        TextButton(onClick = { twilio.setThreadIdentity(to, o); identity = twilio.resolve(to); pickIdentity = false }) {
                            Text((if (o == identity) "● " else "○ ") + com.victorious.sms.twilio.IdentityResolver.label(o))
                        }
                    }
                    TextButton(onClick = { twilio.setThreadIdentity(to, null); identity = twilio.resolve(to); pickIdentity = false }) {
                        Text("Use default (" + com.victorious.sms.twilio.IdentityResolver.label(twilio.defaultIdentity) + ")")
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickIdentity = false }) { Text("Close") } },
        )
    }
    confirm?.let { (title, price, warning, action) ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(title) },
            text = { Text((warning?.let { it + "\n\n" } ?: "") + "This is charged to your Twilio account: " + (price ?: "price could not be loaded (see twilio.com/pricing)") +
                ". Nothing is sent or dialled unless you tap Confirm.") },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    scope.launch { status = runCatching { withContext(Dispatchers.IO) { action() } }.getOrElse { com.victorious.sms.twilio.sendErrorText(it) } }
                }) { Text("Confirm", color = Magenta) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
}


/** A charged alias action waiting for the owner's tap. */
private data class AliasConfirm(val title: String, val price: String?, val warning: String?, val action: suspend () -> String)

/** One row of the thread: a text or an MMS. [key] is unique across both, since their ids come from different tables. */
internal class ThreadEntry(val sms: SmsMessage?, val mms: com.victorious.sms.sms.MmsThreadItem?) {
    val key: String get() = if (mms != null) "m${mms.id}" else "s${sms!!.id}"
    val dateMs: Long get() = mms?.dateMs ?: sms!!.dateMs
}

/** Texts and MMS in date order; equal times keep texts before MMS so the order is stable. */
internal fun mergeThread(sms: List<SmsMessage>, mms: List<com.victorious.sms.sms.MmsThreadItem>): List<ThreadEntry> =
    (sms.map { ThreadEntry(it, null) } + mms.map { ThreadEntry(null, it) }).sortedWith(compareBy<ThreadEntry> { it.dateMs }.thenBy { if (it.mms != null) 1 else 0 })
