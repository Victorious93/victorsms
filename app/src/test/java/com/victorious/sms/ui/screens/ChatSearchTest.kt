package com.victorious.sms.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatSearchTest {
    @Test fun everyWordMustAppearIgnoringCaseAndAccents() {
        val texts = listOf("Meet at the Café at 3", "cafe closed", "see you at 3", "CAFE at noon")
        assertEquals(listOf(3, 1, 0), ChatSearch.matches(texts, "cafe"))
        assertEquals(listOf(3, 0), ChatSearch.matches(texts, "café  AT"))
        assertEquals(emptyList<Int>(), ChatSearch.matches(texts, "   "))
        assertEquals(emptyList<Int>(), ChatSearch.matches(texts, "tea"))
    }

    @Test fun labelsAndStepsWrap() {
        assertNull(ChatSearch.label(" ", 0, 0))
        assertEquals("No matches", ChatSearch.label("x", 0, 0))
        assertEquals("2 of 5", ChatSearch.label("x", 5, 1))
        assertEquals(0, ChatSearch.step(4, 5, 1))
        assertEquals(4, ChatSearch.step(0, 5, -1))
        assertEquals(0, ChatSearch.step(3, 0, 1))
    }
}
