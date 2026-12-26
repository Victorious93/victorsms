package com.victorious.sms.ui.screens

import android.content.Intent
import android.net.Uri
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.victorious.mail.*
import com.victorious.sms.mail.AttachmentInput
import com.victorious.sms.mail.ReceivedAttachments
import com.victorious.sms.mail.MailRepository
import com.victorious.sms.mail.OAuthRegistry
import com.victorious.sms.mail.StoredAccount
import com.victorious.sms.ui.theme.Charcoal
import com.victorious.sms.ui.theme.CharcoalSurface
import com.victorious.sms.ui.theme.Cyan
import com.victorious.sms.ui.theme.Magenta
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/** Email accounts: manual IMAP/SMTP setup (TLS required), test connection, remove. OAuth providers appear only when this project has a client registration for them. */
@Composable
fun MailAccountsScreen(onDrafts: () -> Unit = {}, onBack: () -> Unit) {
    val ctx = LocalContext.current; val repo = remember { MailRepository.get(ctx) }; val scope = rememberCoroutineScope()
    var accounts by remember { mutableStateOf(repo.storedAccounts()) }
    var adding by remember { mutableStateOf(accounts.isEmpty()) }
    Page("Email accounts", actions = { TextButton(onClick = onBack) { Text("Back", color = Cyan) } }) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            accounts.forEach { a ->
                Row(Modifier.fillMaxWidth().background(CharcoalSurface, RoundedCornerShape(8.dp)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(a.displayName, color = MaterialTheme.colorScheme.onBackground, fontWeight = FontWeight.SemiBold); Text("${a.address} · ${a.imapHost}", color = Cyan, fontSize = 12.sp) }
                    TextButton(onClick = { repo.removeAccount(a.id); accounts = repo.storedAccounts() }) { Text("Remove", color = Magenta) }
                }
            }
            val draftCount = remember(accounts) { runCatching { repo.db.draftCount() }.getOrDefault(0) }
            TextButton(onClick = onDrafts) { Text(if (draftCount > 0) "Drafts (" + draftCount + ")" else "Drafts", color = Cyan) }
            if (!adding) TextButton(onClick = { adding = true }) { Text("Add account", color = Cyan) }
            else {
                var addr by remember { mutableStateOf("") }; var name by remember { mutableStateOf("") }; var user by remember { mutableStateOf("") }; var pw by remember { mutableStateOf("") }
                var ih by remember { mutableStateOf("") }; var ip by remember { mutableStateOf("993") }; var isTls by remember { mutableStateOf(true) }
                var sh by remember { mutableStateOf("") }; var sp by remember { mutableStateOf("465") }; var sTls by remember { mutableStateOf(true) }
                var pin by remember { mutableStateOf("") }; var msg by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }
                Text("Add an email account (manual setup)", color = Cyan, fontWeight = FontWeight.Bold)
                Text("Servers must use TLS (implicit TLS or STARTTLS); plaintext is not offered. Certificates are validated; for a private server you can pin its certificate fingerprint below.", color = MaterialTheme.colorScheme.onBackground, fontSize = 12.sp)
                if (OAuthRegistry.configuredProviders.isEmpty()) Text("Sign in with Google/Microsoft is not available in this build: it needs this project's own OAuth client registration per provider. Use an app password with manual setup.", color = Magenta, fontSize = 12.sp)
                OutlinedTextField(addr, { addr = it; if (user.isEmpty() || user == addr.dropLast(1)) user = it }, label = { Text("Email address") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(name, { name = it }, label = { Text("Your name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(user, { user = it }, label = { Text("Username") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(pw, { pw = it }, label = { Text("Password / app password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                Row { OutlinedTextField(ih, { ih = it }, label = { Text("IMAP host") }, singleLine = true, modifier = Modifier.weight(2f)); OutlinedTextField(ip, { ip = it }, label = { Text("Port") }, singleLine = true, modifier = Modifier.weight(1f)) }
                Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(isTls, { isTls = it; ip = if (it) "993" else "143" }); Text(if (isTls) "IMAP: implicit TLS" else "IMAP: STARTTLS (required)", color = MaterialTheme.colorScheme.onBackground) }
                Row { OutlinedTextField(sh, { sh = it }, label = { Text("SMTP host") }, singleLine = true, modifier = Modifier.weight(2f)); OutlinedTextField(sp, { sp = it }, label = { Text("Port") }, singleLine = true, modifier = Modifier.weight(1f)) }
                Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(sTls, { sTls = it; sp = if (it) "465" else "587" }); Text(if (sTls) "SMTP: implicit TLS" else "SMTP: STARTTLS (required)", color = MaterialTheme.colorScheme.onBackground) }
                OutlinedTextField(pin, { pin = it }, label = { Text("Pin server certificate SHA-256 (optional, private servers)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                msg?.let { Text(it, color = if (it.startsWith("Connected")) Cyan else Magenta) }
                Button(enabled = !busy && addr.contains('@') && ih.isNotBlank() && sh.isNotBlank() && pw.isNotEmpty(), onClick = {
                    busy = true; msg = null
                    val acct = StoredAccount(UUID.randomUUID().toString(), addr.trim(), name.ifBlank { addr.substringBefore('@') }, user.ifBlank { addr }.trim(), ih.trim(), ip.toIntOrNull() ?: 993, if (isTls) Security.SSL_TLS else Security.STARTTLS,
                        sh.trim(), sp.toIntOrNull() ?: 465, if (sTls) Security.SSL_TLS else Security.STARTTLS, null, pin.trim().ifBlank { null }, pin.trim().ifBlank { null })
                    scope.launch {
                        val err = withContext(Dispatchers.IO) { repo.test(acct, pw) }
                        if (err == null) { withContext(Dispatchers.IO) { repo.addAccount(acct, pw); repo.syncAll() }; accounts = repo.storedAccounts(); adding = false; pw = ""; msg = null } else msg = "Could not connect: $err"
                        busy = false
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "Checking…" else "Test and add") }
            }
        }
    }
}

/** One email conversation (thread): messages newest last, with Reply / Reply all / Forward that always use THIS account. */
@Composable
fun MailThreadScreen(accountId: String, threadKey: String, onReply: (mode: String, ref: String) -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current; val repo = remember { MailRepository.get(ctx) }; val scope = rememberCoroutineScope()
    var msgs by remember { mutableStateOf(repo.db.messages(accountId, threadKey)) }
    var remote by remember { mutableStateOf(setOf<Long>()) }
    var attachmentStatus by remember { mutableStateOf<String?>(null) }
    var attachmentBusy by remember { mutableStateOf(false) }
    var pendingSave by remember { mutableStateOf<AttachmentData?>(null) }
    val saveAttachment = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val item = pendingSave
        pendingSave = null
        if (uri != null && item != null) {
            attachmentBusy = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { ReceivedAttachments.save(ctx, item, uri) }
                    attachmentStatus = "Saved the selected attachment."
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    attachmentStatus = "Save failed; the selected destination may contain an incomplete file."
                } finally {
                    attachmentBusy = false
                }
            }
        } else if (uri != null) {
            attachmentStatus = "Attachment selection expired. Choose the attachment again."
        }
    }
    fun shareAttachment(item: AttachmentData) {
        if (attachmentBusy || pendingSave != null) return
        attachmentBusy = true
        scope.launch {
            try {
                val intent = withContext(Dispatchers.IO) { ReceivedAttachments.share(ctx, item) }
                ctx.startActivity(Intent.createChooser(intent, "Save with File-Manager or share"))
                attachmentStatus = "Choose File-Manager to save, or another trusted app to share. No save or delivery is confirmed yet."
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                attachmentStatus = "Could not prepare this attachment. Use Save instead (especially for larger files)."
            } finally {
                attachmentBusy = false
            }
        }
    }

    val acct = remember { repo.storedAccounts().firstOrNull { it.id == accountId } }
    LaunchedEffect(Unit) { msgs.filter { !it.seen }.forEach { m -> repo.db.markSeen(m.accountId, m.folder, m.uid); scope.launch(Dispatchers.IO) { runCatching { repo.account(accountId)?.let { ImapClient(it).setSeen(m.folder, m.uid, true) } } } } }
    // Search in this conversation (roadmap 10e, extended to email): subject, body and attachment names of the emails on this phone.
    var searchOpen by remember(accountId, threadKey) { mutableStateOf(false) }
    var searchQuery by remember(accountId, threadKey) { mutableStateOf("") }
    var searchAt by remember(accountId, threadKey) { mutableStateOf(0) }
    val searchTexts = msgs.map { ChatSearch.mailText(it.subject, it.text, it.html, it.attachments.map { a -> a.filename }) }
    val searchHits = if (searchOpen) ChatSearch.matches(searchTexts, searchQuery) else emptyList()
    val currentHitKey = searchHits.getOrNull(searchAt.coerceAtMost((searchHits.size - 1).coerceAtLeast(0)))?.let { i -> msgs[i].let { "${it.folder}/${it.uid}" } }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(currentHitKey) {
        val idx = msgs.indexOfFirst { "${it.folder}/${it.uid}" == currentHitKey }
        if (idx >= 0) listState.animateScrollToItem(idx)
    }
    Page(msgs.firstOrNull()?.subject ?: "Email", actions = {
        SnoozeHeaderButton(mailInboxKey(accountId, threadKey), msgs.firstOrNull()?.subject ?: "Email")
        TextButton(onClick = { searchOpen = !searchOpen; if (!searchOpen) { searchQuery = ""; searchAt = 0 } }) {
            Text(if (searchOpen) "Close search" else "Search", color = Cyan)
        }
        TextButton(onClick = onBack) { Text("Back", color = Cyan) }
    }) {
        Column(Modifier.fillMaxSize()) {
            if (searchOpen) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(searchQuery, { searchQuery = it; searchAt = 0 }, placeholder = { Text("Search this chat") }, singleLine = true,
                        modifier = Modifier.weight(1f))
                    ChatSearch.label(searchQuery, searchHits.size, searchAt)?.let { Text(it, color = Cyan, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 6.dp)) }
                    TextButton(enabled = searchHits.size > 1, onClick = { searchAt = ChatSearch.step(searchAt, searchHits.size, 1) }) { Text("‹", color = Cyan) }
                    TextButton(enabled = searchHits.size > 1, onClick = { searchAt = ChatSearch.step(searchAt, searchHits.size, -1) }) { Text("›", color = Cyan) }
                }
            }
            Text("Account: ${acct?.address ?: accountId} (replies go out from this account)", color = Cyan, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
            attachmentStatus?.let { Text(it, color = Cyan, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp)) }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState) {
                items(msgs, key = { "${it.folder}/${it.uid}" }) { m ->
                    val hit = "${m.folder}/${m.uid}" == currentHitKey
                    if (hit) Text("Search match", color = Magenta, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 12.dp))
                    Column(Modifier.fillMaxWidth().padding(10.dp).background(CharcoalSurface, RoundedCornerShape(10.dp))
                        .then(if (hit) Modifier.border(2.dp, Magenta, RoundedCornerShape(10.dp)) else Modifier).padding(10.dp)) {
                        Text(m.from.joinToString(), color = Magenta, fontSize = 12.sp)
                        Text("To: ${m.to.joinToString()}" + if (m.cc.isNotEmpty()) "  Cc: ${m.cc.joinToString()}" else "", color = Cyan.copy(alpha = .7f), fontSize = 11.sp)
                        val html = m.html
                        if (html != null && m.text.isNullOrBlank()) {
                            val r = remember(m.uid, m.uid in remote) { HtmlSanitizer.sanitize(html, allowRemoteImages = m.uid in remote) }
                            AndroidView(factory = { c -> WebView(c).apply { settings.javaScriptEnabled = false; settings.allowFileAccess = false; settings.allowContentAccess = false; settings.blockNetworkLoads = (m.uid !in remote); setBackgroundColor(0); webViewClient = object : WebViewClient() { override fun shouldOverrideUrlLoading(v: WebView, req: android.webkit.WebResourceRequest): Boolean { runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, req.url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }; return true } } } },
                                update = { it.loadDataWithBaseURL(null, "<html><body style='color:#ddd;font-family:sans-serif'>${r.html}</body></html>", "text/html", "utf-8", null) }, modifier = Modifier.fillMaxWidth().heightIn(min = 80.dp, max = 400.dp))
                            if (r.blockedRemoteImages > 0) TextButton(onClick = { remote = remote + m.uid }) { Text("${r.blockedRemoteImages} remote image(s) blocked — show for this message", color = Cyan, fontSize = 12.sp) }
                        } else Text(m.text.orEmpty(), color = MaterialTheme.colorScheme.onBackground)
                        m.attachments.forEach { a ->
                            Column {
                                Text("📎 ${a.filename} (${a.bytes.size} B)", color = Cyan, fontSize = 12.sp)
                                Row {
                                    TextButton(enabled = !attachmentBusy && pendingSave == null, onClick = {
                                        pendingSave = a
                                        try {
                                            saveAttachment.launch(AttachmentInput.safeName(a.filename))
                                        } catch (_: RuntimeException) {
                                            pendingSave = null
                                            attachmentStatus = "No document picker is available."
                                        }
                                    }) { Text("Save") }
                                    TextButton(enabled = !attachmentBusy && pendingSave == null, onClick = { shareAttachment(a) }) {
                                        Text("Share / File-Manager")
                                    }
                                }
                            }
                        }
                        OmittedAttachments.readerNotice(m.omittedAttachments).takeIf { it.isNotEmpty() }?.let { lines ->
                            Column(Modifier.fillMaxWidth().padding(top = 6.dp).background(Charcoal, RoundedCornerShape(8.dp)).padding(8.dp)) {
                                lines.forEachIndexed { i, line -> Text(line, color = if (i == 0) Magenta else Cyan, fontSize = 12.sp) }
                            }
                        }
                        Row { listOf("reply" to "Reply", "replyall" to "Reply all", "forward" to "Forward").forEach { (k, l) -> TextButton(onClick = { onReply(k, "${m.folder}/${m.uid}") }) { Text(l, color = Cyan) } } }
                    }
                }
            }
        }
    }
}

