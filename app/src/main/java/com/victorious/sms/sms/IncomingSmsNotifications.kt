package com.victorious.sms.sms

import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import com.victorious.sms.R
import com.victorious.sms.ui.screens.Page
import com.victorious.sms.ui.screens.SmsThreadScreen
import com.victorious.sms.ui.theme.VictorSMSTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal object IncomingSmsNotifications {
    private const val CHANNEL = "incoming_sms"
    private const val NOTIFICATION_ID = 1
    internal const val MARK_READ = "com.victorious.sms.action.MARK_INCOMING_SMS_READ"
    internal const val REPLY = "com.victorious.sms.action.REPLY_INCOMING_SMS"
    internal const val REPLY_KEY = "reply_text"
    internal const val COPY_CODE = "com.victorious.sms.action.COPY_INCOMING_SMS_CODE"

    private fun manager(context: Context): NotificationManager = context.getSystemService(NotificationManager::class.java)

    private fun createChannel(context: Context) {
        manager(context).createNotificationChannel(NotificationChannel(
            CHANNEL, context.getString(R.string.incoming_sms_channel), NotificationManager.IMPORTANCE_DEFAULT,
        ))
    }

    internal fun openSettings(context: Context) {
        createChannel(context)
        val settings = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL)
        try {
            context.startActivity(settings)
        } catch (_: android.content.ActivityNotFoundException) {
            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
        }
    }

    @Synchronized
    fun postForStoredMessage(context: Context, stored: Uri) {
        if (!manager(context).areNotificationsEnabled()) return
        val entry = SmsRepository(context).inboxEntry(ContentUris.parseId(stored)) ?: return
        post(context, entry)
    }

    /**
     * Same alert for a received MMS that the block list allowed (silenced and blocked MMS never get here). One alert per
     * conversation is shared with SMS, so a picture and a text from the same thread replace each other instead of stacking.
     */
    @Synchronized
    fun postForStoredMms(context: Context, mmsId: Long) {
        if (!manager(context).areNotificationsEnabled()) return
        val entry = SmsRepository(context).mmsInboxEntry(mmsId) ?: return
        post(context, entry)
    }

    /**
     * One generic notice when a picture message could not be downloaded. It names no sender, number, carrier link or content,
     * and a newer failure replaces the older notice instead of stacking. Nothing is retried automatically: the owner can tap
     * "Try again" in SMS activity, where the failed download is listed (see [MmsPendingDownloads]).
     */
    @Synchronized
    fun postMmsDownloadFailed(context: Context, failure: MmsDownloadFailure) {
        val notifications = manager(context)
        if (!notifications.areNotificationsEnabled()) return
        createChannel(context)
        if (notifications.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return
        val reason = context.getString(when (failure) {
            MmsDownloadFailure.CARRIER_ERROR -> R.string.mms_download_failed_carrier
            MmsDownloadFailure.NOTHING_RECEIVED -> R.string.mms_download_failed_empty
            MmsDownloadFailure.TOO_LARGE -> R.string.mms_download_failed_too_large
            MmsDownloadFailure.NOT_SAVED -> R.string.mms_download_failed_not_saved
        })
        val title = context.getString(R.string.mms_download_failed_title)
        val publicVersion = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_sms_alert)
            .setContentTitle(title)
            .build()
        val alert = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_sms_alert)
            .setContentTitle(title)
            .setContentText(reason)
            .setStyle(NotificationCompat.BigTextStyle().bigText(reason))
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setAutoCancel(true)
            .build()
        notifications.notify(MMS_FAILED_TAG, NOTIFICATION_ID, alert)
    }

    private const val MMS_FAILED_TAG = "mms_download_failed"

    /** A generic notice for a quick reply that did not go out. It names no number and does not repeat the text. */
    @Synchronized
    fun postQuickReplyProblem(context: Context, problem: QuickReplyProblem) {
        val notifications = manager(context)
        if (!notifications.areNotificationsEnabled()) return
        createChannel(context)
        if (notifications.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return
        val title = context.getString(when (problem) {
            is QuickReplyProblem.NotSent -> R.string.quick_reply_not_sent_title
            QuickReplyProblem.Unknown -> R.string.quick_reply_unknown_title
        })
        val text = when (problem) {
            is QuickReplyProblem.NotSent -> problem.reason
            QuickReplyProblem.Unknown -> context.getString(R.string.quick_reply_unknown)
        }
        val open = PendingIntent.getActivity(context, 0,
            Intent(context, com.victorious.sms.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE)
        val publicVersion = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_sms_alert)
            .setContentTitle(title)
            .build()
        val alert = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_sms_alert)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        notifications.notify(QUICK_REPLY_TAG, NOTIFICATION_ID, alert)
    }

    private const val QUICK_REPLY_TAG = "quick_reply_problem"

    /** Puts the alert back (without its typing spinner) after a notification reply that did not go out. */
    @Synchronized
    fun repost(context: Context, entry: SmsInboxEntry) {
        if (manager(context).areNotificationsEnabled()) post(context, entry)
    }

    private fun post(context: Context, entry: SmsInboxEntry) {
        val notifications = manager(context)
        // A snoozed chat stays quiet; the message is still stored and counted as unread.
        if (entry.threadId > 0 && SnoozeAlarms.isSnoozed(context, "sms:" + entry.threadId)) return
        // A muted chat (roadmap 10a) stays in the Inbox but posts no alert either.
        if (entry.threadId > 0 && MutedChats.isMuted(context, "sms:" + entry.threadId)) return
        if (!entry.unread || entry.threadId <= 0 || entry.address.isBlank()) return
        createChannel(context)
        if (notifications.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return

        val target = targetUri(entry)
        val open = PendingIntent.getActivity(context, 0,
            Intent(context, IncomingSmsConversationActivity::class.java).setData(target)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        val markRead = PendingIntent.getBroadcast(context, 0,
            Intent(context, IncomingSmsReadReceiver::class.java).setAction(MARK_READ).setData(target),
            PendingIntent.FLAG_IMMUTABLE)
        // The same generic words for SMS and MMS: neither the kind of message, the sender nor any content is shown.
        val label = context.getString(R.string.incoming_sms_title)
        val publicVersion = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_sms_alert)
            .setContentTitle(label)
            .build()
        val action = NotificationCompat.Action.Builder(0, context.getString(R.string.incoming_sms_mark_read), markRead)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
            .setAuthenticationRequired(true)
            .build()
        val builder = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_sms_alert)
            .setContentTitle(label)
            .setContentText(context.getString(R.string.incoming_sms_open))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setWhen(entry.dateMs)
            .setContentIntent(open)
            .addAction(action)
        // Opt-in (Settings, off by default): sender, text and a Reply box. The lock screen still shows only "New SMS",
        // and Reply needs the phone unlocked. Android's suggested replies stay off: only the owner's own words go out.
        if (SmsAlertDetails.enabled(context)) {
            val preview = SmsAlertDetails.preview(entry.body, entry.mms)
            val reply = PendingIntent.getBroadcast(context, entry.threadId.toInt(),
                Intent(context, IncomingSmsReplyReceiver::class.java).setAction(REPLY).setData(target),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val input = androidx.core.app.RemoteInput.Builder(REPLY_KEY)
                .setLabel(context.getString(R.string.incoming_sms_reply_hint))
                .build()
            val replyAction = NotificationCompat.Action.Builder(0, context.getString(R.string.incoming_sms_reply), reply)
                .addRemoteInput(input)
                .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
                .setAllowGeneratedReplies(false)
                .setAuthenticationRequired(true)
                .build()
            builder.setContentTitle(entry.address)
                .setContentText(preview)
                .setStyle(NotificationCompat.BigTextStyle().bigText(preview))
                .addAction(replyAction)
            // A verification code gets Copy code (roadmap 9d). The code is not put in the intent: the receiver reads the
            // stored text again, so the action can only ever copy what this text holds.
            if (!entry.mms && OneTimeCodes.find(entry.body) != null) {
                val copy = PendingIntent.getBroadcast(context, entry.threadId.toInt(),
                    Intent(context, OneTimeCodeCopyReceiver::class.java).setAction(COPY_CODE).setData(target),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                builder.addAction(
                    NotificationCompat.Action.Builder(0, context.getString(R.string.incoming_sms_copy_code), copy)
                        .setAuthenticationRequired(true)
                        .build(),
                )
            }
        }
        notifications.notify(tag(entry.threadId), NOTIFICATION_ID, builder.build())
    }

    // Serialize posting and clearing so a newly delivered text cannot lose its alert to an older read action.
    @Synchronized
    fun markRead(context: Context, threadId: Long, throughId: Long) {
        val repo = SmsRepository(context)
        if (repo.markReadThrough(threadId, throughId) && !repo.hasUnreadMms(threadId)) {
            manager(context).cancel(tag(threadId), NOTIFICATION_ID)
        }
    }

    /** The alert's own Mark read: marks the SMS or MMS it points at (and older ones in the thread), never newer ones. */
    @Synchronized
    fun markRead(context: Context, entry: SmsInboxEntry) {
        if (!entry.mms) return markRead(context, entry.threadId, entry.id)
        val repo = SmsRepository(context)
        repo.markMmsReadThrough(entry.threadId, entry.id)
        if (!repo.hasUnreadMms(entry.threadId) && !repo.hasUnreadSms(entry.threadId)) {
            manager(context).cancel(tag(entry.threadId), NOTIFICATION_ID)
        }
    }

    fun resolveTarget(context: Context, target: Uri?): SmsInboxEntry? {
        if (target?.scheme != "victorsms" || target.authority !in setOf(SMS_TARGET, MMS_TARGET)) return null
        val id = target.pathSegments.firstOrNull()?.toLongOrNull() ?: return null
        val repo = SmsRepository(context)
        val entry = if (target.authority == MMS_TARGET) repo.mmsInboxEntry(id) else repo.inboxEntry(id)
        return entry?.takeIf { e ->
            e.threadId > 0 && e.address.isNotBlank() && targetUri(e) == target
        }
    }

    private const val SMS_TARGET = "incoming-sms"
    private const val MMS_TARGET = "incoming-mms"

    private fun targetUri(entry: SmsInboxEntry): Uri = Uri.Builder().scheme("victorsms").authority(if (entry.mms) MMS_TARGET else SMS_TARGET)
        .appendPath(entry.id.toString()).appendPath(entry.threadId.toString()).appendPath(entry.dateMs.toString()).build()

    private fun tag(threadId: Long): String = "incoming_sms:$threadId"
}

class IncomingSmsReadReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != IncomingSmsNotifications.MARK_READ) return
        if (context.getSystemService(KeyguardManager::class.java).isDeviceLocked) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                runCatching {
                    val entry = IncomingSmsNotifications.resolveTarget(context, intent.data) ?: return@runCatching
                    IncomingSmsNotifications.markRead(context, entry)
                }
            } finally {
                pending.finish()
            }
        }
    }
}

