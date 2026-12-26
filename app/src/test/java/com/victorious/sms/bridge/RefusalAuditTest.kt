package com.victorious.sms.bridge

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Victorious Framework: audit lines for callers the bridge authorizer refused. JVM only. */
class RefusalAuditTest {
    private val t0 = 1_800_000_000_000L

    @After fun reset() = AuditTrail.attach(null)

    @Test fun budgetAllowsUpToTheLimitThenRefusesWithinTheWindow() {
        val b = RefusalBudget(maxPerWindow = 3, windowMs = 1_000)
        assertTrue(b.admit(t0)); assertTrue(b.admit(t0 + 1)); assertTrue(b.admit(t0 + 2))
        assertFalse(b.admit(t0 + 3))
        assertFalse(b.admit(t0 + 999))
    }

    @Test fun budgetRefillsWhenTheWindowHasPassed() {
        val b = RefusalBudget(maxPerWindow = 1, windowMs = 1_000)
        assertTrue(b.admit(t0))
        assertFalse(b.admit(t0 + 500))
        assertTrue(b.admit(t0 + 1_000))
        assertFalse(b.admit(t0 + 1_001))
    }

    @Test fun aClockThatMovesBackwardsStartsAFreshWindow() {
        val b = RefusalBudget(maxPerWindow = 1, windowMs = 1_000)
        assertTrue(b.admit(t0))
        assertFalse(b.admit(t0 + 10))
        assertTrue(b.admit(t0 - 5_000))
    }

    @Test fun refusalOutcomeIsNamedAfterTheCode() {
        assertEquals("refused_not_paired", AuditOutcomes.refused("not_paired"))
        assertEquals("refused_unknown", AuditOutcomes.refused(""))
    }

    @Test fun aRefusedCallerIsLoggedWithItsAppOpAndCode() {
        val log = AuditLog(MemoryPendingStore())
        AuditTrail.attach(log)
        AuditTrail.recordRefused("com.example.stranger", "sms.send", "not_paired", t0)
        val row = log.recent().single()
        assertEquals("com.example.stranger", row.source)
        assertEquals("sms.send", row.op)
        assertEquals("refused_not_paired", row.outcome)
    }

    @Test fun aFloodOfDifferentRefusalsCannotPushRealHistoryOut() {
        val log = AuditLog(MemoryPendingStore(), maxEntries = 200)
        AuditTrail.attach(log)
        AuditTrail.record("com.victorious.droid", "sms.send", "approved_sent", t0)
        repeat(5_000) { AuditTrail.recordRefused("com.evil.$it", "op$it", "not_paired", t0 + it) }
        val rows = log.recent()
        assertTrue("real history survives", rows.any { it.outcome == "approved_sent" })
        // 10 admitted lines, plus one counted suppression line for everything after.
        assertEquals(1 + 10 + 1, rows.size)
        val suppressed = rows.single { it.outcome == "suppressed_over_budget" }
        assertEquals(AuditTrail.SUPPRESSED_SOURCE, suppressed.source)
        assertEquals(5_000 - 10, suppressed.count)
    }

    @Test fun anAttackerChosenOpIsCleanedAndBounded() {
        val log = AuditLog(MemoryPendingStore())
        AuditTrail.attach(log)
        AuditTrail.recordRefused("com.example.stranger", "x\n".repeat(100), "not_paired", t0)
        val op = log.recent().single().op
        // Since the privacy audit an op this node does not offer is logged as "unknown", so caller text never lands in the log.
        assertEquals("unknown", op)
    }

    @Test fun refusalsStillCoalesceWhenIdenticalAndConsecutive() {
        val log = AuditLog(MemoryPendingStore())
        AuditTrail.attach(log)
        repeat(4) { AuditTrail.recordRefused("com.example.stranger", "sms.send", "not_paired", t0 + it) }
        val row = log.recent().single()
        assertEquals(4, row.count)
    }

    @Test fun refusalsAreNoOpsBeforeTheLogIsLoaded() {
        AuditTrail.attach(null)
        AuditTrail.recordRefused("a", "b", "c", t0) // must not throw
    }
}
