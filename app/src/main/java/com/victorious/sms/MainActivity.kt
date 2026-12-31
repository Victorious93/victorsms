package com.victorious.sms

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.victorious.sms.archive.PendingShare
import com.victorious.sms.mail.AttachmentInput
import com.victorious.sms.bridge.PendingDraftsScreen
import com.victorious.sms.sms.IncomingSmsNotifications
import com.victorious.sms.ui.screens.AuditLogScreen
import com.victorious.sms.ui.screens.ConnectedAppsScreen
import com.victorious.sms.ui.screens.CarrierSmsActivityScreen
import com.victorious.sms.ui.screens.ImportWizardScreen
import com.victorious.sms.ui.screens.ArchiveSearchScreen
import com.victorious.sms.ui.screens.SavedConversationScreen
import com.victorious.sms.ui.screens.SavedConversationsScreen
import com.victorious.sms.ui.screens.ScheduledTextsScreen
import com.victorious.sms.ui.screens.HelpScreen
import com.victorious.sms.ui.screens.SettingsScreen
import com.victorious.sms.ui.screens.BlockingScreen
import com.victorious.sms.ui.screens.SpamFolderScreen
import com.victorious.sms.ui.screens.PairedPhonesScreen
import com.victorious.sms.ui.screens.SmsThreadScreen
import com.victorious.sms.ui.screens.LoginScreen
import com.victorious.sms.ui.screens.RoomListScreen
import com.victorious.sms.ui.screens.RoomScreen
import com.victorious.sms.ui.screens.SplashScreen
import com.victorious.sms.ui.theme.VictorSMSTheme

class MainActivity : ComponentActivity() {
    /** App lock (roadmap 9a): while true, [com.victorious.sms.lock.LockScreen] covers everything. */
    private val locked = androidx.compose.runtime.mutableStateOf(false)