/**
 * The alert's Reply (roadmap 8c, opt-in). Sends only the text the owner typed into the notification, to the sender of the
 * text the alert points at, on the SIM last chosen for that number. Refused while the phone is locked. A refused send or an
 * unknown outcome raises the same generic notice as quick replies; nothing is retried. On success the thread is marked
 * read up to that text and its alert is cleared.
 */
class IncomingSmsReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != IncomingSmsNotifications.REPLY) return
        if (context.getSystemService(KeyguardManager::class.java).isDeviceLocked) return
        if (!SmsAlertDetails.enabled(context)) return
        val text = SmsAlertDetails.replyText(
            androidx.core.app.RemoteInput.getResultsFromIntent(intent)?.getCharSequence(IncomingSmsNotifications.REPLY_KEY)) ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val entry = IncomingSmsNotifications.resolveTarget(context, intent.data) ?: return@launch
                val sim = SmsSubscriptions(context).preferred(entry.address)
                val result = runCatching { SmsRepository(context).send(entry.address, text, com.victorious.comms.Author.OWNER, sim) }
                val problem = QuickReplyProblem.of(result)
                if (problem != null) {
                    runCatching { IncomingSmsNotifications.postQuickReplyProblem(context, problem) }
                    runCatching { IncomingSmsNotifications.repost(context, entry) }
                } else runCatching { IncomingSmsNotifications.markRead(context, entry) }
            } finally {
                pending.finish()
            }
        }
    }
}

