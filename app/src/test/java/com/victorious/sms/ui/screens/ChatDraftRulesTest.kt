package com.victorious.sms.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatDraftRulesTest {
    @Test fun blankRemovesAndTextReplaces() {
        val one = ChatDraftRules.put(emptyMap(), "sms:1", "see you", 10L)
        assertEquals("see you", one["sms:1"]?.text)
        val replaced = ChatDraftRules.put(one, "sms:1", "see you at 3", 20L)
        assertEquals(ChatDraft("see you at 3", 20L), replaced["sms:1"])
        assertFalse("sms:1" in ChatDraftRules.put(replaced, "sms:1", "  \n", 30L))
        // Bots have no text box to come back to.
        assertTrue(ChatDraftRules.put(emptyMap(), "bot:fleet", "hi", 1L).isEmpty())
    }

    @Test fun longDraftsAreCutAndTheOldestGoFirst() {
        val long = ChatDraftRules.put(emptyMap(), "k", "x".repeat(ChatDraftRules.MAX_CHARS + 10), 1L)
        assertEquals(ChatDraftRules.MAX_CHARS, long["k"]!!.text.length)
        var m = emptyMap<String, ChatDraft>()
        for (i in 1..ChatDraftRules.MAX + 1) m = ChatDraftRules.put(m, "k$i", "t", i.toLong())
        assertEquals(ChatDraftRules.MAX, m.size)
        assertFalse("k1" in m)
        assertTrue("k${ChatDraftRules.MAX + 1}" in m)
    }

    @Test fun previewIsOneShortLine() {
        assertEquals("hello there", ChatDraftRules.preview("  hello\n\nthere "))
        val p = ChatDraftRules.preview("word ".repeat(30))
        assertTrue(p.endsWith("…"))
        assertTrue(p.length <= ChatDraftRules.PREVIEW_CHARS)
    }
}
