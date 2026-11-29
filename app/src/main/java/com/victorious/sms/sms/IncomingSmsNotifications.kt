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
        val notifications = manager(context)
        if (!notifications.areNotificationsEnabled()) return
        val entry = SmsRepository(context).inboxEntry(ContentUris.parseId(stored)) ?: return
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
        val label = context.getString(R.string.incoming_sms_title)
        val publicVersion = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_sms_alert)
            .setContentTitle(label)
            .build()
        val action = NotificationCompat.Action.Builder(0, context.getString(R.string.incoming_sms_mark_read), markRead)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
            .setAuthenticationRequired(true)
            .build()
        val alert = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_sms_alert)
            .setContentTitle(label)
            .setContentText(context.getString(R.string.incoming_sms_open))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setWhen(entry.dateMs)
            .setContentIntent(open)
            .addAction(action)
            .build()
        notifications.notify(tag(entry.threadId), NOTIFICATION_ID, alert)
    }

    // Serialize posting and clearing so a newly delivered text cannot lose its alert to an older read action.
    @Synchronized
    fun markRead(context: Context, threadId: Long, throughId: Long) {
        if (SmsRepository(context).markReadThrough(threadId, throughId)) {
            manager(context).cancel(tag(threadId), NOTIFICATION_ID)
        }
    }

    fun resolveTarget(context: Context, target: Uri?): SmsInboxEntry? {
        if (target?.scheme != "victorsms" || target.authority != "incoming-sms") return null
        val id = target.pathSegments.firstOrNull()?.toLongOrNull() ?: return null
        return SmsRepository(context).inboxEntry(id)?.takeIf { entry ->
            entry.threadId > 0 && entry.address.isNotBlank() && targetUri(entry) == target
        }
    }

    private fun targetUri(entry: SmsInboxEntry): Uri = Uri.Builder().scheme("victorsms").authority("incoming-sms")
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
                    IncomingSmsNotifications.markRead(context, entry.threadId, entry.id)
                }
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
