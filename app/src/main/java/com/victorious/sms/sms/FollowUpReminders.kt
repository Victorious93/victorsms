package com.victorious.sms.sms

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.victorious.comms.FollowKind
import com.victorious.comms.FollowUp
import com.victorious.comms.FollowUps
import com.victorious.comms.MessageRef
import com.victorious.comms.ReminderPlace
import com.victorious.sms.R
import com.victorious.sms.archive.ArchiveRuntime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Victorious Framework: "remind me if nobody replied" on Android. The rules live in comms-core ([FollowUps]); this is the alarm and
 * the notification around it. It only reminds the owner. It never sends, drafts or replies, and asks for no new permission
 * (it uses an inexact alarm, like scheduled texts, so a reminder can be a little late).
 *
 *  - Alarms do not survive a reboot or an app update, so [FollowUpReceiver] re-arms on boot and the app re-arms on start.
 *  - The notification names the conversation and shows the owner's own note, hidden on the lock screen. It is skipped when the app's
 *    notifications are off; the reminder is then still shown, as fired, on the conversation screen.
 *  - Never run on a device.
 */
object FollowUpReminders {
    internal const val ACTION_DUE = "com.victorious.sms.FOLLOW_UP_DUE"
    private val changes = MutableStateFlow(0L)
    val revisions = changes.asStateFlow()

    fun add(context: Context, conversation: Long, delayMs: Long, note: String = ""): FollowUp {
        val followUps = followUps(context)
        val due = System.currentTimeMillis() + delayMs
        val created = followUps.add(conversation, due, note)
        arm(context)
        changes.update { it + 1 }
        return created
    }

    /** Sets a reminder on one saved message. Only reminds; nothing is sent. */
    fun addAtTime(context: Context, conversation: Long, messageId: Long, dueAt: Long, note: String = ""): FollowUp {
        val created = followUps(context).addAtTime(conversation, messageId, dueAt, note)
        arm(context)
        changes.update { it + 1 }
        return created
    }

    /**
     * Sets a reminder on one message in an SMS thread or a Matrix room (roadmap 7b). It is kept in the archive database with the chat's
     * title and a one-line preview; refused while the saved conversations are locked, because a reminder written then would be lost.
     * Only reminds; nothing is sent.
     */
    fun addForLiveMessage(context: Context, ref: MessageRef, place: ReminderPlace, title: String, preview: String, dueAt: Long): FollowUp {
        check(!ArchiveRuntime.isLocked()) { "Reminders cannot be saved while the saved conversations are locked. Unlock them and try again." }
        val created = followUps(context).addForLiveMessage(ref, place, title, preview, dueAt)
        arm(context)
        changes.update { it + 1 }
        return created
    }

    /** Open reminders set from one SMS thread or Matrix room; empty while the saved conversations are locked or absent. */
    fun openForPlace(context: Context, place: ReminderPlace): List<FollowUp> =
        if (ArchiveRuntime.isLocked() || !ArchiveRuntime.exists(context.applicationContext)) emptyList() else followUps(context).openForPlace(place)

    fun list(context: Context): List<FollowUp> = followUps(context).list(200)

    fun openForMessages(context: Context, conversation: Long): List<FollowUp> = followUps(context).openForMessages(conversation)

    fun messagePresent(context: Context, f: FollowUp): Boolean = followUps(context).messagePresent(f)

    fun dismiss(context: Context, uid: String): Boolean =
        followUps(context).dismiss(uid).also { arm(context); changes.update { it + 1 } }

    fun open(context: Context, conversation: Long): FollowUp? = followUps(context).open(conversation)

    fun hasReply(context: Context, f: FollowUp): Boolean = followUps(context).hasReply(f)

    /** Reminds the owner about every reminder that is due and unanswered. Returns how many were shown (or tried). */
    @Synchronized
    fun runDue(context: Context, followUps: FollowUps = followUps(context), titleOf: (Long) -> String = { titleFor(context, it) }): Int {
        val due = followUps.claimDue()
        due.forEach { f ->
            if (f.kind == FollowKind.AT_TIME) {
                val snippet = runCatching { followUps.snippet(f) }.getOrNull()
                val title = if (f.outsideArchive) f.title else titleOf(f.conversation)
                FollowUpNotifications.postMessageReminder(context, f, title, snippet, runCatching { followUps.messagePresent(f) }.getOrDefault(true))
            } else FollowUpNotifications.post(context, f, titleOf(f.conversation))
        }
        if (due.isNotEmpty()) changes.update { it + 1 }
        return due.size
    }

