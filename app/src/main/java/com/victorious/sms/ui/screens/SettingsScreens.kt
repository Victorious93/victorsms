package com.victorious.sms.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.Button
import androidx.compose.runtime.collectAsState
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.LaunchedEffect
import com.victorious.sms.archive.ArchiveRuntime
import com.victorious.sms.atrest.AtRest
import com.victorious.sms.bridge.BridgeSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.victorious.sms.bridge.OpGroup
import com.victorious.sms.bridge.PairedApp
import com.victorious.sms.bridge.PairingRegistry
import com.victorious.sms.ui.theme.Charcoal
import com.victorious.sms.ui.theme.Cyan
import com.victorious.sms.ui.theme.Magenta

/** The Settings line about how saved messages are stored. First line is the headline; the others explain a problem. */
internal fun storageProtectionLines(status: ArchiveRuntime.Status?, filesKeyReplaced: Boolean): List<String> {
    val out = ArrayList<String>()
    when (status?.protection) {
        null -> out.add("Stored messages: checking…")
        ArchiveRuntime.Protection.ENCRYPTED -> out.add("Stored messages: encrypted on this phone")
        ArchiveRuntime.Protection.NOT_YET_ENCRYPTED -> {
            out.add("Stored messages: not encrypted yet")
            out.add("Encrypting did not finish (" + (status.reason ?: "unknown reason") + "). Nothing was lost; VictorSMS tries again the next time it starts.")
        }
        ArchiveRuntime.Protection.LOCKED -> {
            out.add("Stored messages: locked right now")
            out.add("The phone's key store did not answer, so saved conversations cannot be opened until VictorSMS restarts. Nothing was deleted. Texts that arrive meanwhile are not copied into saved conversations.")
        }
        ArchiveRuntime.Protection.TEST_PLAINTEXT -> out.add("Stored messages: not encrypted (test build)")
    }
    if (status?.keptUnreadable == true) out.add("An earlier copy of your saved messages could not be unlocked (the phone's key store was reset). It is kept on this phone, unread; new messages are saved normally.")
    if (filesKeyReplaced) out.add("Persona files and import originals saved before the key store was reset can no longer be read; new ones are protected again.")
    return out
}

/** The Settings lines about the SMS and MMS send journals (sent-text status, recipients and text). */
internal fun sendHistoryProtectionLines(sms: ArchiveRuntime.Status?, mms: ArchiveRuntime.Status?): List<String> {
    if (sms == null || mms == null) return listOf("Send history: checking…")
    val all = listOf(sms, mms)
    val out = ArrayList<String>()
    when {
        all.all { it.protection == ArchiveRuntime.Protection.ENCRYPTED } -> out.add("Send history (texts and picture messages): encrypted on this phone")
        all.any { it.protection == ArchiveRuntime.Protection.LOCKED } -> {
            out.add("Send history: locked right now")
            out.add("The phone's key store did not answer, so the status of texts you send is only kept in memory until VictorSMS restarts. Nothing was deleted.")
        }
        all.any { it.protection == ArchiveRuntime.Protection.NOT_YET_ENCRYPTED } -> {
            out.add("Send history: not encrypted yet")
            out.add("Encrypting did not finish (" + (all.firstOrNull { it.protection == ArchiveRuntime.Protection.NOT_YET_ENCRYPTED }?.reason ?: "unknown reason") + "). Nothing was lost; VictorSMS tries again the next time it starts.")
        }
        else -> out.add("Send history: not encrypted (test build)")
    }
    if (all.any { it.keptUnreadable }) out.add("An earlier copy of your send history could not be unlocked (the phone's key store was reset). It is kept on this phone, unread; new sends are recorded afresh.")
    return out
}

