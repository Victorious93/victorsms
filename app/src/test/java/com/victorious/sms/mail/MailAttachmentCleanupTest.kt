package com.victorious.sms.mail

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.victorious.mail.Addr
import com.victorious.mail.AttachmentData
import com.victorious.mail.Draft
import com.victorious.mail.OutState
import com.victorious.mail.OutboxItem
import com.victorious.sms.archive.ArchiveRuntime
import com.victorious.sms.atrest.AtRest
import com.victorious.sms.atrest.FakeCipherEngine
import com.victorious.sms.atrest.FakeKeyWrapper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Cleanup of orphaned draft and outbox attachment files. Synthetic data only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MailAttachmentCleanupTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val mailDir get() = File(ctx.filesDir, "mail")
    private val engine = FakeCipherEngine()
    private val wrapper = FakeKeyWrapper()

    @Before fun setUp() = clean()

    @After fun clean() {
        engine.closeAll()
        listOf("victor_mail.db", MailStore.ENCRYPTED_NAME).forEach { ctx.deleteDatabase(it) }
        mailDir.deleteRecursively()
        File(AtRest.keyDir(ctx), MailStore.KEY_FILE).delete()
        File(AtRest.keyDir(ctx), "unreadable_mail_attachments").deleteRecursively()
        File(AtRest.keyDir(ctx), "unreadable_mail").deleteRecursively()
        MailStore.resetForTests(); AtRest.resetForTests()
    }

    private fun draft(id: String, n: Int) = Draft(
        id, "acct", listOf(Addr("to@example.test")), emptyList(), emptyList(), "synthetic subject", "synthetic body",
        (0 until n).map { AttachmentData("f" + it + ".bin", "application/octet-stream", ByteArray(100) { b -> (b + it).toByte() }) },
        null, emptyList(), null,
    )

    private fun dir(kind: String, id: String) = File(mailDir, kind + "/" + id)
    private fun files(kind: String, id: String) = dir(kind, id).listFiles()?.map { it.name }?.sorted().orEmpty()

    private fun item(id: String, n: Int, state: OutState, detail: String? = null) = OutboxItem(draft(id, n), state, detail, 0, 1L)

    @Test fun deletingADraftRemovesItsAttachmentFiles() {
        val db = MailDb(ctx)
        db.saveDraft(draft("d1", 2))
        assertEquals(listOf("0.bin", "1.bin"), files("drafts", "d1"))
        db.deleteDraft("d1")
        assertFalse(dir("drafts", "d1").exists())
        db.close()
    }

    @Test fun updatingADraftRemovesDroppedAttachmentsAndKeepsTheCurrentOnes() {
        val db = MailDb(ctx)
        db.saveDraft(draft("d2", 3))
        db.saveDraft(draft("d2", 1))
        assertEquals(listOf("0.bin"), files("drafts", "d2"))
        assertEquals(1, db.drafts().single().attachments.size)
        db.saveDraft(draft("d2", 0))
        assertEquals(emptyList<String>(), files("drafts", "d2"))
        assertEquals(0, db.drafts().single().attachments.size)
        db.close()
    }

    @Test fun sentOrDiscardedOutboxItemsLoseTheirAttachmentFilesWhileOthersKeepThem() {
        val db = MailDb(ctx)
        val store = db.SqlOutboxStore()
        store.put(item("q", 1, OutState.QUEUED))
        store.put(item("f", 1, OutState.FAILED, "rejected"))
        store.put(item("u", 1, OutState.UNCERTAIN))
        store.put(item("s", 1, OutState.QUEUED))
        store.put(item("x", 1, OutState.QUEUED))
        store.put(item("s", 1, OutState.SENT))
        store.put(item("x", 1, OutState.FAILED, OutboxItem.DISCARDED_DETAIL))
        assertEquals(listOf("0.bin"), files("outbox", "q"))
        assertEquals(listOf("0.bin"), files("outbox", "f"))
        assertEquals(listOf("0.bin"), files("outbox", "u"))
        assertFalse(dir("outbox", "s").exists())
        assertFalse(dir("outbox", "x").exists())
        db.close()
    }

    @Test fun startupSweepRemovesOrphansAndKeepsActiveDraftAndOutboxFiles() {
        val db = MailDb(ctx)
        db.saveDraft(draft("live", 1))
        db.SqlOutboxStore().put(item("queued", 1, OutState.QUEUED))
        db.SqlOutboxStore().put(item("failed", 1, OutState.FAILED, "rejected"))
        db.close()
        // leftovers from older versions: folders nothing references, plus a sent item's folder
        for ((k, id) in listOf("drafts" to "gone", "outbox" to "sent-old", "outbox" to "orphan")) {
            File(mailDir, k + "/" + id).mkdirs(); File(mailDir, k + "/" + id + "/0.bin").writeBytes(ByteArray(10))
        }
        val db2 = MailDb(ctx)
        assertEquals(3, db2.sweepOrphanAttachments())
        assertFalse(dir("drafts", "gone").exists())
        assertFalse(dir("outbox", "sent-old").exists())
        assertFalse(dir("outbox", "orphan").exists())
        assertEquals(listOf("0.bin"), files("drafts", "live"))
        assertEquals(listOf("0.bin"), files("outbox", "queued"))
        assertEquals(listOf("0.bin"), files("outbox", "failed"))
        assertEquals(0, db2.sweepOrphanAttachments())
        db2.close()
    }

    @Test fun startupSweepNeverTouchesQuarantinedFilesOrAnythingOutsideTheTwoMailFolders() {
        val db = MailDb(ctx)
        db.saveDraft(draft("live", 1))
        db.close()
        val q1 = File(AtRest.keyDir(ctx), "unreadable_mail_attachments").apply { mkdirs() }
        File(q1, "1-gone-0.bin").writeBytes(ByteArray(5))
        val q2 = File(AtRest.keyDir(ctx), "unreadable_mail").apply { mkdirs() }
        File(q2, "mail-unreadable.db").writeBytes(ByteArray(5))
        val other = File(mailDir, "other").apply { mkdirs() }
        File(other, "keep.bin").writeBytes(ByteArray(5))
        val db2 = MailDb(ctx)
        db2.sweepOrphanAttachments()
        assertTrue(File(q1, "1-gone-0.bin").exists())
        assertTrue(File(q2, "mail-unreadable.db").exists())
        assertTrue(File(other, "keep.bin").exists())
        // direct calls with odd ids cannot escape the folders
        val helper = MailAttachmentFiles(ctx)
        helper.removeItem("drafts", "../../unreadable_mail")
        helper.removeItem("elsewhere", "live")
        assertTrue(File(q2, "mail-unreadable.db").exists())
        assertTrue(dir("drafts", "live").exists())
        db2.close()
        other.deleteRecursively()
    }

    @Test fun startupSweepDoesNothingWhenTheMailDatabaseIsLocked() {
        MailStore.engineOverride = engine
        AtRest.wrapperOverride = wrapper
        val db = MailDb(ctx)
        assertEquals(ArchiveRuntime.Protection.ENCRYPTED, db.status.protection)
        db.saveDraft(draft("live", 1))
        db.close()
        File(mailDir, "drafts/orphan").mkdirs(); File(mailDir, "drafts/orphan/0.bin").writeBytes(ByteArray(10))
        wrapper.mode = FakeKeyWrapper.Mode.DOWN
        val locked = MailDb(ctx)
        assertEquals(ArchiveRuntime.Protection.LOCKED, locked.status.protection)
        assertEquals(-1, locked.sweepOrphanAttachments())
        assertTrue("nothing deleted while locked", File(mailDir, "drafts/orphan/0.bin").exists())
        assertTrue(File(mailDir, "drafts/live/0.bin").exists())
        locked.close()
        wrapper.mode = FakeKeyWrapper.Mode.OK
        val again = MailDb(ctx)
        assertEquals(ArchiveRuntime.Protection.ENCRYPTED, again.status.protection)
        assertEquals(1, again.sweepOrphanAttachments())
        assertFalse(dir("drafts", "orphan").exists())
        assertTrue(File(mailDir, "drafts/live/0.bin").exists())
        again.close()
    }
}