/** Open the normal composer without replacing the existing app task or accepting a recipient from another app. */
class IncomingSmsConversationActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val target = intent?.data
        setContent {
            VictorSMSTheme {
                var loaded by remember { mutableStateOf(false) }
                var entry by remember { mutableStateOf<SmsInboxEntry?>(null) }
                LaunchedEffect(target) {
                    entry = withContext(Dispatchers.IO) {
                        runCatching { IncomingSmsNotifications.resolveTarget(this@IncomingSmsConversationActivity, target) }.getOrNull()
                    }
                    loaded = true
                }
                val message = entry
                if (message != null) {
                    SmsThreadScreen(message.threadId, message.address) { finish() }
                } else {
                    Page(getString(R.string.incoming_sms_title), actions = {
                        TextButton(onClick = { finish() }) { Text(getString(android.R.string.cancel)) }
                    }) {
                        if (loaded) Text(getString(R.string.incoming_sms_unavailable)) else CircularProgressIndicator()
                    }
                }
            }
        }
    }
}

/**
 * The alert's Copy code (roadmap 9d, only with the opt-in alert details). Copies the one verification code in the text the
 * alert points at. Refused while the phone is locked. On Android 13 and later the clipboard entry is marked sensitive, so
 * the system's copy preview hides it.
 */
class OneTimeCodeCopyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != IncomingSmsNotifications.COPY_CODE) return
        if (context.getSystemService(KeyguardManager::class.java).isDeviceLocked) return
        if (!SmsAlertDetails.enabled(context)) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            val code = runCatching {
                IncomingSmsNotifications.resolveTarget(context, intent.data)?.takeIf { !it.mms }?.let { OneTimeCodes.find(it.body) }
            }.getOrNull()
            if (code == null) { pending.finish(); return@launch }
            // The clipboard and the toast are used from the main thread; the broadcast ends once the copy is done.
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                try {
                    runCatching {
                        val clip = android.content.ClipData.newPlainText(context.getString(R.string.incoming_sms_code_label), code)
                        if (android.os.Build.VERSION.SDK_INT >= 33) {
                            clip.description.extras = android.os.PersistableBundle().apply {
                                putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true)
                            }
                        }
                        context.getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(clip)
                        // Android 13 and later show their own "Copied" notice.
                        if (android.os.Build.VERSION.SDK_INT < 33) {
                            android.widget.Toast.makeText(context, R.string.incoming_sms_code_copied, android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                } finally {
                    pending.finish()
                }
            }
        }
    }
}
