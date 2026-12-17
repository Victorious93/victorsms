package com.victorious.sms.matrix

import org.junit.Assert.assertEquals
import org.junit.Test

class ReactionsTest {
    @Test fun chipsCountDistinctSendersAndSortByUse() {
        val chips = Reactions.chips(
            listOf("👍" to listOf("@a:x", "@me:x"), "😂" to listOf("@a:x", "@b:x", "@c:x"), "❤️" to listOf("@b:x", "@b:x")),
            me = "@me:x",
        )
        assertEquals(
            listOf(ReactionChip("😂", 3, false), ReactionChip("👍", 2, true), ReactionChip("❤️", 1, false)),
            chips,
        )
    }

    @Test fun chipsDropEmptyKeysAndSendersAndKeepTieOrder() {
        val chips = Reactions.chips(
            listOf("" to listOf("@a:x"), "🙏" to emptyList(), "😮" to listOf("@a:x"), "😢" to listOf("@b:x")),
            me = "@me:x",
        )
        assertEquals(listOf("😮", "😢"), chips.map { it.key })
    }

    @Test fun replyFallbackIsRemoved() {
        val body = "> <@alice:example.org> Are we still on for Friday?\n> second line\n\nYes, 7pm works."
        assertEquals("Yes, 7pm works.", Reactions.stripReplyFallback(body))
    }

    @Test fun bodiesWithoutAFallbackStayAsTheyAre() {
        assertEquals("plain text", Reactions.stripReplyFallback("plain text"))
        assertEquals("> only a quote", Reactions.stripReplyFallback("> only a quote"))
        assertEquals("a\n> not at the top", Reactions.stripReplyFallback("a\n> not at the top"))
    }

    @Test fun quoteIsOneShortLine() {
        assertEquals("one two three", Reactions.quote("  one\n two\tthree "))
        val long = "x".repeat(200)
        val q = Reactions.quote(long)
        assertEquals(Reactions.QUOTE_CHARS, q.length)
        assertEquals('…', q.last())
    }
}