/** The Settings lines about the mail cache (accounts, cached mail, drafts, outbox). */
internal fun mailCacheProtectionLines(mail: ArchiveRuntime.Status?): List<String> {
    if (mail == null) return listOf("Mail cache: checking…")
    val out = ArrayList<String>()
    when (mail.protection) {
        ArchiveRuntime.Protection.ENCRYPTED -> out.add("Mail cache (accounts, cached mail, drafts, outbox): encrypted on this phone")
        ArchiveRuntime.Protection.LOCKED -> {
            out.add("Mail cache: locked right now")
            out.add("The phone's key store did not answer, so mail is only kept in memory until VictorSMS restarts. Nothing was deleted.")
        }
        ArchiveRuntime.Protection.NOT_YET_ENCRYPTED -> {
            out.add("Mail cache: not encrypted yet")
            out.add("Encrypting did not finish (" + (mail.reason ?: "unknown reason") + "). Nothing was lost; VictorSMS tries again the next time it starts.")
        }
        ArchiveRuntime.Protection.TEST_PLAINTEXT -> out.add("Mail cache: not encrypted (test build)")
    }
    if (mail.keptUnreadable) out.add("An earlier copy of your mail cache could not be unlocked (the phone's key store was reset). It is kept on this phone, unread; mail is saved afresh.")
    return out
}

