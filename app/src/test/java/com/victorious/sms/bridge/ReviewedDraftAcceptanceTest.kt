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
        DraftHandoff.attachStore(store, now)
        val reviewPrompts = mutableListOf<IncomingDraft>()

        fun ask(op: String, args: JSONObject, caller: CallerIdentity = identity, paired: PairedApp = approved): JSONObject {
            val outer = JSONObject().put("protocol_major", 1).put("request_id", "fleet-qa-1")
                .put("target_node_id", "victorsms").put("operation", op).put("parameters", args)
            val req = DcaFrames.parseRequest(outer.toString())
            val actualOp = req.legacy.getString("op")
            val result = when (val actor = PairingPolicy.decide(true, listOf(caller), listOf(paired), actualOp).decision) {
                is AuthDecision.Denied -> JSONObject().put("ok", false).put("error", actor.code)
                is AuthDecision.Allowed -> DraftWireReply.reply(
                    req.legacy.getString("id"), actor.caller, actualOp, req.legacy.getJSONObject("params"),
                    archive = { handle.archive }, ensureReviewLoaded = {}, clock = { now },
                    notify = { reviewPrompts += it }, audit = { _, _, _ -> },
                )
            }
            val wire = DcaFrames.response(req, result)
            assertEquals("fleet-qa-1", wire.getString("request_id"))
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
        state(ask(DraftCapability.OP_STATUS, status), "received")
        state(ask(DraftCapability.OP_FROM_ARCHIVE, draft), "received")
        assertEquals(listOf("+12025550142"), reviewPrompts.single().to)
        assertEquals("Synthetic review only", reviewPrompts.single().body)

        DraftHandoff.decline(draftId, identity.packageName)
        DraftHandoff.attachStore(store, now + 1)
        state(ask(DraftCapability.OP_STATUS, status), "declined")
        state(ask(DraftCapability.OP_FROM_ARCHIVE, draft), "declined")
        assertTrue(DraftHandoff.pending(now + 1).isEmpty())
        assertEquals(1, reviewPrompts.size)
        assertEquals(DraftState.DECLINED, DraftHandoff.approve(draftId, now + 1, identity.packageName) {
            error("Decline must never dispatch a draft")
        })
    }

    @Test fun ownerReviewRechecksPairingAndConversationBeforeAnyCarrierSubmission() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.deleteDatabase(ArchiveRuntime.DB_NAME)
        ArchiveRuntime.resetForTests()
        val handle = ArchiveRuntime.get(ctx)
        val bytes = checkNotNull(javaClass.getResourceAsStream("/fleet-no-send-sms.xml")).use { it.readBytes() }
        val imported = handle.engine.commit(ImportRequest(ImportInput("fleet-no-send-sms.xml", bytes), providerLabel = "SMS"))
        val conv = checkNotNull(handle.archive.conversation(imported.groups.single().conversation))
        val actor = CallerIdentity("ai.droidcommand.app", "AA")
        val paired = PairedApp(actor.packageName, actor.certSha256, true, setOf(OpGroup.DRAFT, OpGroup.ARCHIVE_READ))
        val registry = PairingRegistry(ctx)
        val settings = BridgeSettings(ctx)
        val now = 1_800_000_000_000L
        try {
            settings.externalControlEnabled = true
            registry.set(paired)
            handle.archive.setAssistantAccess(conv.id, true)
            DraftHandoff.attachStore(MemoryPendingStore(), now)
            val args = JSONObject().put("conversation", conv.uid).put("draftId", "revoke-before-review")
                .put("body", "Synthetic draft fixture")
            val result = DraftHandoff.deliverArchive(handle.archive, actor, args, now) { }
            assertEquals(DraftHandoff.Result.Accepted("revoke-before-review", DraftState.RECEIVED), result)
            val pending = checkNotNull(DraftHandoff.get(actor, "revoke-before-review"))
            // Empty edited body independently guarantees this test cannot reach SmsRepository.send.
            fun preflight() = DraftReview.submit(ctx, pending, accountId = null, body = "", sim = null)
            assertEquals(DraftState.FAILED to "Enter a text message first.", preflight())

            handle.archive.setAssistantAccess(conv.id, false)
            assertEquals(DraftState.DECLINED to "The saved conversation or its SMS recipient changed.", preflight())
            handle.archive.setAssistantAccess(conv.id, true)

            registry.set(paired.copy(groups = setOf(OpGroup.DRAFT)))
            assertEquals(DraftState.DECLINED to "The app's draft permission was removed.", preflight())
            registry.set(paired)
            settings.externalControlEnabled = false
            assertEquals(DraftState.DECLINED to "The app's draft permission was removed.", preflight())
        } finally {
            settings.externalControlEnabled = false
            registry.forget(paired)
            DraftHandoff.attachStore(MemoryPendingStore(), now)
        }
    }
}
