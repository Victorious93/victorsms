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

    @Test fun relevantHoldsOlderMatchesOnlyAndNeverRepeatsARecentTurn() {
        val (a, c) = conv()
        a.recordLive(c, Direction.IN, "p:1", "Sam", "the invoice is due friday", Fx.BASE)
        a.recordLive(c, Direction.IN, "p:1", "Sam", "random chatter one", Fx.BASE + 1000)
        a.recordLive(c, Direction.IN, "p:1", "Sam", "random chatter two", Fx.BASE + 2000)
        a.recordLive(c, Direction.IN, "p:1", "Sam", "invoice again today", Fx.BASE + 3000)
        val ctx = ContextRetriever(a).retrieve(c, "invoice", ContextBudget(recent = 2, maxChars = 10_000))
        assertEquals(listOf("random chatter two", "invoice again today"), ctx.recent.map { it.body })
        assertEquals(listOf("the invoice is due friday"), ctx.relevant.map { it.body })
    }

    @Test fun relevantIsCappedAndReturnedOldestFirst() {
        val (a, c) = conv()
        (0 until 5).forEach { a.recordLive(c, Direction.IN, "p:1", "Sam", "ticket number $it", Fx.BASE + it * 1000L) }
        a.recordLive(c, Direction.IN, "p:1", "Sam", "unrelated latest", Fx.BASE + 9000)
        val ctx = ContextRetriever(a).retrieve(c, "ticket", ContextBudget(recent = 1, relevant = 3, maxChars = 10_000))
        assertEquals(3, ctx.relevant.size)
        assertEquals(ctx.relevant.sortedBy { it.ts }, ctx.relevant)
    }

    @Test fun examplesAreOnlyTheOwnersOutgoingMessagesNotAlreadyShown() {
        val (a, c) = conv()
        a.recordLive(c, Direction.OUT, "me", "Me", "owner old words", Fx.BASE)
        a.recordLive(c, Direction.IN, "p:1", "Sam", "incoming never an example", Fx.BASE + 1000)
        a.recordLive(c, Direction.OUT, "me", "Me", "bot words", Fx.BASE + 2000, author = Author.BOT_AUTO)
        a.recordLive(c, Direction.OUT, "me", "Me", "owner newest", Fx.BASE + 3000)
        val ctx = ContextRetriever(a).retrieve(c, "zzzz", ContextBudget(recent = 1, maxChars = 10_000))
        assertEquals(listOf("owner newest"), ctx.recent.map { it.body })
        assertEquals(listOf("owner old words"), ctx.examples.map { it.body })
    }

    @Test fun examplesGoFirstThenRelevantWhenTheBudgetShrinks() {
        val (a, c) = conv()
        a.recordLive(c, Direction.OUT, "me", "Me", "e".repeat(50), Fx.BASE)
        a.recordLive(c, Direction.IN, "p:1", "Sam", "keyword " + "r".repeat(42), Fx.BASE + 1000)
        a.recordLive(c, Direction.IN, "p:1", "Sam", "latest", Fx.BASE + 2000)
        val full = ContextRetriever(a).retrieve(c, "keyword", ContextBudget(recent = 1, maxChars = 10_000))
        assertEquals(1, full.examples.size); assertEquals(1, full.relevant.size)
        val noExamples = ContextRetriever(a).retrieve(c, "keyword", ContextBudget(recent = 1, maxChars = full.chars - 1))
        assertTrue(noExamples.truncated)
        assertTrue(noExamples.examples.isEmpty()); assertEquals(1, noExamples.relevant.size)
        val tight = ContextRetriever(a).retrieve(c, "keyword", ContextBudget(recent = 1, maxChars = "latest".length))
        assertTrue(tight.relevant.isEmpty()); assertEquals(listOf("latest"), tight.recent.map { it.body })
    }

    @Test fun anEmptyConversationGivesEmptyContext() {
        val (a, c) = conv()
        val ctx = ContextRetriever(a).retrieve(c, "anything")
        assertTrue(ctx.recent.isEmpty() && ctx.relevant.isEmpty() && ctx.examples.isEmpty() && ctx.facts.isEmpty())
        assertNull(ctx.summary); assertFalse(ctx.truncated); assertEquals(0, ctx.chars)
    }
}
