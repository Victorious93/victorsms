package com.victorious.sms.matrix

import android.content.Context

/**
 * Which Matrix threads have replies you have not seen (Victorious Framework, 2026-12-21; roadmap 7c). A thread is
 * unread when its newest reply is someone else's and is newer than both the last time you opened that thread on this
 * phone and the moment threads were first used here, so turning the feature on does not mark every old thread unread.
 * Stored on this phone only (room and event ids and times, no message text); never sent as a receipt.
 */
object ThreadReads {
    private const val PREFS = "matrix_thread_reads"
    private const val BASELINE = "baseline_ms"
    const val MAX_MARKS = 500

    fun key(accountId: String, roomId: String, rootEventId: String) = "$accountId|$roomId|$rootEventId"

    /** Kept free of Android and SDK types so it is unit-tested on the JVM. */
    fun unread(latestMs: Long, latestIsMine: Boolean, lastSeenMs: Long?, baselineMs: Long): Boolean =
        !latestIsMine && latestMs > maxOf(lastSeenMs ?: 0L, baselineMs)

    /** The marks to keep: at most [max], dropping the oldest-seen first. */
    fun prune(marks: Map<String, Long>, max: Int = MAX_MARKS): Map<String, Long> =
        if (marks.size <= max) marks else marks.entries.sortedByDescending { it.value }.take(max).associate { it.key to it.value }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** When threads were first used on this phone; set on the first call. */
    fun baseline(context: Context, nowMs: Long = System.currentTimeMillis()): Long {
        val p = prefs(context)
        val saved = p.getLong(BASELINE, 0L)
        if (saved > 0L) return saved
        p.edit().putLong(BASELINE, nowMs).apply()
        return nowMs
    }

    fun lastSeen(context: Context, key: String): Long? = prefs(context).getLong(key, -1L).takeIf { it >= 0L }

    fun isUnread(context: Context, key: String, latestMs: Long, latestIsMine: Boolean): Boolean =
        unread(latestMs, latestIsMine, lastSeen(context, key), baseline(context))

    fun markSeen(context: Context, key: String, nowMs: Long = System.currentTimeMillis()) {
        val p = prefs(context)
        val marks = p.all.filterKeys { it != BASELINE }.mapNotNull { (k, v) -> (v as? Long)?.let { k to it } }.toMap() + (key to nowMs)
        val kept = prune(marks)
        p.edit().apply {
            marks.keys.filter { it !in kept }.forEach { remove(it) }
            putLong(key, nowMs)
        }.apply()
    }
}
