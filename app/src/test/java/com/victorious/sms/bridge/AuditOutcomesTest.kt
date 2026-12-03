package com.victorious.sms.bridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Victorious Framework: the words the remote action log uses for config, draft and archive events. */
class AuditOutcomesTest {
    @Test fun draftApprovalNamesWhatHappenedToTheSend() {
        assertEquals("approved_submitted", AuditOutcomes.draftApproval(DraftState.SUBMITTED))
        assertEquals("approved_failed", AuditOutcomes.draftApproval(DraftState.FAILED))
        assertEquals("approved_unknown", AuditOutcomes.draftApproval(DraftState.UNKNOWN))
    }

    @Test fun aDraftTheAppWasNoLongerAllowedToSendIsBlockedNotApproved() =
        assertEquals("blocked_by_policy", AuditOutcomes.draftApproval(DraftState.DECLINED))

    @Test fun importDecisionsMapOneToOne() {
        assertEquals("approved", AuditOutcomes.importDecision(ImportState.APPLIED))
        assertEquals("denied", AuditOutcomes.importDecision(ImportState.DENIED))
        assertEquals("expired", AuditOutcomes.importDecision(ImportState.EXPIRED))
    }

    @Test fun anUndecidedOrUnknownImportWritesNothing() {
        assertNull(AuditOutcomes.importDecision(ImportState.PENDING))
        assertNull(AuditOutcomes.importDecision(null))
    }

    @Test fun replyOutcomes() {
        assertEquals("ok", AuditOutcomes.reply(true, null))
        assertEquals("ok", AuditOutcomes.reply(true, "ignored"))
        assertEquals("rejected_not_paired", AuditOutcomes.reply(false, "not_paired"))
        assertEquals("rejected_unknown", AuditOutcomes.reply(false, null))
        assertEquals("rejected_unknown", AuditOutcomes.reply(false, "  "))
    }

    @Test fun aChattyAssistantReadingTheArchiveIsOneCountedLine() {
        val log = AuditLog(MemoryPendingStore())
        log.record(1_000, "com.victorious.droid", "message.draft.deliver", "requested")
        repeat(500) { log.record(2_000L + it, "com.victorious.droid", "archive.read", "ok") }
        val rows = log.recent()
        assertEquals(2, rows.size)
        assertEquals(500, rows[0].count)
        assertEquals("requested", rows[1].outcome)
    }
}
