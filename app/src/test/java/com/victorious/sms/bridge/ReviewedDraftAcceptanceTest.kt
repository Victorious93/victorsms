package com.victorious.sms.bridge

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.victorious.comms.ImportInput
import com.victorious.comms.ImportRequest
import com.victorious.sms.archive.ArchiveRuntime
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * One DroidCommand-style frame through the real pairing policy, archive/review repository and
 * RPC response handler on test SQLite. Does not bind a second app, spoof a Binder UID or use a carrier.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReviewedDraftAcceptanceTest {
    @Test fun anUnexpectedOperationDoesNotLoadOrEnqueueDrafts() {
        val draftLike = JSONObject().put("draftId", "must-not-stage").put("channel", "sms")
            .put("to", org.json.JSONArray(listOf("+12025550142"))).put("body", "Synthetic test only")
        val result = DraftWireReply.reply(
            "unknown-op", CallerIdentity("ai.droidcommand.app", "AA"), "message.draft.unsupported",
            draftLike, archive = { error("Unexpected operation must not open the archive") },
            ensureReviewLoaded = { error("Unexpected operation must not load review storage") },
            clock = { error("Unexpected operation must exit before draft processing") },
            notify = { error("Unexpected operation must not create a review notification") },
            audit = { _, _, _ -> error("Unexpected operation must not be recorded as a draft") },
        )
        assertEquals("unknown-op", result.getString("id"))
        assertFalse(result.getBoolean("ok"))
        assertEquals("unsupported_operation", result.getString("error"))
    }

    @Test fun optedInPairedConversationCanStageCheckAndDeclineWithoutAnySend() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.deleteDatabase(ArchiveRuntime.DB_NAME)
        ArchiveRuntime.resetForTests()
        val handle = ArchiveRuntime.get(ctx)
        val bytes = checkNotNull(javaClass.getResourceAsStream("/fleet-no-send-sms.xml")).use { it.readBytes() }
        val imported = handle.engine.commit(ImportRequest(ImportInput("fleet-no-send-sms.xml", bytes), providerLabel = "SMS"))
        val conversation = checkNotNull(handle.archive.conversation(imported.groups.single().conversation))
        assertEquals("+12025550142", handle.archive.smsRecipient(conversation.id))

        val identity = CallerIdentity("ai.droidcommand.app", "AA")
        val approved = PairedApp(identity.packageName, identity.certSha256, true, setOf(OpGroup.DRAFT, OpGroup.ARCHIVE_READ))
        val store = MemoryPendingStore()
        val now = 1_800_000_000_000L
        var replyAt = now
        DraftHandoff.attachStore(store, now)
        val reviewPrompts = mutableListOf<IncomingDraft>()
        var requestSequence = 0

        fun ask(op: String, args: JSONObject, caller: CallerIdentity = identity, paired: PairedApp = approved): JSONObject {
            val requestId = "fleet-qa-${++requestSequence}"
            val outer = JSONObject().put("protocol_major", 1).put("request_id", requestId)
                .put("target_node_id", "victorsms").put("operation", op).put("parameters", args)
            val req = DcaFrames.parseRequest(outer.toString())
            val actualOp = req.legacy.getString("op")
            val result = when (val actor = PairingPolicy.decide(true, listOf(caller), listOf(paired), actualOp).decision) {
                is AuthDecision.Denied -> JSONObject().put("ok", false).put("error", actor.code)
                is AuthDecision.Allowed -> DraftWireReply.reply(
                    req.legacy.getString("id"), actor.caller, actualOp, req.legacy.getJSONObject("params"),
                    archive = { handle.archive }, ensureReviewLoaded = {}, clock = { replyAt },
                    notify = { reviewPrompts += it }, audit = { _, _, _ -> },
                )
            }
            val wire = DcaFrames.response(req, result)
            assertEquals(requestId, wire.getString("request_id"))
            assertEquals("victorsms", wire.getString("node_id"))
            return wire
        }

        val draftId = "fleet-no-send"
        val draft = JSONObject().put("conversation", conversation.uid).put("draftId", draftId)
            .put("body", "Synthetic review only")
        val status = JSONObject().put("draftId", draftId)
        fun failure(reply: JSONObject, code: String) {
            assertFalse(reply.getBoolean("ok"))
            assertEquals(code, reply.getJSONObject("error").getString("code"))
            assertFalse(reply.has("result"))
        }
        fun state(reply: JSONObject, expected: String) {
            assertTrue(reply.getBoolean("ok"))
            assertEquals(expected, reply.getJSONObject("result").getString("state"))
        }

        failure(ask(DraftCapability.OP_FROM_ARCHIVE, draft), "not_found")
        handle.archive.setAssistantAccess(conversation.id, true)
        failure(ask(DraftCapability.OP_FROM_ARCHIVE, draft, paired = approved.copy(groups = setOf(OpGroup.DRAFT))), "permission_denied")
        failure(ask(DraftCapability.OP_FROM_ARCHIVE, draft, caller = identity.copy(certSha256 = "BB")), "not_paired")
        failure(ask("sms.send", JSONObject()), "permission_denied")
        assertTrue(reviewPrompts.isEmpty())

        state(ask(DraftCapability.OP_FROM_ARCHIVE, draft), "received")
        val waiting = ask(DraftCapability.OP_STATUS, status)
        state(waiting, "received")
        assertFalse(waiting.getJSONObject("result").has("review_outcome"))
        state(ask(DraftCapability.OP_FROM_ARCHIVE, draft), "received")
        assertEquals(listOf("+12025550142"), reviewPrompts.single().to)
        assertEquals("Synthetic review only", reviewPrompts.single().body)

        assertTrue(DraftHandoff.decline(draftId, identity.packageName) { now })
        DraftHandoff.attachStore(store, now + 1)
        val declined = ask(DraftCapability.OP_STATUS, status)
        state(declined, "declined")
        assertEquals("owner_declined", declined.getJSONObject("result").getString("review_outcome"))

        // A new approved signing identity for the same package does not inherit old receipts.
        val replacement = identity.copy(certSha256 = "BB")
        val replacementGrant = approved.copy(certSha256 = replacement.certSha256)
        failure(ask(DraftCapability.OP_STATUS, status, paired = replacementGrant), "not_paired")
        failure(ask(DraftCapability.OP_STATUS, status, caller = replacement, paired = replacementGrant), "not_found")
        assertEquals(1, reviewPrompts.size)
        assertTrue(DraftHandoff.pending(now + 1).isEmpty())
        state(ask(DraftCapability.OP_FROM_ARCHIVE, draft), "declined")
        assertTrue(DraftHandoff.pending(now + 1).isEmpty())
        assertEquals(1, reviewPrompts.size)
        assertEquals(DraftState.DECLINED, DraftHandoff.approve(draftId, now + 1, identity.packageName) {
            error("Decline must never dispatch a draft")
        })

        val expiryId = "fleet-no-send-expiry"
        val expiring = JSONObject(draft.toString()).put("draftId", expiryId)
        val expiryStatus = JSONObject().put("draftId", expiryId)
        state(ask(DraftCapability.OP_FROM_ARCHIVE, expiring), "received")
        replyAt = reviewPrompts.last().expiresAtMs
        // A late tap on an open review is expiry, even before any status poll.
        assertFalse(DraftHandoff.decline(expiryId, identity.packageName) { replyAt })
        DraftHandoff.attachStore(store, replyAt)
        val expired = ask(DraftCapability.OP_STATUS, expiryStatus)
        state(expired, "declined")
        assertEquals("expired", expired.getJSONObject("result").getString("review_outcome"))
        assertEquals(2, reviewPrompts.size)
        assertTrue(DraftHandoff.pending(replyAt).isEmpty())
        assertEquals(DraftState.DECLINED, DraftHandoff.approve(expiryId, replyAt, identity.packageName) {
            error("Expiry must never dispatch a draft")
        })
    }
}