    /** Sets (or clears) the one alarm for the earliest waiting reminder. Never throws. */
    @Synchronized
    fun arm(context: Context, followUps: FollowUps? = null) {
        runCatching {
            val app = context.applicationContext
            // Nothing can exist before the archive does; do not create it just to find that out.
            if (followUps == null && !ArchiveRuntime.exists(app)) return
            val alarms = app.getSystemService(AlarmManager::class.java) ?: return
            val pi = alarmIntent(app)
            val store = followUps ?: followUps(app)
            // A locked archive is a temporary empty one: do not cancel the real alarm because of it.
            if (followUps == null && ArchiveRuntime.isLocked()) return
            val next = store.nextDue()
            if (next == null) alarms.cancel(pi)
            else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, maxOf(next, System.currentTimeMillis() + 1_000), pi)
        }
    }

    private fun titleFor(context: Context, conversation: Long): String =
        runCatching { ArchiveRuntime.get(context).archive.conversation(conversation)?.title }.getOrNull().orEmpty()

    private fun alarmIntent(app: Context): PendingIntent = PendingIntent.getBroadcast(
        app, 1, Intent(app, FollowUpReceiver::class.java).setAction(ACTION_DUE), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun followUps(context: Context) = FollowUps(ArchiveRuntime.get(context).archive)
}

internal object FollowUpNotifications {
    private const val CHANNEL = "follow_up_reminders"
    private const val NOTIFICATION_ID = 3
    private const val TAG_PREFIX = "follow_up:"

    fun tag(uid: String) = TAG_PREFIX + uid

    fun post(context: Context, f: FollowUp, title: String) {
        val notifications = context.getSystemService(NotificationManager::class.java)
        if (!notifications.areNotificationsEnabled()) return
        notifications.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.follow_up_channel), NotificationManager.IMPORTANCE_DEFAULT))
        if (notifications.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return
        val heading = context.getString(R.string.follow_up_title)
        val who = title.ifBlank { context.getString(R.string.follow_up_unnamed) }
        val text = context.getString(R.string.follow_up_text, who) + if (f.note.isNotBlank()) " " + f.note else ""
        val open = PendingIntent.getActivity(context, 0,
            Intent(context, com.victorious.sms.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        val publicVersion = NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_sms_alert).setContentTitle(heading).build()
        val alert = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_sms_alert)
            .setContentTitle(heading)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        notifications.notify(tag(f.uid), NOTIFICATION_ID, alert)
    }

    /**
     * A reminder on one message. Names the conversation and, off the lock screen only, up to 60 characters of the message.
     * Tapping opens the saved conversation scrolled to that message (or the conversation if the message is gone).
     */
    fun postMessageReminder(context: Context, f: FollowUp, title: String, snippet: String?, present: Boolean) {
        val notifications = context.getSystemService(NotificationManager::class.java)
        if (!notifications.areNotificationsEnabled()) return
        notifications.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.follow_up_channel), NotificationManager.IMPORTANCE_DEFAULT))
        if (notifications.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return
        val heading = "Message reminder"
        val who = title.ifBlank { context.getString(R.string.follow_up_unnamed) }
        val text = messageReminderText(who, snippet, present, f.note)
        val intent = Intent(context, com.victorious.sms.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val place = f.place
        if (place != null) {
            // Set from the SMS thread or a Matrix room: open that chat.
            intent.putExtra(com.victorious.sms.MainActivity.EXTRA_OPEN_REMINDER_PLACE, place)
        } else {
            intent.putExtra(com.victorious.sms.MainActivity.EXTRA_OPEN_SAVED_CONVERSATION, f.conversation)
            if (present) f.archiveMessageId?.let { intent.putExtra(com.victorious.sms.MainActivity.EXTRA_OPEN_SAVED_MESSAGE, it) }
        }
        val open = PendingIntent.getActivity(context, ("msg:" + f.uid).hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val publicVersion = NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_sms_alert).setContentTitle(heading).build()
        val alert = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_sms_alert)
            .setContentTitle(heading)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        notifications.notify(tag(f.uid), NOTIFICATION_ID, alert)
    }
}

/** Text of a message reminder notification (shown only off the lock screen). */
internal fun messageReminderText(who: String, snippet: String?, present: Boolean, note: String): String {
    val base = "Reminder about a message in " + who + "."
    val body = when {
        !present -> " Message no longer on this phone."
        !snippet.isNullOrBlank() -> " " + snippet
        else -> ""
    }
    return base + body + if (note.isNotBlank()) " (" + note + ")" else ""
}

/** Fires when a follow-up reminder is due, and after a reboot or app update (alarms are lost then). Not exported. */
class FollowUpReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != FollowUpReminders.ACTION_DUE && action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        Thread {
            try {
                if (action == FollowUpReminders.ACTION_DUE) FollowUpReminders.runDue(context)
                FollowUpReminders.arm(context)
            } catch (_: Throwable) {
                // A failure here must not crash the process; the next alarm or app start tries again.
            } finally {
                pending.finish()
            }
        }.start()
    }
}