@Composable
fun SettingsScreen(onConnectedApps: () -> Unit, onPairedPhones: () -> Unit = {}, extra: List<Pair<String, () -> Unit>> = emptyList(), onBack: () -> Unit) {
    val ctx = LocalContext.current
    val settings = remember { BridgeSettings(ctx) }
    var ext by remember { mutableStateOf(settings.externalControlEnabled) }
    Column(Modifier.fillMaxSize().background(Charcoal).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Settings", color = Cyan, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = onBack) { Text("Back", color = Cyan) }
        }
        var storage by remember { mutableStateOf<ArchiveRuntime.Status?>(null) }
        var filesKeyReplaced by remember { mutableStateOf(false) }
        var smsJournal by remember { mutableStateOf<ArchiveRuntime.Status?>(null) }
        var mailCache by remember { mutableStateOf<ArchiveRuntime.Status?>(null) }
        var mmsJournal by remember { mutableStateOf<ArchiveRuntime.Status?>(null) }
        var matrixStores by remember { mutableStateOf<Map<String, com.victorious.sms.matrix.MatrixStoreMode>?>(null) }
        LaunchedEffect(Unit) {
            withContext(Dispatchers.IO) {
                smsJournal = runCatching { com.victorious.sms.atrest.ProtectedJournals.open(ctx, com.victorious.sms.atrest.ProtectedJournals.Kind.SMS).status }.getOrNull()
                mmsJournal = runCatching { com.victorious.sms.atrest.ProtectedJournals.open(ctx, com.victorious.sms.atrest.ProtectedJournals.Kind.MMS).status }.getOrNull()
                storage = runCatching { ArchiveRuntime.protection(ctx) }.getOrNull()
                filesKeyReplaced = AtRest.filesKeyWasReplaced(ctx)
                mailCache = runCatching { com.victorious.sms.mail.MailStore.protection(ctx) }.getOrNull()
                matrixStores = runCatching { com.victorious.sms.matrix.MatrixManager.get(ctx).storeModes() }.getOrNull()
            }
        }
        storageProtectionLines(storage, filesKeyReplaced).forEachIndexed { i, line ->
            Text(
                line, color = if (i == 0) MaterialTheme.colorScheme.onBackground else Magenta, fontSize = if (i == 0) 14.sp else 12.sp,
                modifier = Modifier.padding(top = if (i == 0) 4.dp else 2.dp),
            )
        }
        sendHistoryProtectionLines(smsJournal, mmsJournal).forEachIndexed { i, line ->
            Text(
                line, color = if (i == 0) MaterialTheme.colorScheme.onBackground else Magenta, fontSize = if (i == 0) 14.sp else 12.sp,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        mailCacheProtectionLines(mailCache).forEachIndexed { i, line ->
            Text(
                line, color = if (i == 0) MaterialTheme.colorScheme.onBackground else Magenta, fontSize = if (i == 0) 14.sp else 12.sp,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        com.victorious.sms.matrix.matrixStoreProtectionLines(matrixStores).forEachIndexed { i, line ->
            Text(
                line, color = if (i == 0) MaterialTheme.colorScheme.onBackground else Magenta, fontSize = if (i == 0) 14.sp else 12.sp,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("External control", color = MaterialTheme.colorScheme.onBackground)
                Text("Lets approved fleet apps use VictorSMS. Off by default.", color = Cyan.copy(alpha = 0.6f), fontSize = 12.sp)
            }
            Switch(checked = ext, onCheckedChange = { ext = it; settings.externalControlEnabled = it })
        }
        var keepConnected by remember { mutableStateOf(com.victorious.sms.matrix.MatrixBackground.enabled(ctx)) }
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Keep chats connected in the background (Matrix)", color = MaterialTheme.colorScheme.onBackground)
                Text("Off by default. On: new chat messages alert you even when VictorSMS is closed. Uses some battery and data, and shows a quiet permanent notification.",
                    color = Cyan.copy(alpha = 0.6f), fontSize = 12.sp)
            }
            Switch(checked = keepConnected, onCheckedChange = { keepConnected = it; com.victorious.sms.matrix.MatrixBackground.setEnabled(ctx, it) })
        }
        var smsDetails by remember { mutableStateOf(com.victorious.sms.sms.SmsAlertDetails.enabled(ctx)) }
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Show sender and text in SMS alerts", color = MaterialTheme.colorScheme.onBackground)
                Text("Off by default: alerts say only \"New SMS\". On: they name the sender, show the text and let you reply from the notification once the phone is unlocked. The lock screen still says only \"New SMS\".",
                    color = Cyan.copy(alpha = 0.6f), fontSize = 12.sp)
            }
            Switch(checked = smsDetails, onCheckedChange = { smsDetails = it; com.victorious.sms.sms.SmsAlertDetails.setEnabled(ctx, it) })
        }
        var iphoneReactions by remember { mutableStateOf(com.victorious.sms.sms.IphoneReactions.enabled(ctx)) }
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Show iPhone reactions as reactions", color = MaterialTheme.colorScheme.onBackground)
                Text("Off by default. On: a text like \"Liked “see you at 3”\" from an iPhone shows as 👍 under the text it quotes instead of its own bubble. Texts that match nothing stay as they are. Your stored texts are not changed.",
                    color = Cyan.copy(alpha = 0.6f), fontSize = 12.sp)
            }
            Switch(checked = iphoneReactions, onCheckedChange = { iphoneReactions = it; com.victorious.sms.sms.IphoneReactions.setEnabled(ctx, it) })
        }
        var sharesRead by remember { mutableStateOf(com.victorious.sms.matrix.ReadPrivacy.shares(ctx)) }
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Show when I read and type (Matrix)", color = MaterialTheme.colorScheme.onBackground)
                Text("Off by default: chats are still marked read on your own devices, but nobody sees it or sees you typing.",
                    color = Cyan.copy(alpha = 0.6f), fontSize = 12.sp)
            }
            Switch(checked = sharesRead, onCheckedChange = { sharesRead = it; com.victorious.sms.matrix.ReadPrivacy.setShares(ctx, it) })
        }
        // Incognito keyboard (roadmap 9c). Off by default.
        var incognito by remember { mutableStateOf(com.victorious.sms.lock.IncognitoKeyboard.enabled(ctx)) }
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Incognito keyboard", color = MaterialTheme.colorScheme.onBackground)
                Text("Off by default. On: VictorSMS asks your keyboard not to learn from or remember what you type here. Most keyboards honour this; VictorSMS cannot check. Replies typed inside a notification are not covered.",
                    color = Cyan.copy(alpha = 0.6f), fontSize = 12.sp)
            }
            Switch(checked = incognito, onCheckedChange = { incognito = it; com.victorious.sms.lock.IncognitoKeyboard.setEnabled(ctx, it) })
        }
        // App lock (roadmap 9a): the phone's own screen lock, checked by the system. Off by default.
        val lockAvailable = remember { com.victorious.sms.lock.AppLock.available(ctx) }
        var appLock by remember { mutableStateOf(com.victorious.sms.lock.AppLock.enabled(ctx)) }
        var lockMinutes by remember { mutableStateOf(com.victorious.sms.lock.AppLock.timeoutMinutes(ctx)) }
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Lock VictorSMS", color = MaterialTheme.colorScheme.onBackground)
                Text(
                    if (lockAvailable) "Off by default. On: VictorSMS asks for your fingerprint, face or phone PIN when it opens and after it has been out of sight for the time below. VictorSMS never sees them; the phone checks."
                    else "Set a screen lock on your phone first (Android Settings, Security), then come back to turn this on.",
                    color = Cyan.copy(alpha = 0.6f), fontSize = 12.sp,
                )
            }
            Switch(checked = appLock && lockAvailable, enabled = lockAvailable, onCheckedChange = {
                appLock = it; com.victorious.sms.lock.AppLock.setEnabled(ctx, it)
            })
        }
        if (appLock && lockAvailable) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            Text("Lock after", color = Cyan.copy(alpha = 0.6f), fontSize = 12.sp, modifier = Modifier.padding(end = 4.dp))
            com.victorious.sms.lock.AppLockRules.TIMEOUT_MINUTES.forEach { m ->
                TextButton(onClick = { lockMinutes = m; com.victorious.sms.lock.AppLock.setTimeoutMinutes(ctx, m) }) {
                    Text(com.victorious.sms.lock.AppLockRules.label(m), fontSize = 12.sp, color = if (m == lockMinutes) Cyan else MaterialTheme.colorScheme.onBackground)
                }
            }
        }
        // Screen security (roadmap 9b). Off by default.
        var screenSecure by remember { mutableStateOf(com.victorious.sms.lock.ScreenSecurity.enabled(ctx)) }
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Screen security", color = MaterialTheme.colorScheme.onBackground)
                Text("Off by default. On: screenshots and screen recordings of VictorSMS come out black, and the Recent apps view shows a blank card instead of your chats.",
                    color = Cyan.copy(alpha = 0.6f), fontSize = 12.sp)
            }
            Switch(checked = screenSecure, onCheckedChange = { screenSecure = it; com.victorious.sms.lock.ScreenSecurity.setEnabled(ctx, it) })
        }
        // Local-only mode (Private AI drafts P1). Off by default. Kept in its own preferences, not in config export or import.
        var localOnly by remember { mutableStateOf(com.victorious.sms.assist.LocalOnlyMode.enabled(ctx)) }
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Local-only mode", color = MaterialTheme.colorScheme.onBackground)
                Text("Off by default. On: VictorSMS does not contact your PC for Draft reply, Shadow Mode, the summarizer, translation, search by meaning, voice notes, the PC check or caller lookup on your PC. You can still write replies yourself, and search on this phone keeps working.",
                    color = Cyan.copy(alpha = 0.6f), fontSize = 12.sp)
            }
            Switch(checked = localOnly, onCheckedChange = { localOnly = it; com.victorious.sms.assist.LocalOnlyMode.setEnabled(ctx, it) })
        }
        Text("Connected apps", color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.fillMaxWidth().clickable(onClick = onConnectedApps).padding(vertical = 12.dp))
        Text("Paired phones", color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.fillMaxWidth().clickable(onClick = onPairedPhones).padding(vertical = 12.dp))
        extra.forEach { (label, go) ->
            Text(label, color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.fillMaxWidth().clickable(onClick = go).padding(vertical = 12.dp))
        }
    }
}