    // Android 8 and 9 only: the phone's "confirm your screen lock" screen. The plain activity-result call is used here because
    // the Activity Result API trips lint's fragment-version check in this project.
    @Suppress("DEPRECATION")
    private fun promptUnlock() {
        com.victorious.sms.lock.AppLock.prompt(this, { startActivityForResult(it, REQUEST_UNLOCK) }) { ok -> if (ok) locked.value = false }
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_UNLOCK) return
        val ok = resultCode == RESULT_OK
        com.victorious.sms.lock.AppLock.onLegacyResult(ok)
        if (ok) locked.value = false
    }

    override fun onStart() {
        super.onStart()
        if (com.victorious.sms.lock.AppLock.prompting) return
        if (com.victorious.sms.lock.AppLock.needsUnlock(this)) {
            locked.value = true
            promptUnlock()
        } else {
            locked.value = false
            com.victorious.sms.lock.AppLock.onShown()
        }
    }

    override fun onStop() {
        com.victorious.sms.lock.AppLock.onHidden()
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A shared FILE (WhatsApp "Export chat", a CSV from a file manager) goes to the import wizard. Shared plain TEXT with
        // no file composes a new SMS, as in other messaging apps. Nothing is saved until the owner confirms the preview.
        val sharedMedia = AttachmentInput.isMediaShare(intent)
        val mediaUris = AttachmentInput.sharedUris(intent)
        val sharedFile = !sharedMedia && handleSharedFile(intent)
        setContent {
            VictorSMSTheme {
              androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
                val nav = rememberNavController()
                val composeTo = intent?.getStringExtra(EXTRA_COMPOSE_TO).orEmpty()
                val composeBody = (
                    intent?.getStringExtra(EXTRA_COMPOSE_BODY)
                        ?: if (intent?.action == Intent.ACTION_SEND && !sharedFile && !sharedMedia) intent?.getStringExtra(Intent.EXTRA_TEXT) else null
                    ).orEmpty()
                NavHost(nav, startDestination = "splash") {
                    composable("splash") {
                        SplashScreen { ok ->
                            // Matrix is optional: a phone without an account goes to the inbox once the welcome was finished.
                            val start = when {
                                ok || com.victorious.sms.ui.screens.Onboarding.done(this@MainActivity) -> "rooms"
                                else -> "welcome"
                            }
                            nav.navigate(start) { popUpTo("splash") { inclusive = true } }
                            if (intent?.action == "com.victorious.sms.action.TEACH_PROGRESS") {
                                if (start == "rooms") nav.navigate("teaching_progress")
                                return@SplashScreen
                            }
                            val alertAcc = intent?.getStringExtra(EXTRA_OPEN_ROOM_ACCOUNT)
                            val alertRoom = intent?.getStringExtra(EXTRA_OPEN_ROOM_ID)
                            if (ok && !alertAcc.isNullOrBlank() && !alertRoom.isNullOrBlank()) {
                                nav.navigate("room/" + Uri.encode(alertAcc) + "/" + Uri.encode(alertRoom))
                            }
                            val remConv = intent?.getLongExtra(EXTRA_OPEN_SAVED_CONVERSATION, -1L) ?: -1L
                            if (remConv > 0) {
                                val remMsg = intent?.getLongExtra(EXTRA_OPEN_SAVED_MESSAGE, -1L) ?: -1L
                                nav.navigate(if (remMsg > 0) "saved/" + remConv + "/at/" + remMsg else "saved/" + remConv)
                            }
                            reminderRoute(intent?.getStringExtra(EXTRA_OPEN_REMINDER_PLACE), matrixReady = ok)?.let { nav.navigate(it) }
                            if (!sharedMedia && (composeTo.isNotEmpty() || composeBody.isNotEmpty())) nav.navigate("sms_new")
                            if (sharedFile) nav.navigate("import/-1")
                            if (sharedMedia) nav.navigate("mail_shared")
                        }
                    }
                    composable("welcome") {
                        com.victorious.sms.ui.screens.WelcomeScreen(
                            onSpamBlocking = { nav.navigate("blocking") },
                            onSecondNumber = { nav.navigate("twilio") },
                            onEmail = { nav.navigate("mail_accounts") },
                            onMatrix = { nav.navigate("add_account") },
                            onHelp = { nav.navigate("help") },
                            onDone = { nav.navigate("rooms") { popUpTo(0) } },
                        )
                    }
                    composable("login") {
                        LoginScreen(
                            onLoggedIn = { nav.navigate("rooms") { popUpTo(0) } },
                            onHelp = { nav.navigate("help") },
                            onSkip = { nav.navigate("rooms") { popUpTo(0) } },
                        )
                    }
                    composable("add_account") {
                        LoginScreen(
                            onLoggedIn = { nav.popBackStack() },
                            onHelp = { nav.navigate("help") },
                            onCancel = { nav.popBackStack() },
                        )
                    }
                    composable("settings") {
                        SettingsScreen(
                            onConnectedApps = { nav.navigate("connected_apps") },
                            onPairedPhones = { nav.navigate("paired_phones") },
                            extra = listOf(
                                "SIP / VoIP (own server)" to { nav.navigate("sip") },
                                "Connect chat networks (bridges)" to { nav.navigate("bridge_setup") },
                                "Email accounts" to { nav.navigate("mail_accounts") },
                                "Email outbox" to { nav.navigate("mail_outbox") },
                                "Scheduled texts" to { nav.navigate("scheduled") },
                                "SMS activity" to { nav.navigate("sms_activity") },
                                "Remote action log" to { nav.navigate("audit_log") },
                                "Incoming SMS notifications" to { IncomingSmsNotifications.openSettings(this@MainActivity) },
                                "Drafts to review" to { nav.navigate("pending_drafts") },
                                "Saved conversations (import)" to { nav.navigate("saved") },
                                "Search saved messages" to { nav.navigate("search") },
                                "Blocking & spam" to { nav.navigate("blocking") },
                                "Spam folder" to { nav.navigate("spam") },
                                "Caller lookup" to { nav.navigate("lookup") },
                                "Twilio alias number" to { nav.navigate("twilio") },
                                "Teach Mode progress" to { nav.navigate("teaching_progress") },
                                "Assistant & persona" to { nav.navigate("assistant") },
                                "SMS remote-command trigger" to { nav.navigate("sms_trigger") },
                                "Phone (keypad + recents)" to {
                                    startActivity(android.content.Intent(this@MainActivity, com.victorious.sms.phone.DialerActivity::class.java))
                                },
                            ),
                        ) { nav.popBackStack() }
                    }
                    composable("pending_drafts") { PendingDraftsScreen { nav.popBackStack() } }
                    composable("sms_activity") { CarrierSmsActivityScreen { nav.popBackStack() } }
                    composable("audit_log") { AuditLogScreen { nav.popBackStack() } }
                    composable("saved") {
                        SavedConversationsScreen(
                            onOpen = { nav.navigate("saved/$it") },
                            onImport = { nav.navigate("import/-1") },
                            onBack = { nav.popBackStack() },
                            onSearch = { nav.navigate("search") },
                        )
                    }
                    composable("search") {
                        ArchiveSearchScreen(
                            onOpen = { conv, msg -> nav.navigate("saved/$conv/at/$msg") },
                            onBack = { nav.popBackStack() },
                        )
                    }
                    composable("saved/{id}/at/{msg}") { e ->
                        val cid = e.arguments?.getString("id")?.toLongOrNull() ?: -1L
                        SavedConversationScreen(
                            cid,
                            onUpdate = { nav.navigate("import/$cid") },
                            onBack = { nav.popBackStack() },
                            onSchedule = { nav.navigate("scheduled/$cid") },
                            focusMessage = e.arguments?.getString("msg")?.toLongOrNull(),
                        )
                    }
                    composable("saved/{id}") { e ->
                        val cid = e.arguments?.getString("id")?.toLongOrNull() ?: -1L
                        SavedConversationScreen(
                            cid,
                            onUpdate = { nav.navigate("import/$cid") },
                            onBack = { nav.popBackStack() },
                            onSchedule = { nav.navigate("scheduled/$cid") },
                        )
                    }
                    composable("scheduled") {
                        ScheduledTextsScreen(null, onSaved = { nav.navigate("saved") }, onBack = { nav.popBackStack() })
                    }
                    composable("scheduled/{id}") { e ->
                        val cid = e.arguments?.getString("id")?.toLongOrNull()
                        ScheduledTextsScreen(cid, onSaved = { nav.navigate("saved") }, onBack = { nav.popBackStack() })
                    }
                    composable("import/{target}") { e ->
                        val target = e.arguments?.getString("target")?.toLongOrNull()?.takeIf { it >= 0 }
                        ImportWizardScreen(
                            targetConversation = target,
                            onOpenConversation = { nav.navigate("saved/$it") { popUpTo("saved") } },
                            onBack = { nav.popBackStack() },
                        )
                    }
                    composable("blocking") { BlockingScreen { nav.popBackStack() } }
                    composable("bot/{kind}") { e ->
                        when (e.arguments?.getString("kind")) {
                            "fleet" -> com.victorious.sms.ui.screens.FleetBotScreen { nav.popBackStack() }
                            else -> com.victorious.sms.ui.screens.SummarizerBotScreen { nav.popBackStack() }
                        }
                    }
                    composable("sms_trigger") { com.victorious.sms.ui.screens.SmsTriggerScreen { nav.popBackStack() } }
                    composable("teaching_progress") {
                        if (!locked.value) com.victorious.sms.ui.screens.TeachingProgress { nav.popBackStack() }
                    }
                    composable("assistant") { com.victorious.sms.ui.screens.AssistantSettingsScreen { nav.popBackStack() } }
                    composable("twilio") { com.victorious.sms.ui.screens.TwilioScreen { nav.popBackStack() } }
                    composable("lookup") { com.victorious.sms.ui.screens.LookupSettingsScreen { nav.popBackStack() } }
                    composable("spam") { SpamFolderScreen { nav.popBackStack() } }
                    composable("paired_phones") { PairedPhonesScreen { nav.popBackStack() } }
                    composable("connected_apps") { ConnectedAppsScreen { nav.popBackStack() } }
                    composable("rooms") {
                        RoomListScreen(
                            onOpen = { acc, id -> nav.navigate("room/" + Uri.encode(acc) + "/" + Uri.encode(id)) },
                            onOpenSms = { tid, addr -> nav.navigate("sms/$tid/" + Uri.encode(addr)) },
                            onNewSms = { nav.navigate("sms_compose") },
                            onOpenBot = { kind -> nav.navigate("bot/$kind") },
                            onOpenMail = { acc, key -> nav.navigate("mail_thread/" + Uri.encode(acc) + "/" + Uri.encode(key)) },
                            onCompose = { nav.navigate("mail_compose/-/new/-") },
                            onHelp = { nav.navigate("help") },
                            onSettings = { nav.navigate("settings") },
                            onReminders = { nav.navigate("reminders") },
                            onUnreadThreads = { nav.navigate("unread_threads") },
                            onAddAccount = { nav.navigate("add_account") },
                            onNoAccounts = { nav.navigate("login") { popUpTo(0) } },
                        )
                    }
                    composable("room/{acc}/{id}") { entry ->
                        val acc = Uri.decode(entry.arguments?.getString("acc").orEmpty())
                        val id = Uri.decode(entry.arguments?.getString("id").orEmpty())
                        RoomScreen(
                            acc,
                            id,
                            onOpenThread = { root -> nav.navigate("room/" + Uri.encode(acc) + "/" + Uri.encode(id) + "/thread/" + Uri.encode(root)) },
                        ) { nav.popBackStack() }
                    }
                    composable("room/{acc}/{id}/thread/{root}") { entry ->
                        RoomScreen(
                            Uri.decode(entry.arguments?.getString("acc").orEmpty()),
                            Uri.decode(entry.arguments?.getString("id").orEmpty()),
                            threadRoot = Uri.decode(entry.arguments?.getString("root").orEmpty()),
                        ) { nav.popBackStack() }
                    }
                    composable("unread_threads") {
                        com.victorious.sms.ui.screens.UnreadThreadsScreen(
                            onOpen = { acc, id, root -> nav.navigate("room/" + Uri.encode(acc) + "/" + Uri.encode(id) + "/thread/" + Uri.encode(root)) },
                        ) { nav.popBackStack() }
                    }
                    composable("sms/{tid}/{addr}") { e ->
                        SmsThreadScreen(
                            e.arguments?.getString("tid")?.toLongOrNull() ?: -1L,
                            Uri.decode(e.arguments?.getString("addr").orEmpty()),
                        ) { nav.popBackStack() }
                    }
                    composable("sms_new") {
                        SmsThreadScreen(-1L, composeTo, composeBody) { nav.popBackStack() }
                    }
                    composable("sms_compose") {
                        SmsThreadScreen(-1L, "") { nav.popBackStack() }
                    }
                    composable("sip") { com.victorious.sms.ui.screens.SipSettingsScreen { nav.popBackStack() } }
                    composable("mail_accounts") { com.victorious.sms.ui.screens.MailAccountsScreen(onDrafts = { nav.navigate("mail_drafts") }) { nav.popBackStack() } }
                    composable("mail_drafts") {
                        com.victorious.sms.ui.screens.MailDraftsScreen(
                            onOpen = { id -> nav.navigate("mail_compose/-/draft/" + Uri.encode(id)) },
                        ) { nav.popBackStack() }
                    }
                    composable("mail_outbox") { com.victorious.sms.ui.screens.MailOutboxScreen { nav.popBackStack() } }
                    composable("mail_thread/{acc}/{key}") { e ->
                        val acc = Uri.decode(e.arguments?.getString("acc").orEmpty()); val key = Uri.decode(e.arguments?.getString("key").orEmpty())
                        com.victorious.sms.ui.screens.MailThreadScreen(acc, key, onReply = { mode, ref -> nav.navigate("mail_compose/" + Uri.encode(acc) + "/$mode/" + Uri.encode(ref)) }) { nav.popBackStack() }
                    }
                    composable("mail_shared") {
                        com.victorious.sms.ui.screens.MailComposeScreen("", "new", "", sharedUris = mediaUris) { nav.popBackStack() }
                    }
                    composable("mail_compose/{acc}/{mode}/{ref}") { e ->
                        val acc = Uri.decode(e.arguments?.getString("acc").orEmpty()).takeIf { it != "-" }.orEmpty()
                        com.victorious.sms.ui.screens.MailComposeScreen(acc, e.arguments?.getString("mode").orEmpty(), Uri.decode(e.arguments?.getString("ref").orEmpty()).takeIf { it != "-" }.orEmpty()) { nav.popBackStack() }
                    }
                    composable("reminders") {
                        com.victorious.sms.ui.screens.RemindersScreen(
                            onOpen = { conv, msg -> nav.navigate(if (msg != null) "saved/" + conv + "/at/" + msg else "saved/" + conv) },
                            onOpenPlace = { place -> reminderRoute(place, matrixReady = true)?.let { nav.navigate(it) } },
                            onBack = { nav.popBackStack() },
                        )
                    }
                    composable("help") { HelpScreen { nav.popBackStack() } }
                    composable("bridge_setup") {
                        com.victorious.sms.ui.screens.BridgeSetupScreen(
                            onOpenRoom = { acc, id -> nav.navigate("room/" + Uri.encode(acc) + "/" + Uri.encode(id)) },
                            onHelp = { nav.navigate("help") },
                        ) { nav.popBackStack() }
                    }
                }
                if (locked.value) com.victorious.sms.lock.LockScreen { promptUnlock() }
              }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun handleSharedFile(i: Intent?): Boolean {
        if (i?.action != Intent.ACTION_SEND) return false
        val uri = if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        if (uri == null) return false
        PendingShare.uri = uri
        return true
    }

    companion object {
        const val EXTRA_COMPOSE_TO = "compose_to"
        /** Set only by VictorSMS's own Matrix chat alerts: open that chat after start. */
        const val EXTRA_OPEN_ROOM_ACCOUNT = "open_room_account"
        const val EXTRA_OPEN_ROOM_ID = "open_room_id"
        const val EXTRA_OPEN_SAVED_CONVERSATION = "open_saved_conversation"
        const val EXTRA_OPEN_SAVED_MESSAGE = "open_saved_message"
        /** Set only by VictorSMS's own message reminders from the SMS thread or a Matrix room: a [com.victorious.comms.ReminderPlace]. */
        const val EXTRA_OPEN_REMINDER_PLACE = "open_reminder_place"

        /**
         * The screen for a reminder's chat, or null when the stored text is not a valid place (it is parsed strictly) or a Matrix
         * room is asked for before Matrix is ready.
         */
        internal fun reminderRoute(place: String?, matrixReady: Boolean): String? = when (val p = com.victorious.comms.ReminderPlace.parse(place)) {
            is com.victorious.comms.ReminderPlace.SmsThread -> "sms/" + p.threadId + "/" + Uri.encode(p.address)
            is com.victorious.comms.ReminderPlace.MatrixRoom -> if (matrixReady) "room/" + Uri.encode(p.accountId) + "/" + Uri.encode(p.roomId) else null
            null -> null
        }
        const val EXTRA_COMPOSE_BODY = "compose_body"
        private const val REQUEST_UNLOCK = 9001
    }
}
