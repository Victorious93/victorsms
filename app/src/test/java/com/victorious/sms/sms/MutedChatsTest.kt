package com.victorious.sms.sms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MutedChatsTest {
    @Test fun mutedUntilItsEndTime() {
        val mutes = mapOf("sms:1" to 1_000L, "mx:a:!r" to MutedChats.ALWAYS)
        assertTrue(MutedChats.isMuted(mutes, "sms:1", 999L))
        assertFalse(MutedChats.isMuted(mutes, "sms:1", 1_000L))
        assertTrue(MutedChats.isMuted(mutes, "mx:a:!r", Long.MAX_VALUE - 1))
        assertFalse(MutedChats.isMuted(mutes, "sms:2", 0L))
    }

    @Test fun endedListsOnlyMutesThatAreOver() {
        val mutes = mapOf("b" to 10L, "a" to 5L, "c" to MutedChats.ALWAYS)
        assertEquals(listOf("a", "b"), MutedChats.ended(mutes, 10L))
        assertEquals(emptyList<String>(), MutedChats.ended(mutes, 4L))
    }

    @Test fun overflowForgetsTheMutesEndingSoonest() {
        val many = (1..MutedChats.MAX + 2).associate { "k$it" to it.toLong() }
        assertEquals(listOf("k1", "k2"), MutedChats.overflow(many))
        assertEquals(emptyList<String>(), MutedChats.overflow(mapOf("x" to 1L)))
    }

    @Test fun choicesEndAfterNowAndTheLastHasNoEnd() {
        val now = 1_000_000L
        val c = MutedChats.choices(now)
        assertEquals(listOf("1 hour", "8 hours", "1 day", "1 week", "Until I unmute"), c.map { it.first })
        assertEquals(now + 3_600_000L, c[0].second)
        assertTrue(c.zipWithNext().all { (x, y) -> y.second > x.second })
        assertEquals(MutedChats.ALWAYS, c.last().second)
    }
}