@Composable
fun ConnectedAppsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val registry = remember { PairingRegistry(ctx) }
    var apps by remember { mutableStateOf(registry.all()) }
    fun save(a: PairedApp) { registry.set(a); apps = registry.all() }
    Column(Modifier.fillMaxSize().background(Charcoal).safeDrawingPadding().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Connected apps", color = Cyan, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = onBack) { Text("Back", color = Cyan) }
        }
        if (apps.isEmpty()) {
            Text("No app has asked to connect yet. Apps appear here after their first request.",
                color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.padding(vertical = 12.dp))
        }
        LazyColumn {
            items(apps, key = { it.packageName + it.certSha256 }) { a ->
                Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                    Text(a.packageName, color = MaterialTheme.colorScheme.onBackground, fontWeight = FontWeight.SemiBold)
                    Text("Cert SHA-256 " + a.certSha256, color = Cyan.copy(alpha = 0.6f), fontSize = 10.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (a.approved) "Approved" else "Not approved", color = if (a.approved) Cyan else Magenta,
                            modifier = Modifier.weight(1f))
                        Switch(checked = a.approved, onCheckedChange = {
                            save(if (it) a.copy(approved = true) else a.copy(approved = false, groups = emptySet()))
                        })
                    }
                    OpGroup.entries.forEach { g ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = g in a.groups, enabled = a.approved, onCheckedChange = { on ->
                                save(a.copy(groups = if (on) a.groups + g else a.groups - g))
                            })
                            Text(
                                when (g) {
                                    OpGroup.READ -> "Read-only: status, capabilities, live SMS threads (message text leaves VictorSMS), persona/voice status (booleans only), and saved persona names (list only)"
                                    OpGroup.SEND -> "Send (each send still needs your confirmation)"
                                    OpGroup.DRAFT -> "Drafts for review in VictorSMS"
                                    OpGroup.ARCHIVE_READ -> "Archive read: message text from saved conversations you switch on for the assistant (read-only)"
                                    OpGroup.PERSONA -> "Switch persona: change the active persona to one of your saved personas"
                                },
                                color = MaterialTheme.colorScheme.onBackground, fontSize = 13.sp,
                            )
                        }
                    }
                    TextButton(onClick = { registry.forget(a); apps = registry.all() }) { Text("Forget", color = Magenta) }
                }
            }
        }
    }
}

