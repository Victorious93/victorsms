package com.victorious.sms.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PinnedChatsTest {
    private data class Chat(val key: String, val date: Long)

    @Test fun pinnedChatsComeFirstNewestPinFirstThenTheRestByDate() {
        val chats = listOf(Chat("a", 5), Chat("b", 9), Chat("c", 1), Chat("d", 7))
        val ordered = PinnedChats.order(chats, { it.key }, { it.date }, mapOf("c" to 100L, "a" to 200L))
        assertEquals(listOf("a", "c", "b", "d"), ordered.map { it.key })
    }

    @Test fun withNothingPinnedTheOrderIsByDate() {
        val chats = listOf(Chat("a", 5), Chat("b", 9))
        assertEquals(listOf("b", "a"), PinnedChats.order(chats, { it.key }, { it.date }, emptyMap()).map { it.key })
    }

    @Test fun aFullListRefusesNewPinsButKeepsExistingOnes() {
        val full = (1..PinnedChats.MAX).associate { "k$it" to it.toLong() }
        assertFalse(PinnedChats.canPin(full, "new"))
        assertTrue(PinnedChats.canPin(full, "k1"))
        assertTrue(PinnedChats.canPin(full - "k1", "new"))
    }
}
