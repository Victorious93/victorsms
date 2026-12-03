package com.victorious.sms.bridge

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Victorious Framework: remote-action audit log. JVM only; the Keystore-backed store is not exercised here. */
class AuditLogTest {
    private val t0 = 1_800_000_000_000L

    @After fun reset() = AuditTrail.attach(null)

    @Test fun recentIsNewestFirstAndCarriesEveryField() {
        val log = AuditLog(MemoryPendingStore())
        log.record(t0, "com.victorious.droid", "sms.send", "requested")
        log.record(t0 + 5, "com.victorious.droid", "sms.send", "approved_sent")
        val rows = log.recent()
        assertEquals(listOf("approved_sent", "requested"), rows.map { it.outcome })
        assertEquals(t0 + 5, rows[0].atMs)
        assertEquals("com.victorious.droid", rows[0].source)
        assertEquals("sms.send", rows[0].op)
        assertEquals(1, rows[0].count)
    }

    @Test fun identicalConsecutiveEventsMergeIntoOneCountedLine() {
        val disk = MemoryPendingStore()
        val log = AuditLog(disk)
        repeat(5) { log.record(t0 + it, "phone:Pixel", "relay.call.place", "rejected_replayed_nonce") }
        val rows = log.recent()
        assertEquals(1, rows.size)
        assertEquals(5, rows[0].count)
        assertEquals(t0 + 4, rows[0].atMs)
        assertEquals(1, disk.map.size)
    }

    @Test fun aDifferentEventBreaksTheMerge() {
        val log = AuditLog(MemoryPendingStore())
        log.record(t0, "a", "sms.send", "requested")
        log.record(t0 + 1, "b", "sms.send", "requested")
        log.record(t0 + 2, "a", "sms.send", "requested")
        assertEquals(3, log.recent().size)
    }

    @Test fun aRepeatingPeerCannotPushOutOlderHistory() {
        val log = AuditLog(MemoryPendingStore(), maxEntries = 3)
        log.record(t0, "app", "sms.send", "denied")
        repeat(1_000) { log.record(t0 + it, "spammer", "sms.send", "rejected_invalid_parameters") }
        assertEquals(listOf("rejected_invalid_parameters", "denied"), log.recent().map { it.outcome })
    }

    @Test fun logIsBoundedAndOldestIsRemovedFromTheStore() {
        val disk = MemoryPendingStore()
        val log = AuditLog(disk, maxEntries = 3)
        for (i in 0 until 5) log.record(t0 + i, "app", "sms.send", "outcome_$i")
        assertEquals(listOf("outcome_4", "outcome_3", "outcome_2"), log.recent().map { it.outcome })
        assertEquals(3, disk.map.size)
    }

    @Test fun survivesRestartAndKeepsOrderingAfterwards() {
        val disk = MemoryPendingStore()
        val first = AuditLog(disk)
        first.record(t0, "app", "sms.send", "requested")
        first.record(t0 + 1, "app", "sms.send", "denied")
        val second = AuditLog(disk)
        assertEquals(listOf("denied", "requested"), second.recent().map { it.outcome })
        // A clock that moved backwards must not reorder history: ordering follows arrival, not the timestamp.
        second.record(t0 - 10_000, "app", "sms.send", "approved_sent")
        assertEquals(listOf("approved_sent", "denied", "requested"), second.recent().map { it.outcome })
        assertEquals(listOf("approved_sent", "denied", "requested"), AuditLog(disk).recent().map { it.outcome })
    }

    @Test fun mergedCountSurvivesRestart() {
        val disk = MemoryPendingStore()
        val log = AuditLog(disk)
        repeat(3) { log.record(t0 + it, "app", "sms.send", "requested") }
        assertEquals(3, AuditLog(disk).recent().single().count)
    }

    @Test fun corruptRecordsAreDroppedOnLoad() {
        val disk = MemoryPendingStore()
        disk.put("000000000000", """{"atMs":1,"source":"a","op":"o","outcome":"x"}""")
        disk.put("000000000001", "not json")
        disk.put("not-a-sequence", """{"atMs":1,"source":"a","op":"o","outcome":"x"}""")
        disk.put("000000000002", """{"atMs":1}""")
        val log = AuditLog(disk)
        assertEquals(1, log.recent().size)
        assertEquals(setOf("000000000000"), disk.map.keys)
        log.record(t0, "a", "o", "y")
        assertEquals(listOf("y", "x"), log.recent().map { it.outcome })
    }

    @Test fun fieldsAreSingleLineAndBounded() {
        val log = AuditLog(MemoryPendingStore())
        log.record(t0, "evil\nname\u0000" + "x".repeat(500), "sms.send", "requested\r\nforged line")
        val row = log.recent().single()
        assertFalse(row.source.any { it.isISOControl() })
        assertFalse(row.outcome.any { it.isISOControl() })
        assertTrue(row.source.length <= AuditLog.MAX_FIELD)
    }

    @Test fun clearRemovesEverythingFromMemoryAndStore() {
        val disk = MemoryPendingStore()
        val log = AuditLog(disk)
        log.record(t0, "app", "sms.send", "requested")
        log.clear()
        assertTrue(log.recent().isEmpty())
        assertTrue(disk.map.isEmpty())
        log.record(t0 + 1, "app", "sms.send", "denied")
        assertEquals(1, log.recent().size)
    }

    @Test fun trailIsANoOpUntilAttachedAndNeverThrows() {
        AuditTrail.record("app", "sms.send", "requested", t0)
        val log = AuditLog(MemoryPendingStore())
        AuditTrail.attach(log)
        AuditTrail.record("app", "sms.send", "requested", t0)
        assertEquals(1, log.recent().size)
    }

    @Test fun aFailingStoreNeverBreaksTheAction() {
        val broken = object : PendingStore {
            override fun loadAll(): Map<String, String> = emptyMap()
            override fun put(id: String, json: String) = throw IllegalStateException("disk full")
            override fun remove(id: String) {}
        }
        AuditTrail.attach(AuditLog(broken))
        AuditTrail.record("app", "sms.send", "requested", t0) // must not throw
    }
}
