package com.victorious.sms.mail

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.victorious.mail.Addr
import com.victorious.mail.AttachmentData
import com.victorious.mail.Draft
import com.victorious.mail.OutState
import com.victorious.mail.OutboxItem
import com.victorious.sms.atrest.AtRest
import com.victorious.sms.atrest.FileCipher
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Draft and outbox attachment files are encrypted at rest; older plaintext files still read and are converted. Synthetic data only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MailAttachmentFilesTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val mailDir get() = File(ctx.filesDir, "mail")
    private val quarantine get() = File(AtRest.keyDir(ctx), MailAttachmentFiles.QUARANTINE_DIR)
    private val replacedMarker get() = File(AtRest.keyDir(ctx), "files_key_replaced")

    @Before fun setUp() = clean()
    @After fun clean() {
        ctx.deleteDatabase("victor_mail.db")
        mailDir.deleteRecursively(); quarantine.deleteRecursively(); replacedMarker.delete()
        File(AtRest.keyDir(ctx), AtRest.FILES_KEY_FILE).delete()
        AtRest.resetForTests()
    }

    private val payload = ByteArray(5000) { (it * 7 % 251).toByte() }

    private fun draft(id: String, bytes: ByteArray = payload) = Draft(
        id, "acct", listOf(Addr("to@example.test")), emptyList(), emptyList(), "synthetic subject", "synthetic body",
        listOf(AttachmentData("report.pdf", "application/pdf", bytes)), null, emptyList(), null,
    )

    private fun file(kind: String, id: String) = File(mailDir, kind + "/" + id + "/0.bin")

    /** Turns an encrypted attachment back into the plaintext an older version wrote, keeping the draft row. */
    private fun makeLegacyPlaintext(kind: String, id: String) {
        val f = file(kind, id)
        val plain = AtRest.protectedFiles(ctx).readBytes(f, MailAttachmentFiles.PURPOSE)!!
        f.writeBytes(plain)
        assertFalse(FileCipher.isEncrypted(f.readBytes()))
    }

    @Test fun savedDraftAttachmentsAreEncryptedOnDiskAndReadBackExactly() {
        val db = MailDb(ctx)
        db.saveDraft(draft("d1"))
        val raw = file("drafts", "d1").readBytes()
        assertTrue(FileCipher.isEncrypted(raw))
        assertFalse(raw.toString(Charsets.ISO_8859_1).contains("report"))
        assertArrayEquals(payload, db.drafts().single().attachments.single().bytes)
        db.close()
    }

    @Test fun outboxAttachmentsAreEncryptedAndSentFromMemory() {
        val db = MailDb(ctx)
        db.SqlOutboxStore().put(OutboxItem(draft("o1"), OutState.QUEUED, null, 0, 1L))
        assertTrue(FileCipher.isEncrypted(file("outbox", "o1").readBytes()))
        val item = db.SqlOutboxStore().get("o1")!!
        assertEquals(OutState.QUEUED, item.state)
        assertArrayEquals(payload, item.draft.attachments.single().bytes)
        db.close()
    }

    @Test fun aLegacyPlaintextAttachmentStillReadsAndIsEncryptedInPlace() {
        val db = MailDb(ctx)
        db.saveDraft(draft("d2"))
        makeLegacyPlaintext("drafts", "d2")
        val read = db.drafts().single().attachments.single().bytes
        assertArrayEquals(payload, read)
        assertTrue("converted after a verified encrypted write", FileCipher.isEncrypted(file("drafts", "d2").readBytes()))
        assertArrayEquals(payload, db.drafts().single().attachments.single().bytes)
        db.close()
    }

    @Test fun startupMigrationEncryptsLegacyFilesAndKeepsTheirContent() {
        val db = MailDb(ctx)
        db.saveDraft(draft("d3"))
        db.SqlOutboxStore().put(OutboxItem(draft("o3"), OutState.QUEUED, null, 0, 1L))
        makeLegacyPlaintext("drafts", "d3"); makeLegacyPlaintext("outbox", "o3")
        assertEquals(2, MailAttachmentFiles(ctx).protectLegacy())
        assertEquals(0, MailAttachmentFiles(ctx).protectLegacy())
        assertTrue(FileCipher.isEncrypted(file("drafts", "d3").readBytes()))
        assertTrue(FileCipher.isEncrypted(file("outbox", "o3").readBytes()))
        assertArrayEquals(payload, db.drafts().single().attachments.single().bytes)
        assertArrayEquals(payload, db.SqlOutboxStore().get("o3")!!.draft.attachments.single().bytes)
        db.close()
    }

    @Test fun attachmentsOverThePerFileLimitAreRefused() {
        val db = MailDb(ctx)
        try {
            db.saveDraft(draft("big", ByteArray(MailAttachmentFiles.MAX_FILE_BYTES + 1)))
            fail("should refuse")
        } catch (e: IllegalArgumentException) { }
        assertFalse(file("drafts", "big").exists())
        db.close()
    }

    @Test fun anUnreadableAttachmentAfterKeyLossIsSetAsideNotDeletedAndTheQueuedItemIsNotSent() {
        val db = MailDb(ctx)
        db.SqlOutboxStore().put(OutboxItem(draft("o4"), OutState.QUEUED, null, 0, 1L))
        val before = file("outbox", "o4").readBytes()
        // The key store was reset: files encrypted with the old key can no longer be read.
        File(AtRest.keyDir(ctx), AtRest.FILES_KEY_FILE).delete()
        replacedMarker.writeText("1")
        AtRest.resetForTests()
        val item = db.SqlOutboxStore().get("o4")!!
        assertEquals(OutState.FAILED, item.state)
        assertNotNull(item.detail)
        assertTrue(item.detail!!.contains("cannot be unlocked"))
        assertFalse("moved, not left in place", file("outbox", "o4").exists())
        val kept = quarantine.listFiles().orEmpty()
        assertEquals(1, kept.size)
        assertArrayEquals(before, kept.single().readBytes())
        db.close()
    }

    @Test fun anUnreadableDraftAttachmentIsReportedAndKeptAside() {
        val db = MailDb(ctx)
        db.saveDraft(draft("d5"))
        File(AtRest.keyDir(ctx), AtRest.FILES_KEY_FILE).delete()
        replacedMarker.writeText("1")
        AtRest.resetForTests()
        try { db.drafts(); fail("should report") } catch (e: MailAttachmentUnreadableException) { assertTrue(e.message!!.contains("cannot be unlocked")) }
        assertNotNull(db.draftProblem("d5"))
        assertEquals(1, quarantine.listFiles().orEmpty().size)
        db.close()
    }

    @Test fun aKeystoreThatDoesNotAnswerLeavesTheFileWhereItIs() {
        val db = MailDb(ctx)
        db.saveDraft(draft("d6"))
        val f = file("drafts", "d6")
        val before = f.readBytes()
        // Keystore unavailable is modelled by making the files key unreadable for this run without the replaced marker.
        AtRest.resetForTests()
        AtRest.wrapperOverride = DownWrapper
        try { db.drafts(); fail("should report") } catch (e: MailAttachmentUnreadableException) { assertTrue(e.message!!.contains("did not answer")) }
        assertTrue(f.exists())
        assertArrayEquals(before, f.readBytes())
        assertEquals(0, quarantine.listFiles().orEmpty().size)
        db.close()
    }

    private object DownWrapper : com.victorious.sms.atrest.KeyWrapper {
        override fun wrap(plain: ByteArray): ByteArray = throw com.victorious.sms.atrest.KeyUnavailableException("down")
        override fun unwrap(blob: ByteArray): ByteArray = throw com.victorious.sms.atrest.KeyUnavailableException("down")
    }
}
