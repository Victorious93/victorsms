package com.victorious.sms.matrix

import org.junit.Assert.assertEquals
import org.junit.Test

/** Victorious Framework: Matrix room ordering by latest activity. */
class RoomRecencyTest {
    private data class R(val name: String, val at: Long)
    private val now = 1_800_000_000_000L
    private fun order(vararg rooms: R) = rooms.toList().sortedByRecency({ it.at }, { it.name }).map { it.name }

    @Test fun newestActivityFirst() =
        assertEquals(listOf("c", "a", "b"), order(R("a", 20), R("b", 10), R("c", 30)))

    @Test fun roomsWithoutActivitySortLastByName() =
        assertEquals(listOf("zed", "alpha", "Beta"), order(R("Beta", 0), R("zed", 5), R("alpha", 0)))

    @Test fun equalActivityFallsBackToCaseInsensitiveName() =
        assertEquals(listOf("alpha", "Beta", "gamma"), order(R("gamma", 7), R("Beta", 7), R("alpha", 7)))

    @Test fun orderingIsStableForIdenticalKeys() {
        val a = R("same", 1); val b = R("same", 1)
        val out = listOf(a, b).sortedByRecency({ it.at }, { it.name })
        assertEquals(true, out[0] === a && out[1] === b)
    }

    @Test fun emptyListIsFine() = assertEquals(emptyList<String>(), order())

    @Test fun pastTimesPassThrough() = assertEquals(now - 1_000, RoomRecency.normalize(now - 1_000, now))

    @Test fun invalidTimesBecomeZero() {
        assertEquals(0L, RoomRecency.normalize(0L, now))
        assertEquals(0L, RoomRecency.normalize(-5L, now))
        assertEquals(0L, RoomRecency.normalize(ULong.MAX_VALUE.toLong(), now)) // overflows to -1
    }

    @Test fun aTimeFarInTheFutureCannotPinARoomToTheTopForLong() {
        val capped = RoomRecency.normalize(4_102_444_800_000L, now) // year 2100
        assertEquals(now + RoomRecency.FUTURE_SLACK_MS, capped)
        // Real activity that arrives after the slack has passed outranks the liar again.
        val later = now + RoomRecency.FUTURE_SLACK_MS + 1
        assertEquals(listOf("real", "liar"), order(R("liar", capped), R("real", RoomRecency.normalize(later, later))))
    }

    @Test fun smallClockSkewIsKept() =
        assertEquals(now + 60_000, RoomRecency.normalize(now + 60_000, now))
}
