package com.victorious.sms.bridge

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.victorious.comms.Direction
import com.victorious.comms.ImportInput
import com.victorious.comms.ImportRequest
import com.victorious.comms.LiveIngest
import com.victorious.comms.ParseOptions
import com.victorious.comms.SmsBackupXmlImporter
import com.victorious.sms.archive.ArchiveRuntime
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Uses Android's real Keystore and production review guards, with synthetic data and no transport call. */
@RunWith(AndroidJUnit4::class)
class ReviewedDraftConsentInstrumentedTest {
    @Test fun ownerReviewRechecksPairingAndConversationBeforeAnyCarrierSubmission() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val prefix = "review-test-" + System.nanoTime()
        val dir = File(app.cacheDir, prefix).apply { check(mkdirs()) }
        val ctx = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getDatabasePath(name: String) = File(dir, name)
            override fun getFilesDir() = dir
            override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences("$prefix-$name", mode)
            override fun deleteSharedPreferences(name: String) = app.deleteSharedPreferences("$prefix-$name")
        }
        val actor = CallerIdentity("ai.droidcommand.app", "AA")
        val paired = PairedApp(actor.packageName, actor.certSha256, true, setOf(OpGroup.DRAFT, OpGroup.ARCHIVE_READ))
        val now = 1_800_000_000_000L
        ArchiveRuntime.resetForTests()
        try {
            val handle = ArchiveRuntime.get(ctx)
            LiveIngest(handle.archive).record("+12025550142", "Synthetic fixture", now, Direction.IN)
            val conv = handle.archive.conversations().single()
            val registry = PairingRegistry(ctx)
            val settings = BridgeSettings(ctx)
            settings.externalControlEnabled = true
            registry.set(paired)
            handle.archive.setAssistantAccess(conv.id, true)
            DraftHandoff.attachStore(MemoryPendingStore(), now)
            val args = JSONObject().put("conversation", conv.uid).put("draftId", "revoke-before-review")
                .put("body", "Synthetic draft fixture")
            val result = DraftHandoff.deliverArchive(handle.archive, actor, args, now) { }
            assertEquals(DraftHandoff.Result.Accepted("revoke-before-review", DraftState.RECEIVED), result)
            val pending = checkNotNull(DraftHandoff.get(actor, "revoke-before-review"))
            // Independent fail-safe: blank edited text cannot call the carrier even if a guard regresses.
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
            DraftHandoff.attachStore(MemoryPendingStore(), now)
            ArchiveRuntime.resetForTests()
            ctx.deleteSharedPreferences("bridge_settings")
            ctx.deleteSharedPreferences("paired_apps")
            dir.deleteRecursively()
        }
    }

    @Test fun backupXmlParsesEscapesButDoesNotAllowDocumentTypes() {
        fun parse(xml: String) = SmsBackupXmlImporter().parse(
            ImportInput("fixture.xml", xml.toByteArray(Charsets.UTF_8)), ParseOptions(),
        )
        val input = """<smses><sms address="+12025550142" date="1767614400000" type="1" body="One &amp; two"/></smses>"""
        val normal = parse(input)
        assertEquals("One & two", normal.messages.single().body)
        assertTrue(normal.errors.isEmpty())
        val declared = parse("<!DOCTYPE smses>\n" + input)
        assertTrue(declared.messages.isEmpty())
        assertTrue(declared.errors.single().toString().contains("DOCTYPE is not allowed"))
    }

    @Test fun importedDraftWireReceiptConfirmsOwnerDeclineAfterEncryptedStoreReload() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val prefix = "declined-review-test-" + System.nanoTime()
        val dir = File(app.cacheDir, prefix).apply { check(mkdirs()) }
        val ctx = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getDatabasePath(name: String) = File(dir, name)
            override fun getFilesDir() = dir
            override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences("$prefix-$name", mode)
        }
        val prefsName = "handoff_drafts"
        val now = 1_800_000_000_000L
        val actor = CallerIdentity("ai.droidcommand.app", "AA")
        val draftId = "declined-imported-fixture"
        val grants = PairingRegistry(ctx)
        val settings = BridgeSettings(ctx)
        val paired = PairedApp(actor.packageName, actor.certSha256, true, setOf(OpGroup.DRAFT, OpGroup.ARCHIVE_READ))
        fun reopen() = EncryptedPendingStore(ctx, prefsName, durableWrites = true)

        ArchiveRuntime.resetForTests()
        try {
            val handle = ArchiveRuntime.get(ctx)
            // Import locally on the test device. No file picker, SIM, real messages or account.
            val xml = """
                <smses count="1">
                  <sms protocol="0" address="+12025550142" date="1767614400000" type="1" body="Synthetic fleet fixture" read="1" />
                </smses>
            """.trimIndent().toByteArray(Charsets.UTF_8)
            val request = ImportRequest(ImportInput("fleet-no-send.xml", xml), providerLabel = "SMS")
            val report = handle.engine.commit(request)
            val conversation = checkNotNull(handle.archive.conversation(report.groups.single().conversation))
            handle.archive.setAssistantAccess(conversation.id, true)
            grants.set(paired)
            settings.externalControlEnabled = true
            DraftHandoff.attachStore(reopen(), now)
            val args = JSONObject().put("conversation", conversation.uid).put("draftId", draftId)
                .put("body", "Synthetic reply for review only")
            val prompts = mutableListOf<IncomingDraft>()
            val statusArgs = JSONObject().put("draftId", draftId)
            var requestNumber = 0
            fun ask(op: String, params: JSONObject, at: Long): JSONObject {
                val requestId = "device-receipt-${++requestNumber}"
                val raw = JSONObject().put("protocol_major", 1).put("request_id", requestId)
                    .put("target_node_id", "victorsms").put("operation", op).put("parameters", params)
                val frame = DcaFrames.parseRequest(raw.toString())
                val wireOp = frame.legacy.getString("op")
                val legacy = when (val decision = PairingPolicy.decide(
                    settings.externalControlEnabled, listOf(actor), grants.all(), wireOp,
                ).decision) {
                    is AuthDecision.Denied -> JSONObject().put("ok", false).put("error", decision.code)
                    is AuthDecision.Allowed -> DraftWireReply.reply(
                        frame.legacy.getString("id"), decision.caller, wireOp, frame.legacy.getJSONObject("params"),
                        archive = { handle.archive }, ensureReviewLoaded = {}, clock = { at },
                        notify = { prompts += it }, audit = { _, _, _ -> },
                    )
                }
                return DcaFrames.response(frame, legacy).also {
                    assertEquals(requestId, it.getString("request_id"))
                    assertEquals("victorsms", it.getString("node_id"))
                }
            }
            fun result(reply: JSONObject, state: String): JSONObject {
                assertTrue(reply.getBoolean("ok"))
                return reply.getJSONObject("result").also {
                    assertEquals(draftId, it.getString("draftId"))
                    assertEquals(state, it.getString("state"))
                }
            }
            fun denied(reply: JSONObject, code: String) {
                assertFalse(reply.getBoolean("ok"))
                assertEquals(code, reply.getJSONObject("error").getString("code"))
            }
            result(ask(DraftCapability.OP_FROM_ARCHIVE, args, now), "received")
            val waiting = result(ask(DraftCapability.OP_STATUS, statusArgs, now), "received")
            assertFalse(waiting.has("review_outcome"))
            result(ask(DraftCapability.OP_FROM_ARCHIVE, args, now), "received")
            assertEquals(listOf("+12025550142"), prompts.single().to)
            assertEquals("Synthetic reply for review only", prompts.single().body)
            assertTrue(DraftHandoff.decline(draftId, actor.packageName) { now })

            // Clear the singleton's in-memory queue, then reopen durable preferences as a new store instance.
            DraftHandoff.attachStore(MemoryPendingStore(), now + 1)
            assertNull(DraftHandoff.get(actor, draftId))
            DraftHandoff.attachStore(reopen(), now + 2)
            val receipt = result(ask(DraftCapability.OP_STATUS, statusArgs, now + 2), "declined")
            assertEquals("owner_declined", receipt.getString("review_outcome"))
            result(ask(DraftCapability.OP_FROM_ARCHIVE, args, now + 3), "declined")
            assertEquals(1, prompts.size)
            assertTrue(DraftHandoff.pending(now + 3).isEmpty())
            assertEquals(DraftState.DECLINED, DraftHandoff.approve(draftId, now + 3, actor.packageName) {
                error("A declined draft must not reach the transport callback")
            })

            val next = JSONObject(args.toString()).put("draftId", "must-not-stage-after-revocation")
            handle.archive.setAssistantAccess(conversation.id, false)
            denied(ask(DraftCapability.OP_FROM_ARCHIVE, next, now + 4), "not_found")
            grants.revoke(paired)
            denied(ask(DraftCapability.OP_STATUS, statusArgs, now + 5), "not_paired")
            denied(ask(DraftCapability.OP_FROM_ARCHIVE, next, now + 5), "not_paired")
            assertEquals(1, prompts.size)
            assertTrue(DraftHandoff.pending(now + 5).isEmpty())
        } finally {
            DraftHandoff.attachStore(MemoryPendingStore(), now)
            ArchiveRuntime.resetForTests()
            app.deleteSharedPreferences("$prefix-$prefsName")
            app.deleteSharedPreferences("$prefix-bridge_settings")
            app.deleteSharedPreferences("$prefix-paired_apps")
            dir.deleteRecursively()
        }
    }
}
