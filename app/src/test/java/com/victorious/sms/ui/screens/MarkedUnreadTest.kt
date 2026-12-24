package com.victorious.sms.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkedUnreadTest {
    @Test fun aMarkOrTheSourceMakesAChatUnread() {
        val marks = mapOf("sms:1" to 5L)
        assertTrue(MarkedUnread.shownUnread(false, marks, "sms:1"))
        assertTrue(MarkedUnread.shownUnread(true, marks, "sms:2"))
        assertFalse(MarkedUnread.shownUnread(false, marks, "sms:2"))
    }

    @Test fun theActionFollowsWhatCanBeCleared() {
        assertEquals(MarkedUnread.Action.MARK_READ, MarkedUnread.action(sourceUnread = false, marked = true, canClearSource = false))
        assertEquals(MarkedUnread.Action.MARK_READ, MarkedUnread.action(sourceUnread = true, marked = false, canClearSource = true))
        // An unread email cannot be marked read from here, so nothing is offered rather than a button that changes nothing.
        assertNull(MarkedUnread.action(sourceUnread = true, marked = false, canClearSource = false))
        assertEquals(MarkedUnread.Action.MARK_UNREAD, MarkedUnread.action(sourceUnread = false, marked = false, canClearSource = false))
        assertEquals("Mark as unread", MarkedUnread.Action.MARK_UNREAD.label)
    }

    @Test fun overflowForgetsTheOldestMarks() {
        val many = (1..MarkedUnread.MAX + 1).associate { "k$it" to it.toLong() }
        assertEquals(listOf("k1"), MarkedUnread.overflow(many))
        assertEquals(emptyList<String>(), MarkedUnread.overflow(mapOf("x" to 1L)))
    }
}
