package com.victorious.sms.sms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IphoneReactionsTest {
    @Test fun readsClassicTapbacksAndTheEmojiForm() {
        assertEquals(IphoneReactions.Parsed("👍", "see you at 3", removed = false, cut = false), IphoneReactions.parse("Liked “see you at 3”"))
        assertEquals("😂", IphoneReactions.parse("Laughed at \"ok\"")?.emoji)
        assertEquals(IphoneReactions.Parsed("🔥", "new shoes", removed = false, cut = false), IphoneReactions.parse("Reacted 🔥 to “new shoes”"))
        assertEquals(IphoneReactions.Parsed("❤️", "hi", removed = true, cut = false), IphoneReactions.parse("Removed a heart from “hi”"))
        assertEquals(IphoneReactions.Parsed("🔥", "a long message that was", removed = true, cut = true), IphoneReactions.parse("Removed 🔥 from “a long message that was…”"))
    }

    @Test fun ordinaryTextsAreNotReactions() {
        assertNull(IphoneReactions.parse("Liked it a lot"))
        assertNull(IphoneReactions.parse("Liked “”"))
        assertNull(IphoneReactions.parse("Reacted strongly to “that”"))
        assertNull(IphoneReactions.parse("Removed the trash from “garage”"))
        assertNull(IphoneReactions.parse("I Loved “the film”"))
    }

    @Test fun aReactionLandsOnTheNewestMatchingEarlierText() {
        val msgs = listOf(
            IphoneReactions.Msg(1, "see you at 3", 10, incoming = false),
            IphoneReactions.Msg(2, "see you at 3", 20, incoming = false),
            IphoneReactions.Msg(3, "Liked “see you at 3”", 30, incoming = true),
            IphoneReactions.Msg(4, "Reacted 🎉 to “see you…”", 40, incoming = true),
        )
        val r = IphoneReactions.apply(msgs)
        assertEquals(setOf(3L, 4L), r.hidden)
        assertEquals(mapOf(2L to listOf("👍", "🎉")), r.reactions)
    }

    @Test fun unmatchedOrOwnReactionTextsStayAsTexts() {
        val msgs = listOf(
            IphoneReactions.Msg(1, "hello", 10, incoming = true),
            IphoneReactions.Msg(2, "Loved “something else”", 20, incoming = true),
            IphoneReactions.Msg(3, "Liked “hello”", 30, incoming = false),
        )
        val r = IphoneReactions.apply(msgs)
        assertTrue(r.hidden.isEmpty())
        assertTrue(r.reactions.isEmpty())
    }

    @Test fun aRemovalTakesTheEmojiBack() {
        val msgs = listOf(
            IphoneReactions.Msg(1, "dinner?", 10, incoming = false),
            IphoneReactions.Msg(2, "Loved “dinner?”", 20, incoming = true),
            IphoneReactions.Msg(3, "Removed a heart from “dinner?”", 30, incoming = true),
        )
        val r = IphoneReactions.apply(msgs)
        assertEquals(setOf(2L, 3L), r.hidden)
        assertTrue(r.reactions.isEmpty())
    }
}
