package com.victorious.sms.sms

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.victorious.comms.Snooze
import com.victorious.comms.Snoozes
import com.victorious.sms.archive.ArchiveRuntime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Android side of chat snooze (roadmap 7a). Snoozes live in the encrypted archive ([Snoozes]). One inexact alarm is set for the
 * next snooze end, re-armed at boot and app start. When a snooze ends the chat simply returns to the Inbox with its unread count;
 * there is no "snooze ended" notification. Never logs keys.
 */
object SnoozeAlarms {
    internal const val ACTION_WAKE = "com.victorious.sms.SNOOZE_WAKE"
    private val changes = MutableStateFlow(0L)
    val revisions = changes.asStateFlow()

    class StoreLockedException : IllegalStateException("The saved data is locked right now, so snoozes cannot be changed. Try again later.")

    private fun store(context: Context): Snoozes {
        val h = ArchiveRuntime.get(context)
        if (ArchiveRuntime.isLocked()) throw StoreLockedException()
        return Snoozes(h.archive)
    }

    /** Snoozes a chat. Throws [StoreLockedException] when the archive is locked, or IllegalArgumentException for a bad time. */
    fun snooze(context: Context, key: String, untilMs: Long): Snooze =
        store(context).snooze(key, untilMs).also { arm(context); changes.update { it + 1 } }

    fun unsnooze(context: Context, key: String): Boolean =
        store(context).unsnooze(key).also { arm(context); changes.update { it + 1 } }

    /** Keys of chats snoozed right now. Empty when the archive is locked or unavailable, so no chat is hidden by mistake. */
    fun activeKeys(context: Context): Set<String> = runCatching {
        if (!ArchiveRuntime.exists(context) && ArchiveRuntime.status == null) return emptySet()
        store(context).activeKeys()
    }.getOrDefault(emptySet())

    fun active(context: Context): List<Snooze> = runCatching { store(context).active() }.getOrDefault(emptyList())

    fun isSnoozed(context: Context, key: String): Boolean = runCatching { store(context).isSnoozed(key) }.getOrDefault(false)

    /** Removes ended snoozes and tells the screens. */
    fun wake(context: Context) {
        runCatching { if (store(context).expire() > 0) changes.update { it + 1 } }
        changes.update { it + 1 }
    }

    /** Sets (or clears) the one alarm for the next snooze end. Never throws. */
    @Synchronized
    fun arm(context: Context, store: Snoozes? = null) {
        runCatching {
            val app = context.applicationContext
            if (store == null && !ArchiveRuntime.exists(app)) return
            val alarms = app.getSystemService(AlarmManager::class.java) ?: return
            val pi = alarmIntent(app)
            if (store == null && ArchiveRuntime.isLocked()) return
            val s = store ?: Snoozes(ArchiveRuntime.get(app).archive)
            s.expire()
            val next = s.nextWake()
            if (next == null) alarms.cancel(pi)
            else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, maxOf(next, System.currentTimeMillis() + 1_000), pi)
        }
    }

    private fun alarmIntent(app: Context): PendingIntent = PendingIntent.getBroadcast(
        app, 1, Intent(app, SnoozeReceiver::class.java).setAction(ACTION_WAKE), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

/** Fires when a snooze ends, and after a reboot or app update (alarms are lost then). Not exported. */
class SnoozeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != SnoozeAlarms.ACTION_WAKE && action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        Thread {
            try {
                SnoozeAlarms.wake(context)
                SnoozeAlarms.arm(context)
            } catch (_: Throwable) {
                // Must not crash the process; the next alarm or app start tries again.
            } finally {
                pending.finish()
            }
        }.start()
    }
}
