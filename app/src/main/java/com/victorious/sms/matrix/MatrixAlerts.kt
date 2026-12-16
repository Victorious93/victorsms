package com.victorious.sms.matrix

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.victorious.sms.MainActivity
import com.victorious.sms.R

/** What the alert rules need from a room (no SDK types, so the rules run on the JVM). */
data class RoomUnread(val accountId: String, val roomId: String, val name: String, val unread: Int)

fun RoomSummary.toUnread() = RoomUnread(accountId, id, name, unreadCount)

/** One room that got new messages since the last look. */
data class MatrixAlert(val key: String, val accountId: String, val roomId: String, val roomName: String, val unread: Int)

/**
 * When to alert for Matrix and bridged chats. Pure, unit-tested: the first look after start only records the counts
 * (no alert for an old backlog), then a room alerts when its unread count goes up, unless it is open on screen.
 */
object MatrixAlertRules {
    fun key(accountId: String, roomId: String) = "$accountId|$roomId"

    fun newArrivals(previous: Map<String, Int>?, rooms: List<RoomUnread>, openRoomKey: String?): List<MatrixAlert> {
        if (previous == null) return emptyList()
        return rooms.mapNotNull { r ->
            val k = key(r.accountId, r.roomId)
            if (k == openRoomKey || r.unread <= (previous[k] ?: 0)) null
            else MatrixAlert(k, r.accountId, r.roomId, r.name, r.unread)
        }
    }

    fun counts(rooms: List<RoomUnread>): Map<String, Int> = rooms.associate { key(it.accountId, it.roomId) to it.unread }
}

/**
 * Posts one alert per chat with new messages: the chat's name and how many are new, never a message body or sender.
 * The lock screen shows only "New chat message". Tapping opens the chat.
 */
object MatrixAlerts {
    private const val CHANNEL = "matrix_messages"
    private const val ID = 2

    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)

    fun post(context: Context, alert: MatrixAlert) {
        val nm = manager(context)
        if (!nm.areNotificationsEnabled()) return
        nm.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.matrix_alert_channel), NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(context, alert.key.hashCode(),
            Intent(context, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_OPEN_ROOM_ACCOUNT, alert.accountId)
                .putExtra(MainActivity.EXTRA_OPEN_ROOM_ID, alert.roomId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val text = if (alert.unread == 1) "1 new message" else "${alert.unread} new messages"
        val publicVersion = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_sms_alert).setContentTitle(context.getString(R.string.matrix_alert_public)).build()
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_sms_alert)
            .setContentTitle(alert.roomName)
            .setContentText(text)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .build()
        runCatching { nm.notify(alert.key, ID, n) }
    }

    fun cancel(context: Context, key: String) = runCatching { manager(context).cancel(key, ID) }
}
