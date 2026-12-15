package com.victorious.sms.bridge

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DraftHandoffTest {
    private val dca = CallerIdentity("ai.droidcommand.app", "AA")
    private fun p(id: String = "d1", ch: String = "sms") = JSONObject().put("draftId", id).put("channel", ch).put("to", JSONArray(listOf("+15550100"))).put("body", "hi").put("origin", "victorlinux:owner")
    private fun fresh(): DraftHandoff { DraftHandoff.attachStore(MemoryPendingStore()); return DraftHandoff }

    @Test fun deliveryNeverSends() { val h = fresh(); var sent = 0; var shown = 0
        assertTrue(h.deliver(dca, p("a"), 1000) { shown++ } is DraftHandoff.Result.Accepted); assertEquals(1, shown); assertEquals(0, sent)
        assertEquals(DraftState.RECEIVED, h.status(dca, "a", 1000)) }

    @Test fun retriedHandoffIsIdempotentAndNeverReShown() { val h = fresh(); var shown = 0
        h.deliver(dca, p("b"), 1000) { shown++ }; h.deliver(dca, p("b"), 2000) { shown++ }; h.deliver(dca, p("b"), 3000) { shown++ }; assertEquals(1, shown) }

    @Test fun retryCannotReplaceSmsBodyOrRecipient() {
        val h = fresh()
        var shown = 0
        val old = p("sms-retry")
        assertEquals(DraftHandoff.Result.Accepted("sms-retry", DraftState.RECEIVED), h.deliver(dca, old, 1000) { shown++ })
        val conflict = DraftHandoff.Result.Rejected("request_id_reused")
        assertEquals(conflict, h.deliver(dca, p("sms-retry").put("body", "Changed"), 1100) { shown++ })
        assertEquals(conflict, h.deliver(dca, p("sms-retry").put("to", JSONArray(listOf("+15550101"))), 1100) { shown++ })
        assertEquals(1, shown)
        assertEquals("hi", h.pending(1200).single().body)
        assertEquals(listOf("+15550100"), h.pending(1200).single().to)
    }

    @Test fun retryCannotReplaceEmailReviewFields() {
        val h = fresh()
        fun email() = p("email-retry", "email").put("to", JSONArray(listOf("review@example.invalid")))
        h.deliver(dca, email(), 1000) { }
        for ((field, value) in listOf("cc" to JSONArray(listOf("cc@example.invalid")), "subject" to "Changed", "accountHint" to "another")) {
            assertEquals(DraftHandoff.Result.Rejected("request_id_reused"), h.deliver(dca, email().put(field, value), 1100) {
                fail("A changed draft must not re-notify")
            })
        }
    }

    @Test fun exactRetryReturnsExpiredStateWithoutExtendingReview() {
        val h = fresh()
        h.deliver(dca, p("expired-retry").put("expiresMs", 1100), 1000) { }
        assertEquals(
            DraftHandoff.Result.Accepted("expired-retry", DraftState.DECLINED),
            h.deliver(dca, p("expired-retry").put("expiresMs", 5000), 1200) { fail("Must not re-notify") },
        )
        assertTrue(h.pending(1200).isEmpty())
    }

    @Test fun recipientArraysRejectInvalidShapesAndNonStringValues() {
        val h = fresh()
        val bad = listOf(p("shape").put("to", "+15550100"), p("number").put("to", JSONArray().put(42)),
            p("cc-shape", "email").put("cc", "another@example.invalid"))
        for (draft in bad) {
            assertEquals(DraftHandoff.Result.Rejected("invalid_parameters"), h.deliver(dca, draft, 1000) {
                fail("Malformed request must not reach review")
            })
        }
    }

    @Test fun ownerSendSubmitsAtMostOnce() { val h = fresh(); h.deliver(dca, p("c"), 1000) { }; var n = 0
        repeat(3) { h.approve("c", 1500) { n++; DraftState.SUBMITTED to null } }; assertEquals(1, n); assertEquals(DraftState.SUBMITTED, h.status(dca, "c", 1500)) }

    @Test fun declineSendsNothingAndBlocksALaterApprove() { val h = fresh(); h.deliver(dca, p("d"), 1000) { }; h.decline("d") { 1200 }; var n = 0
        h.approve("d", 1500) { n++; DraftState.SUBMITTED to null }; assertEquals(0, n); assertEquals(DraftState.DECLINED, h.status(dca, "d", 1500)) }

    @Test fun declineOnAnExpiredReviewKeepsTheExpiredOutcomeAfterReload() {
        val store = MemoryPendingStore()
        val h = DraftHandoff
        h.attachStore(store, 1000)
        val id = "late-decline"
        assertEquals(DraftHandoff.Result.Accepted(id, DraftState.RECEIVED),
            h.deliver(dca, p(id).put("expiresMs", 2000), 1000) { })
        // The review is still open, and no status poll has classified it yet.
        assertFalse(h.decline(id, dca.packageName) { 2000 })
        h.attachStore(store, 2001)
        assertEquals(DraftState.DECLINED, h.status(dca, id, 2001))
        assertEquals(DraftHandoff.EXPIRED_DETAIL, h.get(dca, id)?.detail)
        assertTrue(h.pending(2001).isEmpty())
        h.approve(id, 2001) { error("An expired draft must not reach the delivery callback") }
    }

    @Test fun expiredDraftCannotBeSent() { val h = fresh(); h.deliver(dca, p("e").put("expiresMs", 2000), 1000) { }; var n = 0
        h.approve("e", 5000) { n++; DraftState.SUBMITTED to null }; assertEquals(0, n) }

    @Test fun failureIsReportedNotRetried() { val h = fresh(); h.deliver(dca, p("f"), 1000) { }; var n = 0
        assertEquals(DraftState.FAILED, h.approve("f", 1500) { n++; DraftState.FAILED to "no service" }); h.approve("f", 1600) { n++; DraftState.SUBMITTED to null }; assertEquals(1, n) }

    @Test fun invalidInputsRejected() { val h = fresh()
        for (bad in listOf(p("g").put("channel", "fax"), p("../x"), p("h").put("to", JSONArray()), p("i").put("subject", "a\nBcc: x"), p("j").put("to", JSONArray(listOf("a@b\r\nc")))))
            assertTrue(bad.toString(), h.deliver(dca, bad, 1000) { } is DraftHandoff.Result.Rejected) }

    @Test fun statusIsOnlyForTheOriginalCaller() { val h = fresh(); h.deliver(dca, p("k"), 1000) { }; assertNull(h.status(CallerIdentity("evil.app", "BB"), "k", 1000)) }

    @Test fun aDifferentSigningCertificateCannotReadOrReuseTheSameDraft() {
        val h = fresh()
        h.deliver(dca, p("k"), 1000) { }
        val differentCert = CallerIdentity(dca.packageName, "BB")
        assertNull(h.status(differentCert, "k", 1000))
        assertEquals(DraftHandoff.Result.Rejected("not_found"), h.deliver(differentCert, p("k"), 1000) { })
    }

    @Test fun anInterruptedSubmissionRecoversAsUnknownAndCannotSendAgain() {
        val store = MemoryPendingStore()
        DraftHandoff.attachStore(store)
        DraftHandoff.deliver(dca, p("crash"), 1000) { }
        val interruption = runCatching {
            DraftHandoff.approve("crash", 1100) { throw AssertionError("process interrupted") }
        }
        assertTrue(interruption.isFailure)
        DraftHandoff.attachStore(store, 1200)
        assertEquals(DraftState.UNKNOWN, DraftHandoff.status(dca, "crash", 1200))
        assertEquals(DraftState.UNKNOWN, DraftHandoff.approve("crash", 1300) {
            fail("An uncertain submission must not be sent again")
            DraftState.SUBMITTED to null
        })
    }

    @Test fun surviveProcessDeathViaStore() { val st = MemoryPendingStore(); DraftHandoff.attachStore(st); DraftHandoff.deliver(dca, p("m"), 1000) { }
        DraftHandoff.attachStore(st, 1500); assertEquals(DraftState.RECEIVED, DraftHandoff.status(dca, "m", 1500)) }

    private fun media(name: String = "photo.jpg", mime: String = "image/jpeg", bytes: ByteArray = byteArrayOf(-1, -40, -1, -39)) =
        JSONArray().put(JSONObject().put("name", name).put("mime", mime).put("data_b64", java.util.Base64.getEncoder().encodeToString(bytes)))

    @Test fun textSmsCannotSilentlyDropAttachmentsOrRecipients() {
        val h = fresh()
        for (bad in listOf(p("media").put("attachments", media()), p("cc").put("cc", JSONArray(listOf("12345"))), p("bcc").put("bcc", JSONArray(listOf("12345"))))) {
            assertTrue(h.deliver(dca, bad, 1000) { fail("Must not show invalid draft") } is DraftHandoff.Result.Rejected)
        }
        assertTrue(h.pending(1000).isEmpty())
    }

    @Test fun archiveMmsDraftIsReviewOnlyAndRequiresBoundedValidMedia() {
        val h = fresh()
        val uid = "0123456789abcdef0123456789abcdef"
        val request = p("mms", "mms").put("attachments", media()).put("body", "")
        assertTrue(h.deliver(dca, request, 1000) { fail("MMS needs a conversation") } is DraftHandoff.Result.Rejected)
        var shown = 0
        assertTrue(h.deliver(dca, request, 1000, uid) { shown++ } is DraftHandoff.Result.Accepted)
        assertEquals(1, shown)
        assertEquals("mms", h.pending(1000).single().channel)
        assertEquals(uid, h.pending(1000).single().conversation)
        assertEquals(DraftState.RECEIVED, h.status(dca, "mms", 1000))
        for ((id, attachments) in listOf(
            "empty" to JSONArray(),
            "badtype" to media(mime = "application/pdf"),
            "badbytes" to media(bytes = byteArrayOf(1, 2, 3)),
            "oversize" to media(bytes = byteArrayOf(-1, -40, -1) + ByteArray(128 * 1024)),
        )) {
            assertTrue(h.deliver(dca, p(id, "mms").put("attachments", attachments), 1000, uid) { fail("Invalid media") } is DraftHandoff.Result.Rejected)
        }
    }
}
