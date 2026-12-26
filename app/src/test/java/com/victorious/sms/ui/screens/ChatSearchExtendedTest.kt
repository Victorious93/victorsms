package com.victorious.sms.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Search inside a Matrix room or an email conversation reuses ChatSearch (roadmap 10e). */
class ChatSearchExtendedTest {
    @Test fun emailTextUsesSubjectPlainBodyAndAttachmentNames() {
        val t = ChatSearch.mailText("Trip plans", "Meet at the pier", "<p>ignored html</p>", listOf("tickets.pdf"))
        assertTrue(t.contains("Trip plans"))
        assertTrue(t.contains("Meet at the pier"))
        assertFalse(t.contains("ignored html"))
        assertTrue(t.contains("tickets.pdf"))
    }

    @Test fun htmlOnlyEmailIsSearchedWithoutTagsOrScripts() {
        val html = "<html><style>p{color:red}</style><script>var secretword = 1</script><p>Dinner&nbsp;at <b>Caf&eacute;</b> &amp; bar</p></html>"
        val t = ChatSearch.mailText("", null, html, emptyList())
        assertFalse(t.contains("<"))
        assertFalse(t.contains("secretword"))
        assertFalse(t.contains("color:red"))
        assertTrue(t.contains("Dinner"))
        assertTrue(t.contains("bar"))
        assertEquals(listOf(0), ChatSearch.matches(listOf(t), "dinner bar"))
    }

    @Test fun blankPlainTextFallsBackToHtml() {
        val t = ChatSearch.mailText("Hello", "   ", "<div>zebra crossing</div>", emptyList())
        assertEquals(listOf(0), ChatSearch.matches(listOf(t), "zebra"))
    }

    @Test fun matchesAreNewestFirstAndStepWrapsLikeSmsSearch() {
        // Oldest first, as Matrix and email lists are held before display.
        val texts = listOf("alpha one", "beta", "alpha two", "alpha three")
        val hits = ChatSearch.matches(texts, "alpha")
        assertEquals(listOf(3, 2, 0), hits)
        assertEquals("1 of 3", ChatSearch.label("alpha", hits.size, 0))
        // Older from the newest match moves to the next older one; newer from the newest wraps to the oldest.
        assertEquals(1, ChatSearch.step(0, hits.size, 1))
        assertEquals(2, ChatSearch.step(0, hits.size, -1))
    }

    @Test fun deletedMatrixPlaceholderIsNotSearchedWhenBlanked() {
        val bodies = listOf("keep this", "", "keep that")
        assertEquals(listOf(2, 0), ChatSearch.matches(bodies, "keep"))
        assertEquals(emptyList<Int>(), ChatSearch.matches(bodies, "deleted"))
    }
}