/** Compose / reply / reply-all / forward. The From identity is the selected account; Send queues in the durable outbox and shows the real state. */
@Composable
fun MailComposeScreen(accountId: String, mode: String, ref: String, sharedUris: List<Uri>? = null, onDone: () -> Unit) {
    val ctx = LocalContext.current; val repo = remember { MailRepository.get(ctx) }; val scope = rememberCoroutineScope()
    val stored = remember { repo.storedAccounts() }
    var acctId by remember { mutableStateOf(accountId.ifBlank { stored.firstOrNull()?.id.orEmpty() }) }
    val parent = remember(ref) { ref.split("/", limit = 2).takeIf { it.size == 2 }?.let { p -> repo.db.messages(accountId).firstOrNull { it.folder == p[0] && it.uid == p[1].toLongOrNull() } } }
    val seed = remember(parent, mode) { val a = repo.account(acctId); if (parent != null && a != null) when (mode) { "reply" -> Compose.reply(parent, a, "", false, ""); "replyall" -> Compose.reply(parent, a, "", true, ""); "forward" -> Compose.forward(parent, a, emptyList(), "", ""); else -> null } else null }
    var to by remember { mutableStateOf(seed?.to?.joinToString { it.address }.orEmpty()) }; var cc by remember { mutableStateOf(seed?.cc?.joinToString { it.address }.orEmpty()) }; var bcc by remember { mutableStateOf("") }
    var subject by remember { mutableStateOf(seed?.subject.orEmpty()) }; var body by remember { mutableStateOf(seed?.body.orEmpty()) }
    var atts by remember { mutableStateOf(seed?.attachments.orEmpty()) }; var status by remember { mutableStateOf<String?>(null) }
    var loadingAttachments by remember { mutableStateOf(false) }
    var sharedReviewed by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    // Resuming a saved draft: mode "draft", ref = draft id. Saving again keeps this id; sending removes the draft.
    val resumeId = if (mode == "draft") ref.takeIf { it.isNotBlank() } else null
    var draftId by remember { mutableStateOf(resumeId) }
    var resumeWarning by remember { mutableStateOf<String?>(null) }
    var resumeIrt by remember { mutableStateOf<String?>(null) }
    var resumeRefs by remember { mutableStateOf<List<String>>(emptyList()) }
    var confirmDelete by remember { mutableStateOf(false) }
    var attachmentsMissing by remember { mutableStateOf(false) }
    LaunchedEffect(resumeId) {
        if (resumeId != null) {
            val loaded = withContext(Dispatchers.IO) {
                try { Triple(repo.db.draft(resumeId), null as String?, false) }
                catch (e: com.victorious.sms.mail.MailAttachmentUnreadableException) { Triple(repo.db.draftWithoutAttachments(resumeId), e.message ?: "An attachment cannot be read.", true) }
                catch (e: Exception) { Triple(null, "This draft cannot be opened.", true) }
            }
            val d = loaded.first
            if (d == null) { resumeWarning = loaded.second ?: "This draft no longer exists."; draftId = null }
            else {
                if (d.accountId.isNotBlank()) acctId = d.accountId
                to = d.to.joinToString { it.address }; cc = d.cc.joinToString { it.address }; bcc = d.bcc.joinToString { it.address }
                subject = d.subject; body = d.body; atts = d.attachments
                resumeIrt = d.inReplyTo; resumeRefs = d.references
                if (loaded.third) attachmentsMissing = true
                if (loaded.third) resumeWarning = (loaded.second ?: "An attachment cannot be read.") + " Its attachments were not loaded; saving or sending now would leave them out."
            }
        }
    }
    fun attach(uris: List<Uri>, fromShare: Boolean = false) {
        if (uris.isEmpty() || loadingAttachments || sending) return
        loadingAttachments = true
        status = null
        val existing = atts
        scope.launch {
            try {
                val added = withContext(Dispatchers.IO) { AttachmentInput.load(ctx, uris, existing) }
                atts = existing + added
                if (fromShare) sharedReviewed = true
                status = "Attachments added. Check the recipient and files before sending."
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                status = "Could not add files. Check file access and limits: 8 files, 5 MiB each, 10 MiB total."
            } finally {
                loadingAttachments = false
            }
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> attach(uris) }
    var forwardNotice by remember { mutableStateOf<String?>(null) }
    // Until the original message's cached attachments are loaded, Send / Save draft / Attach files stay disabled so a quick
    // tap cannot send or save the forward without the attachments that should be included.
    var forwardLoading by remember { mutableStateOf(mode == "forward" && parent != null) }
    LaunchedEffect(parent, mode) {
        val p = parent
        if (mode == "forward" && p != null) {
          try {
            val fa = withContext(Dispatchers.IO) { runCatching { repo.db.forwardAttachments(p.accountId, p.folder, p.uid) }.getOrNull() }
            if (fa != null) {
                atts = fa.attachments
                val notes = ArrayList<String>()
                if (fa.attachments.isNotEmpty()) notes.add(fa.attachments.size.toString() + (if (fa.attachments.size == 1) " attachment" else " attachments") + " from the original message included. Remove any you do not want to forward.")
                if (fa.evicted && fa.notCached.isNotEmpty()) notes.add("The attachments of this message are no longer kept on this phone (older saved attachments were removed to stay within the storage limit), so they are not included.")
                else if (!fa.known && fa.notCached.isNotEmpty()) notes.add("Attachments of this message were not saved on this phone (it was received before attachment saving existed), so they are not included.")
                else if (fa.notCached.isNotEmpty()) notes.add("Not included because larger than 5 MiB: " + fa.notCached.joinToString(", "))
                if (fa.unreadable.isNotEmpty()) notes.add("Not included because missing or cannot be unlocked: " + fa.unreadable.joinToString(", "))
                forwardNotice = notes.joinToString(" ").ifBlank { null }
            } else forwardNotice = "The attachments of this message could not be checked, so none are included."
          } finally { forwardLoading = false }
        }
    }
    fun addrs(s: String) = s.split(',', ';', ' ').map { it.trim() }.filter { it.contains('@') }.map { Addr(it) }
    fun build(): Draft = Draft(draftId ?: UUID.randomUUID().toString(), acctId, addrs(to), addrs(cc), addrs(bcc), subject.replace('\n', ' '), body, atts, if (resumeId != null) resumeIrt else seed?.inReplyTo, if (resumeId != null) resumeRefs else seed?.references.orEmpty())
    Page("Compose email", actions = { TextButton(onClick = onDone) { Text("Cancel", color = Cyan) } }) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("From:", color = Cyan, fontSize = 12.sp)
            stored.forEach { a -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { acctId = a.id }) { RadioButton(acctId == a.id, { acctId = a.id }); Text("${a.displayName} <${a.address}>", color = MaterialTheme.colorScheme.onBackground) } }
            if (stored.isEmpty()) Text("Add an email account first (Settings → Email accounts).", color = Magenta)
            forwardNotice?.let { Text(it, color = Magenta, fontSize = 12.sp, modifier = Modifier.fillMaxWidth().background(CharcoalSurface, RoundedCornerShape(8.dp)).padding(8.dp)) }
            if (mode == "forward") OmittedAttachments.forwardWarning(mode, parent?.omittedAttachments.orEmpty())?.let { warning ->
                Text(warning, color = Magenta, fontSize = 12.sp, modifier = Modifier.fillMaxWidth().background(CharcoalSurface, RoundedCornerShape(8.dp)).padding(8.dp))
            }
            resumeWarning?.let { Text(it, color = Magenta, fontSize = 12.sp, modifier = Modifier.fillMaxWidth().background(CharcoalSurface, RoundedCornerShape(8.dp)).padding(8.dp)) }
            OutlinedTextField(to, { to = it }, label = { Text("To") }, modifier = Modifier.fillMaxWidth()); OutlinedTextField(cc, { cc = it }, label = { Text("Cc") }, modifier = Modifier.fillMaxWidth()); OutlinedTextField(bcc, { bcc = it }, label = { Text("Bcc") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(subject, { subject = it }, label = { Text("Subject") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(body, { body = it }, label = { Text("Message") }, minLines = 6, modifier = Modifier.fillMaxWidth())
            if (sharedUris != null && !sharedReviewed) {
                Text("Files shared to VictorSMS are reviewed here as email attachments. This is not an MMS or TextNow send.", color = Magenta, fontSize = 12.sp)
                if (sharedUris.isEmpty()) Text("No supported shared files. Pick files manually.", color = Magenta)
                else OutlinedButton(enabled = !loadingAttachments && !forwardLoading && !sending && AttachmentInput.canAdd(atts), onClick = { attach(sharedUris, true) }) {
                    Text("Review and attach ${sharedUris.size} shared file(s)")
                }
            }
            atts.forEachIndexed { index, item ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("📎 ${item.filename} (${item.bytes.size} B)", color = Cyan, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    TextButton(enabled = !loadingAttachments && !forwardLoading && !sending, onClick = { atts = atts.filterIndexed { i, _ -> i != index } }) { Text("Remove") }
                }
            }
            Row {
                TextButton(enabled = !loadingAttachments && !forwardLoading && !sending && AttachmentInput.canAdd(atts), onClick = { pick.launch(arrayOf("*/*")) }) { Text("Attach files", color = Cyan) }
                TextButton(enabled = !attachmentsMissing && !loadingAttachments && !forwardLoading && !sending && !AttachmentInput.overLimit(atts) && acctId.isNotBlank(), onClick = {
                    val draft = build()
                    scope.launch {
                        val saved = withContext(Dispatchers.IO) { runCatching { repo.db.saveDraft(draft) }.isSuccess }
                        status = if (saved) "Draft saved on this phone" else "Draft could not be saved"
                    }
                }) { Text("Save draft", color = Cyan) }
            }
            if (loadingAttachments) Text("Reading selected files…", color = Cyan)
            if (!forwardLoading) AttachmentInput.limitNotice(atts)?.let { Text(it, color = Magenta, fontSize = 12.sp, modifier = Modifier.fillMaxWidth().background(CharcoalSurface, RoundedCornerShape(8.dp)).padding(8.dp)) }
            if (forwardLoading) Text("Loading attachments from the original message…", color = Cyan)
            status?.let { Text(it, color = Cyan) }
            Button(enabled = !attachmentsMissing && !loadingAttachments && !forwardLoading && !sending && !AttachmentInput.overLimit(atts) && acctId.isNotBlank() && addrs(to + "," + cc + "," + bcc).isNotEmpty(), onClick = {
                val d = build()
                sending = true
                status = "Sending…"
                scope.launch {
                    try {
                        val result = withContext(Dispatchers.IO) {
                            val item = repo.outbox.enqueue(d)
                            // The outbox item now holds its own encrypted copies of the attachments, so the saved draft can go.
                            if (resumeId != null) runCatching { repo.db.deleteDraft(resumeId) }
                            repo.flushOutbox()
                            repo.db.SqlOutboxStore().get(item.draft.id)
                        }
                        status = when (result?.state) {
                            OutState.SENT -> "Sent"
                            OutState.QUEUED -> "Queued — will be sent when the connection is back (see Outbox)"
                            OutState.UNCERTAIN -> "Connection lost while sending — it may have been delivered. See Outbox before sending again."
                            else -> "Not sent: ${result?.detail}"
                        }
                        if (result?.state == OutState.SENT) onDone()
                        // A queued or uncertain message must be handled in Outbox, not resubmitted from this composer.
                        if (result?.state != OutState.QUEUED && result?.state != OutState.UNCERTAIN) sending = false
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        status = "Send outcome unavailable. Check Outbox before trying again."
                        // Do not allow another submission with a new id when delivery is unknown.
                    }
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("Send") }
            if (draftId != null) TextButton(enabled = !sending, onClick = { confirmDelete = true }) { Text("Delete draft", color = Magenta) }
        }
    }
    if (confirmDelete && draftId != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this draft?") },
            text = { Text("The draft and its saved attachments will be removed from this phone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    val id = draftId!!
                    scope.launch { withContext(Dispatchers.IO) { runCatching { repo.db.deleteDraft(id) } }; onDone() }
                }) { Text("Delete", color = Magenta) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel", color = Cyan) } },
        )
    }
}

/** Outbox with honest states. UNCERTAIN items are never re-sent automatically: the owner chooses. */
@Composable
fun MailOutboxScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current; val repo = remember { MailRepository.get(ctx) }; val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf(runCatching { repo.db.SqlOutboxStore().all().filter { it.showInOutbox } }.getOrDefault(emptyList())) }
    fun refresh() { items = runCatching { repo.db.SqlOutboxStore().all().filter { it.showInOutbox } }.getOrDefault(emptyList()) }
    Page("Outbox", actions = { TextButton(onClick = onBack) { Text("Back", color = Cyan) } }) {
        LazyColumn(Modifier.fillMaxSize()) {
            if (items.isEmpty()) item { Text("Nothing waiting.", color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.padding(24.dp)) }
            items(items, key = { it.draft.id }) { it ->
                Column(Modifier.fillMaxWidth().padding(12.dp).background(CharcoalSurface, RoundedCornerShape(8.dp)).padding(10.dp)) {
                    Text("${it.draft.subject.ifBlank { "(no subject)" }} → ${it.draft.to.joinToString { a -> a.address }}", color = MaterialTheme.colorScheme.onBackground)
                    Text("${it.state.name}${it.detail?.let { d -> " — $d" } ?: ""}", color = if (it.state == OutState.UNCERTAIN || it.state == OutState.FAILED) Magenta else Cyan, fontSize = 12.sp)
                    Row {
                        if (it.state == OutState.UNCERTAIN) { TextButton(onClick = { scope.launch(Dispatchers.IO) { runCatching { repo.outbox.resendAnyway(it.draft.id) }; refresh() } }) { Text("Send again anyway", color = Magenta) }
                            TextButton(onClick = { repo.outbox.markSent(it.draft.id); refresh() }) { Text("It arrived", color = Cyan) } }
                        if (it.state == OutState.QUEUED) TextButton(onClick = { scope.launch(Dispatchers.IO) { runCatching { repo.flushOutbox() }; refresh() } }) { Text("Try now", color = Cyan) }
                        TextButton(onClick = { repo.outbox.discard(it.draft.id); refresh() }) { Text("Discard", color = Magenta) }
                    }
                }
            }
        }
    }
}
