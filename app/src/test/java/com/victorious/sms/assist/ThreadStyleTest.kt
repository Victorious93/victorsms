package com.victorious.sms.assist

import org.junit.Assert.*
import org.junit.Test

class ThreadStyleTest {
    private fun row(id: Int, thread: Long = 7L, profile: String = "PrivateLabel", split: String = "train",
                    reply: String = "privateword here") =
        Lesson(id.toString(), profile, thread, "group", split, "private situation", reply)

    private fun request() = Drafter.Prepared(
        PcLlm.Destination("https://example.invalid", "model"),
        listOf(ChatMsg("system", "original"), ChatMsg("user", "filtered transcript")), null, 0,
    )

    @Test fun excludesOtherThreadsProfilesAndExamRows() {
        val rows = listOf(row(1), row(2, thread = 8), row(3, profile = "Other"), row(4, split = "exam"))
        assertTrue(threadStyles(7, rows).isEmpty())
        assertTrue(threadStyles(0, listOf(row(1), row(2))).isEmpty())
        assertTrue(threadStyles(7, listOf(row(1), row(2, reply = "PIN 1234"))).isEmpty())
        assertTrue(threadStyles(7, listOf(row(1), row(2), row(3, split = "exam"))).isEmpty())
    }

    @Test fun summaryUsesFixedPhrasesAndLeavesTheTranscriptAlone() {
        val styles = threadStyles(7, listOf(row(1), row(2, reply = "another example")))
        val p = request()
        assertSame(p, p.withThreadStyle(null, styles))
        val result = p.withThreadStyle(styles.single(), styles)
        assertEquals("original\nStyle for this reply: Prefer brief replies. Prefer lowercase for casual wording. Usually skip the final period.",
            result.messages.first().content)
        assertEquals(p.messages.last(), result.messages.last())
        assertEquals(p.destination, result.destination)
        assertEquals("original", p.messages.first().content)
    }

    @Test fun deletionInvalidatesTheReviewEvenWhenGuidanceStillMatches() {
        val rows = listOf(row(1), row(2), row(3))
        val selected = threadStyles(7, rows).single()
        val after = threadStyles(7, rows.drop(1))
        assertEquals(selected.guidance, after.single().guidance)
        assertTrue(runCatching { request().withThreadStyle(selected, after) }.exceptionOrNull() is IllegalStateException)
    }

    @Test fun usesOnlyLastTwentyAndKeepsProfilesSeparate() {
        val rows = (1..25).map { row(it) } + listOf(row(26, profile = "B", reply = "Great!"), row(27, profile = "B", reply = "Wow!"))
        val styles = threadStyles(7, rows)
        assertEquals((6..25).map { it.toString() }, styles.first().sources)
        assertEquals("Prefer brief replies. Use exclamation marks when appropriate.", styles.last().guidance)
    }
}
