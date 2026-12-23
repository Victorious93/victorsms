package com.victorious.sms.ui.screens

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Archived chats (roadmap 9e, like Google Messages, Signal and Beeper). Archiving takes a chat out of the Inbox into an
 * "Archived (n)" row; a new message brings it back. Kept on this phone only (SharedPreferences: inbox keys and the time of
 * the chat's newest message when it was archived, no names or text), never sent anywhere, and never deletes anything.
 * The rules are pure Kotlin so they are unit-tested on the JVM.
 */
object ArchivedChats {
    /** Enough for years of tidying; the oldest are forgotten past this. */
    const val MAX = 500
    private const val PREFS = "archived_chats"
    private const val PREFIX = "arch:"

    private val _revisions = MutableStateFlow(0)
    /** Bumped after every archive or unarchive, so the Inbox reloads. */
    val revisions: StateFlow<Int> = _revisions

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Inbox key to the date of the chat's newest message when it was archived. */
    fun all(ctx: Context): Map<String, Long> = prefs(ctx).all.mapNotNull { (k, v) ->
        if (k.startsWith(PREFIX) && v is Long) k.removePrefix(PREFIX) to v else null
    }.toMap()

    /** Archives [key] as of [latestMessageMs], the date of its newest message now. */
    fun archive(ctx: Context, key: String, latestMessageMs: Long) {
        val edit = prefs(ctx).edit().putLong(PREFIX + key, latestMessageMs)
        overflow(all(ctx) + (key to latestMessageMs)).forEach { edit.remove(PREFIX + it) }
        edit.apply()
        _revisions.value++
    }

    fun unarchive(ctx: Context, key: String) = forget(ctx, listOf(key))

    /** Drops archive marks, for example of chats that came back with a new message. */
    fun forget(ctx: Context, keys: Collection<String>) {
        if (keys.isEmpty()) return
        val edit = prefs(ctx).edit()
        keys.forEach { edit.remove(PREFIX + it) }
        edit.apply()
        _revisions.value++
    }

    /** A chat stays archived only while nothing newer than its archived date has arrived. */
    fun isArchived(archived: Map<String, Long>, key: String, latestMessageMs: Long): Boolean {
        val at = archived[key] ?: return false
        return latestMessageMs <= at
    }

    /** Archive marks whose chat has a newer message now, given each chat's current newest date. */
    fun returned(archived: Map<String, Long>, latest: Map<String, Long>): List<String> =
        archived.filter { (k, at) -> latest[k]?.let { it > at } == true }.keys.sorted()

    /** Keys to forget so at most [MAX] stay: the ones archived as of the oldest messages go first. */
    fun overflow(archived: Map<String, Long>): List<String> =
        if (archived.size <= MAX) emptyList()
        else archived.entries.sortedWith(compareBy({ it.value }, { it.key })).take(archived.size - MAX).map { it.key }
}
