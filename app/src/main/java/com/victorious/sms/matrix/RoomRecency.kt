package com.victorious.sms.matrix

import org.matrix.rustcomponents.sdk.LatestEventValue

/**
 * Orders Matrix rooms by their latest activity (Victorious Framework).
 *
 * The SDK reports the latest event of a room with [org.matrix.rustcomponents.sdk.Room.latestEvent]. A room with no
 * event, or one whose time cannot be read, counts as activity 0 and sorts last, by name. Timestamps come from
 * homeservers and bridges, so they are never trusted blindly: a time in the future would pin a room to the top
 * of the inbox for as long as the clock lies, so it is capped (see [normalize]).
 */
object RoomRecency {
    /** A time further ahead of this phone's clock than this is treated as "now plus this much". */
    const val FUTURE_SLACK_MS = 5 * 60_000L

    /** Milliseconds since the epoch of the room's latest event, or 0 when there is none. */
    fun activityMs(latest: LatestEventValue, nowMs: Long): Long = when (latest) {
        is LatestEventValue.Remote -> normalize(latest.timestamp.toLong(), nowMs)
        is LatestEventValue.Local -> normalize(latest.timestamp.toLong(), nowMs)
        else -> 0L
    }

    /** Negative or overflowed values become 0; times later than [nowMs] + [FUTURE_SLACK_MS] are capped to that. */
    internal fun normalize(timestampMs: Long, nowMs: Long): Long =
        if (timestampMs <= 0L) 0L else minOf(timestampMs, nowMs + FUTURE_SLACK_MS)
}

/** Newest activity first; ties and rooms without activity fall back to the name, case-insensitively. Stable. */
internal fun <T> List<T>.sortedByRecency(activityMs: (T) -> Long, name: (T) -> String): List<T> =
    sortedWith(compareByDescending<T> { activityMs(it) }.thenBy { name(it).lowercase() })
