package com.victorious.sms.sms

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Muted chats (roadmap 10a, like Signal, Google Messages and Beeper). A muted chat stays in the Inbox but posts no alerts
 * until its mute ends or the owner unmutes it. Unlike snooze it is not hidden, and no alarm is needed: a mute that has
 * ended is simply ignored and forgotten at the next look. Kept on this phone only (SharedPreferences: inbox keys and end
 * times, no names or text), never sent anywhere. Messages are still stored and counted as unread. The rules are pure
 * Kotlin so they are unit-tested on the JVM.
 */
object MutedChats {
    /** End time of a mute that lasts until the owner unmutes. */
    const val ALWAYS = Long.MAX_VALUE
    /** Plenty for real use; the mutes ending soonest are forgotten past this. */
    const val MAX = 500
    private const val PREFS = "muted_chats"
    private const val PREFIX = "mute:"

    private val _revisions = MutableStateFlow(0)
    /** Bumped after every mute or unmute, so the Inbox reloads. */
    val revisions: StateFlow<Int> = _revisions

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Inbox key to mute end time, ended mutes included (use [active] to drop them). */
    fun all(ctx: Context): Map<String, Long> = prefs(ctx).all.mapNotNull { (k, v) ->
        if (k.startsWith(PREFIX) && v is Long) k.removePrefix(PREFIX) to v else null
    }.toMap()

    /** Mutes that have not ended at [now]. Ended ones are removed from storage. */
    fun active(ctx: Context, now: Long = System.currentTimeMillis()): Map<String, Long> {
        val stored = all(ctx)
        val ended = ended(stored, now)
        if (ended.isNotEmpty()) {
            val edit = prefs(ctx).edit()
            ended.forEach { edit.remove(PREFIX + it) }
            edit.apply()
        }
        return stored - ended.toSet()
    }

    /** Mutes [key] until [untilMs] ([ALWAYS] for no end). Muting again replaces the end time. */
    fun mute(ctx: Context, key: String, untilMs: Long) {
        require(key.isNotBlank() && !key.startsWith("bot:")) { "This chat cannot be muted." }
        val edit = prefs(ctx).edit().putLong(PREFIX + key, untilMs)
        overflow(all(ctx) + (key to untilMs)).forEach { edit.remove(PREFIX + it) }
        edit.apply()
        _revisions.value++
    }

    fun unmute(ctx: Context, key: String) {
        prefs(ctx).edit().remove(PREFIX + key).apply()
        _revisions.value++
    }

    /** True while [key] is muted. Never throws; on any problem the chat alerts as usual. */
    fun isMuted(ctx: Context, key: String, now: Long = System.currentTimeMillis()): Boolean =
        runCatching { isMuted(all(ctx), key, now) }.getOrDefault(false)

    /** A mute holds until its end time; a stored time at or before [now] has ended. */
    fun isMuted(mutes: Map<String, Long>, key: String, now: Long): Boolean {
        val until = mutes[key] ?: return false
        return until > now
    }

    /** Keys whose mute has ended at [now], sorted. */
    fun ended(mutes: Map<String, Long>, now: Long): List<String> = mutes.filter { it.value <= now }.keys.sorted()

    /** Keys to forget so at most [MAX] stay: the mutes that end soonest go first. */
    fun overflow(mutes: Map<String, Long>): List<String> =
        if (mutes.size <= MAX) emptyList()
        else mutes.entries.sortedWith(compareBy({ it.value }, { it.key })).take(mutes.size - MAX).map { it.key }

    /** The mute choices offered: label to end time. */
    fun choices(now: Long): List<Pair<String, Long>> = listOf(
        "1 hour" to now + HOUR,
        "8 hours" to now + 8 * HOUR,
        "1 day" to now + 24 * HOUR,
        "1 week" to now + 7 * 24 * HOUR,
        "Until I unmute" to ALWAYS,
    )

    private const val HOUR = 3_600_000L
}
