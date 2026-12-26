package com.victorious.sms.bridge

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.victorious.sms.assist.LessonBook
import com.victorious.sms.archive.ArchiveRuntime
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.io.File

/**
 * Roadmap "Private AI drafts and delivery evidence": message bodies and recipient details stay out of the remote-action
 * audit log (Pilot receipts), draft status receipts returned to a remote caller, and logs. Synthetic values only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PilotPrivacyAuditTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val dca = CallerIdentity("ai.droidcommand.app", "AA")
    private val body = "ZEBRA-BODY-7731 meet at the pier"
    private val phone = "+15558675309"
    private val email = "zebrarecipient@example.net"
    private val name = "Zebrafish Recipient"
    private val secrets get() = listOf(body, phone, "5558675309", email, name)

    @After fun reset() { AuditTrail.attach(null); File(ctx.noBackupFilesDir, "sms-lessons.v1").delete() }

    private fun auditText(): String = AuditTrail.recent(ctx).joinToString("\n") { it.source + " " + it.op + " " + it.outcome + " " + AuditLog.encode(it) }
    private fun logText(): String = ShadowLog.getLogs().joinToString("\n") { it.msg.orEmpty() + " " + (it.throwable?.stackTraceToString() ?: "") }
    private fun assertClean(where: String, text: String) = secrets.forEach { assertFalse(where + " leaked " + it + ": " + text, text.contains(it)) }

    @Test fun aRefusedCallerCannotWriteABodyOrRecipientIntoTheAuditLog() {
        AuditTrail.attach(AuditLog(MemoryPendingStore()))
        ShadowLog.clear()
        for (op in listOf(body, phone, email, name, "sms.send " + phone)) AuditTrail.recordRefused("com.example.stranger", op, "not_paired")
        val rows = AuditTrail.recent(ctx)
        assertTrue(rows.isNotEmpty())
        rows.forEach { assertEquals("unknown", it.op) }
        assertClean("audit", auditText())
        assertClean("logs", logText())
    }

    @Test fun aKnownRefusedOpIsStillNamed() {
        AuditTrail.attach(AuditLog(MemoryPendingStore()))
        AuditTrail.recordRefused("com.example.stranger", "sms.send", "not_paired")
        assertEquals("sms.send", AuditTrail.recent(ctx).single().op)
    }

    @Test fun draftStatusReceiptMasksRecipientAddressesFromMailServerRefusals() {
        DraftHandoff.attachStore(MemoryPendingStore())
        ShadowLog.clear()
        val p = JSONObject().put("draftId", "mail1").put("channel", "email").put("to", JSONArray(listOf(email)))
            .put("subject", name).put("body", body).put("origin", "victorlinux:owner")
        assertTrue(DraftHandoff.deliver(dca, p, 1000) { } is DraftHandoff.Result.Accepted)
        DraftHandoff.approve("mail1", 1500) { DraftState.FAILED to "550 5.1.1 <$email> recipient rejected; also $phone" }
        val reply = DraftWireReply.reply(
            "s1", dca, DraftCapability.OP_STATUS, JSONObject().put("draftId", "mail1"),
            archive = { ArchiveRuntime.get(ctx).archive }, ensureReviewLoaded = { }, clock = { 2000 },
            notify = { }, audit = { _, _, _ -> },
        )
        val text = reply.toString()
        assertTrue(text, reply.getBoolean("ok"))
        assertTrue(text, text.contains("[address hidden]"))
        assertClean("status receipt", text)
        // The owner's own stored detail is unchanged.
        assertTrue(DraftHandoff.get(dca, "mail1")!!.detail!!.contains(email))
        assertClean("logs", logText())
    }

    @Test fun smsDraftStatusReceiptCarriesNoBodyOrRecipient() {
        DraftHandoff.attachStore(MemoryPendingStore())
        val p = JSONObject().put("draftId", "sms1").put("channel", "sms").put("to", JSONArray(listOf(phone)))
            .put("body", body).put("origin", "victorlinux:owner")
        DraftHandoff.deliver(dca, p, 1000) { }
        DraftHandoff.approve("sms1", 1500) { DraftState.SUBMITTED to "Open SMS activity for carrier status." }
        val reply = DraftWireReply.reply(
            "s2", dca, DraftCapability.OP_STATUS, JSONObject().put("draftId", "sms1"),
            archive = { ArchiveRuntime.get(ctx).archive }, ensureReviewLoaded = { }, clock = { 2000 },
            notify = { }, audit = { _, _, _ -> },
        )
        assertClean("status receipt", reply.toString())
    }

    @Test fun receiptMaskingKeepsOrdinaryStatusWords() {
        assertEquals("Open SMS activity for carrier status.", ReceiptPrivacy.detail("Open SMS activity for carrier status."))
        assertEquals("MMS failed (Android result 5)", ReceiptPrivacy.detail("MMS failed (Android result 5)"))
        assertEquals("recipient refused: [address hidden]", ReceiptPrivacy.detail("recipient refused: " + email))
    }

    @Test fun teachModeLessonsStayInTheirOwnEncryptedStoreAndOutOfTheAuditLog() {
        AuditTrail.attach(AuditLog(MemoryPendingStore()))
        ShadowLog.clear()
        val book = LessonBook(ctx)
        book.add("Practice", 7, "train", "Are we still on for later?", "Yes, see you then")
        val exported = book.export("Practice", book.read()).toString(Charsets.UTF_8)
        assertTrue(exported.contains("see you then")) // Teach Mode export is the owner's own decision.
        assertFalse(exported.contains("\"thread\""))
        assertClean("audit", auditText())
        assertClean("logs", logText())
        val raw = File(ctx.noBackupFilesDir, "sms-lessons.v1").readBytes().toString(Charsets.ISO_8859_1)
        assertFalse(raw.contains("see you then"))
    }
}
