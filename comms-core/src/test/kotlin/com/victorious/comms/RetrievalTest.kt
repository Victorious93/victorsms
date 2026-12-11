package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The budget-trimming order of [ContextRetriever]: least valuable context goes first, the budget is a hard cap. */
class RetrievalTest {
    private fun conv(): Pair<Archive, Long> {
        val (a, _) = newArchive()
        return a to a.createConversation("textnow", "5550100100", "k", "Sam", false)
    }

    @Test fun nothingIsDroppedWhenTheBudgetFits() {
        val (a, c) = conv()
        a.recordLive(c, Direction.IN, "p:1", "Sam", "hello there", Fx.BASE)
        a.addFact(c, "likes tea", approved = true)
        a.setSummary(c, Fx.BASE, "short summary")
        val ctx = ContextRetriever(a).retrieve(c, "hello", ContextBudget(maxChars = 10_000))
        assertFalse(ctx.truncated)
        assertEquals(listOf("likes tea"), ctx.facts)
        assertEquals("short summary", ctx.summary)
        assertEquals(1, ctx.recent.size)
    }

    @Test fun factsAndSummaryAreDroppedBeforeRecentTurns() {
        val (a, c) = conv()
        a.recordLive(c, Direction.IN, "p:1", "Sam", "first message body", Fx.BASE)
        a.recordLive(c, Direction.IN, "p:1", "Sam", "second message body", Fx.BASE + 1000)
        a.addFact(c, "f".repeat(200), approved = true)
        a.setSummary(c, Fx.BASE, "s".repeat(200))
        val recentChars = "first message body".length + "second message body".length
        val ctx = ContextRetriever(a).retrieve(c, "zzzz", ContextBudget(maxChars = recentChars))
        assertTrue(ctx.truncated)
        assertTrue(ctx.facts.isEmpty())
        assertNull(ctx.summary)
        assertEquals(2, ctx.recent.size)
        assertTrue(ctx.chars <= recentChars)
    }

    @Test fun theOldestRecentTurnGoesNextAndTheNewestIsKept() {
        val (a, c) = conv()
        a.recordLive(c, Direction.IN, "p:1", "Sam", "a".repeat(100), Fx.BASE)
        a.recordLive(c, Direction.IN, "p:1", "Sam", "b".repeat(100), Fx.BASE + 1000)
        a.recordLive(c, Direction.IN, "p:1", "Sam", "c".repeat(100), Fx.BASE + 2000)
        val ctx = ContextRetriever(a).retrieve(c, "zzzz", ContextBudget(maxChars = 150))
        assertTrue(ctx.truncated)
        assertEquals(1, ctx.recent.size)
        assertEquals("c".repeat(100), ctx.recent[0].body)
    }

    @Test fun aSingleHugeMessageIsClippedToTheBudget() {
        val (a, c) = conv()
        a.recordLive(c, Direction.IN, "p:1", "Sam", "x".repeat(5000), Fx.BASE)
        val ctx = ContextRetriever(a).retrieve(c, "zzzz", ContextBudget(maxChars = 120))
        assertTrue(ctx.truncated)
        assertEquals(1, ctx.recent.size)
        assertEquals(120, ctx.recent[0].body.length)
        assertEquals(120, ctx.chars)
    }

    @Test fun unapprovedFactsNeverReachTheModel() {
        val (a, c) = conv()
        a.recordLive(c, Direction.IN, "p:1", "Sam", "hi", Fx.BASE)
        a.addFact(c, "approved fact", approved = true)
        a.addFact(c, "guess", approved = false)
        val ctx = ContextRetriever(a).retrieve(c, "hi", ContextBudget(maxChars = 10_000))
        assertEquals(listOf("approved fact"), ctx.facts)
    }
}
