package com.victorious.sms.mail

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.victorious.mail.Addr
import com.victorious.mail.AttachmentData
import com.victorious.mail.Draft
import com.victorious.mail.OutState
import com.victorious.mail.OutboxItem
import com.victorious.sms.atrest.AtRest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Saved mail drafts: listing, resuming, re-saving, sending and deleting. Synthetic data only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MailDraftsTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val mailDir get() = File(ctx.filesDir, "mail")

    @Before fun setUp() = clean()
    @After fun clean() {
        ctx.deleteDatabase("victor_mail.db")
        mailDir.deleteRecursively()
        File(AtRest.keyDir(ctx), "files_key_replaced").delete()
        AtRest.resetForTests()
    }

    private val payload = ByteArray(3000) { (it % 199).toByte() }

    private fun draft(id: String, subject: String = "subject " + id, atts: Int = 1, to: String = "to@example.test") = Draft(
        id, "acct", if (to.isEmpty()) emptyList() else listOf(Addr(to)), listOf(Addr("cc@example.test")), emptyList(), subject, "body of " + id + "\nsecond line",
        (0 until atts).map { AttachmentData("file" + it + ".bin", "application/octet-stream", payload) }, "<parent@example.test>", listOf("<root@example.test>"), null,
    )

    private fun draftFiles(id: String) = File(mailDir, "drafts/" + id).listFiles()?.map { it.name }?.sorted().orEmpty()
    private fun outboxFiles(id: String) = File(mailDir, "outbox/" + id).listFiles()?.map { it.name }?.sorted().orEmpty()

    @Test fun draftsAreListedNewestFirstWithSummaries() {
        val db = MailDb(ctx)
        db.saveDraft(draft("a", atts = 2))
        Thread.sleep(5)
        db.saveDraft(draft("b", to = "", atts = 0))
        val list = db.draftSummaries()
        assertEquals(listOf("b", "a"), list.map { it.id })
        assertEquals(2, db.draftCount())
        val a = list[1]
        assertEquals(listOf("to@example.test", "cc@example.test"), a.to)
        assertEquals("subject a", a.subject)
        assertEquals(2, a.attachmentCount)
        assertEquals("body of a second line", a.snippet)
        assertNull(a.problem)
        assertTrue(list[0].to.none { it == "to@example.test" })
        db.close()
    }

    @Test fun resumingKeepsFieldsAndAttachmentsAndResavingUpdatesTheSameDraft() {
        val db = MailDb(ctx)
        db.saveDraft(draft("r1", atts = 2))
        val loaded = db.draft("r1")!!
        assertEquals("acct", loaded.accountId)
        assertEquals(listOf("cc@example.test"), loaded.cc.map { it.address })
        assertEquals("<parent@example.test>", loaded.inReplyTo)
        assertEquals(listOf("<root@example.test>"), loaded.references)
        assertEquals(2, loaded.attachments.size)
        assertArrayEquals(payload, loaded.attachments[0].bytes)
        db.saveDraft(loaded.copy(subject = "edited", attachments = loaded.attachments.take(1)))
        assertEquals(1, db.draftCount())
        assertEquals("edited", db.draft("r1")!!.subject)
        assertEquals(listOf("0.bin"), draftFiles("r1"))
        assertNull(db.draft("missing"))
        db.close()
    }

    @Test fun sendingAResumedDraftCopiesAttachmentsToTheOutboxThenRemovesTheDraft() {
        val db = MailDb(ctx)
        db.saveDraft(draft("s1", atts = 2))
        val loaded = db.draft("s1")!!
        // what the composer does on Send: enqueue (writes the outbox copies), then delete the draft
        db.SqlOutboxStore().put(OutboxItem(loaded, OutState.QUEUED, null, 0, 1L))
        db.deleteDraft("s1")
        assertEquals(0, db.draftCount())
        assertTrue(draftFiles("s1").isEmpty())
        assertEquals(listOf("0.bin", "1.bin"), outboxFiles("s1"))
        val item = db.SqlOutboxStore().get("s1")!!
        assertEquals(2, item.draft.attachments.size)
        assertArrayEquals(payload, item.draft.attachments[1].bytes)
        db.close()
    }

    @Test fun deletingADraftRemovesTheRowAndItsEncryptedFiles() {
        val db = MailDb(ctx)
        db.saveDraft(draft("d1", atts = 2))
        db.saveDraft(draft("d2"))
        db.deleteDraft("d1")
        assertEquals(listOf("d2"), db.draftSummaries().map { it.id })
        assertFalse(File(mailDir, "drafts/d1").exists())
        assertEquals(listOf("0.bin"), draftFiles("d2"))
        db.close()
    }

    @Test fun anUnreadableOrMissingAttachmentIsListedWithAProblemAndDoesNotCrash() {
        val db = MailDb(ctx)
        db.saveDraft(draft("u1", atts = 1))
        db.saveDraft(draft("ok", atts = 1))
        assertTrue(File(mailDir, "drafts/u1/0.bin").delete())
        val list = db.draftSummaries()
        assertEquals(2, list.size)
        assertNotNull(list.first { it.id == "u1" }.problem)
        assertNull(list.first { it.id == "ok" }.problem)
        assertNotNull(db.draftProblem("u1"))
        var threw = false
        try { db.draft("u1") } catch (e: MailAttachmentUnreadableException) { threw = true }
        assertTrue(threw)
        val partial = db.draftWithoutAttachments("u1")!!
        assertEquals("subject u1", partial.subject)
        assertTrue(partial.attachments.isEmpty())
        db.close()
    }
}
