package com.victorious.sms.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchivedChatsTest {
    @Test fun archivedUntilANewerMessageArrives() {
        val archived = mapOf("sms:1" to 1_000L)
        assertTrue(ArchivedChats.isArchived(archived, "sms:1", 1_000L))
        assertTrue(ArchivedChats.isArchived(archived, "sms:1", 900L))
        assertFalse(ArchivedChats.isArchived(archived, "sms:1", 1_001L))
        assertFalse(ArchivedChats.isArchived(archived, "sms:2", 0L))
    }

    @Test fun returnedListsOnlyChatsWithNewerMessages() {
        val archived = mapOf("a" to 10L, "b" to 20L, "c" to 30L)
        assertEquals(listOf("a", "c"), ArchivedChats.returned(archived, mapOf("a" to 11L, "b" to 20L, "c" to 99L)))
        // A chat that is not loaded right now (for example a signed-out Matrix account) keeps its mark.
        assertEquals(emptyList<String>(), ArchivedChats.returned(archived, emptyMap()))
    }

    @Test fun overflowForgetsTheOldestFirst() {
        val many = (1..ArchivedChats.MAX + 2).associate { "k$it" to it.toLong() }
        assertEquals(listOf("k1", "k2"), ArchivedChats.overflow(many))
        assertEquals(emptyList<String>(), ArchivedChats.overflow(mapOf("x" to 1L)))
    }
}