/** Own SIP server: paste the provisioning JSON printed by `victor-voip add-device`. Strictly TLS + SRTP + pinned certificate. */
@androidx.compose.runtime.Composable
fun SipSettingsScreen(onBack: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val store = androidx.compose.runtime.remember { com.victorious.sms.voip.SipStore(ctx) }
    var text by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
    var msg by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var cfg by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(store.load()) }
    val status by com.victorious.sms.voip.SipCalls.status.collectAsState()
    Page("SIP / VoIP", actions = { TextButton(onClick = onBack) { Text("Back", color = Cyan) } }) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Calls over your own server (victor-voip). Only TLS with required SRTP and a pinned server certificate is accepted.", color = MaterialTheme.colorScheme.onBackground)
            cfg?.let { Text("Account ${it.username} @ ${it.domain}:${it.port}\nStatus: $status", color = Cyan) }
            if (!com.victorious.sms.voip.SipCalls.engineAvailable) Text("This build has no VoIP engine (Linphone build required), so calls cannot be placed yet.", color = Magenta)
            // voip edition: guided setup (scan QR or paste, review server + pin, test connection, confirm). Not present in the standard edition.
            val provisioning = androidx.compose.runtime.remember { runCatching { Class.forName("com.victorious.sms.voip.SipProvisioningActivity") }.isSuccess }
            if (provisioning) Button(onClick = {
                ctx.startActivity(android.content.Intent().setClassName(ctx, "com.victorious.sms.voip.SipProvisioningActivity"))
            }) { Text(if (cfg == null) "Set up (scan QR or paste)" else "Replace account (scan QR or paste)") }
            androidx.compose.runtime.LaunchedEffect(status) { cfg = store.load() }
            if (!provisioning) OutlinedTextField(text, { text = it }, label = { Text("Provisioning JSON") }, minLines = 5, modifier = Modifier.fillMaxWidth())
            msg?.let { Text(it, color = Magenta) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!provisioning) Button(enabled = text.isNotBlank(), onClick = {
                    store.save(text).onSuccess { cfg = it; text = ""; msg = null; com.victorious.sms.phone.SipConnectionService.register(ctx); com.victorious.sms.voip.SipCalls.start(ctx) }.onFailure { msg = "Refused: ${it.message}" }
                }) { Text("Save and register") }
                if (cfg != null) OutlinedButton(onClick = { com.victorious.sms.voip.SipCalls.stop(); store.clear(); cfg = null }) { Text("Remove", color = Magenta) }
            }
        }
    }
}
