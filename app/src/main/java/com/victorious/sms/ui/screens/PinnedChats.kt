package com.victorious.sms.ui.screens

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Chats pinned to the top of the Inbox (roadmap 8d). Kept on this phone only (SharedPreferences, inbox keys and pin times,
 * no names or text) and never sent anywhere. The most recently pinned chat comes first; at most [MAX] are pinned.
 * The ordering rules are pure Kotlin so they are unit-tested on the JVM.
 */
object PinnedChats {
    const val MAX = 10
    private const val PREFS = "pinned_chats"
    private const val PREFIX = "pin:"

    private val _revisions = MutableStateFlow(0)
    /** Bumped after every pin or unpin, so the Inbox reloads. */
    val revisions: StateFlow<Int> = _revisions

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Inbox key to the time it was pinned. */
    fun all(ctx: Context): Map<String, Long> = prefs(ctx).all.mapNotNull { (k, v) ->
        if (k.startsWith(PREFIX) && v is Long) k.removePrefix(PREFIX) to v else null
    }.toMap()

    /** Pins [key]; false (and nothing changes) when [MAX] other chats are already pinned. */
    fun pin(ctx: Context, key: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (!canPin(all(ctx), key)) return false
        prefs(ctx).edit().putLong(PREFIX + key, nowMs).apply()
        _revisions.value++
        return true
    }

    fun unpin(ctx: Context, key: String) {
        prefs(ctx).edit().remove(PREFIX + key).apply()
        _revisions.value++
    }

    fun canPin(pinned: Map<String, Long>, key: String): Boolean = key in pinned || pinned.size < MAX

    /** Pinned items first (most recently pinned first), then the rest by [date], newest first. */
    fun <T> order(items: List<T>, key: (T) -> String, date: (T) -> Long, pinned: Map<String, Long>): List<T> {
        val (top, rest) = items.partition { key(it) in pinned }
        return top.sortedByDescending { pinned.getValue(key(it)) } + rest.sortedByDescending(date)
    }
}
