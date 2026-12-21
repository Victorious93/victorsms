package com.victorious.sms.mail

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.victorious.mail.AttachmentData
import com.victorious.mail.Draft
import com.victorious.mail.MailMessage
import com.victorious.mail.OutState
import com.victorious.mail.OutboxItem
import com.victorious.mail.SyncState
import com.victorious.sms.archive.ArchiveRuntime
import com.victorious.sms.atrest.AtRest
import com.victorious.sms.atrest.FakeCipherEngine
import com.victorious.sms.atrest.FakeKeyWrapper
import com.victorious.sms.atrest.FileCipher
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Received attachments are cached encrypted so forwarding a cached email keeps them. Synthetic mail only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MailForwardAttachmentsTest {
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
        MailStore.resetForTests(); AtRest.resetForTests()
    }

    private fun bytes(n: Int, seed: Int) = ByteArray(n) { ((it + seed) % 251).toByte() }

    private fun msg(uid: Long, atts: List<AttachmentData>, omitted: List<String> = emptyList()) = MailMessage(
        "acct", "INBOX", uid, "<m" + uid + "@example.test>", null, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(),
        "synthetic subject " + uid, 1000L + uid, "synthetic body", null, atts, false, omitted,
    )

    private fun sync(db: MailDb, vararg m: MailMessage, reset: Boolean = false) = db.storeSync(SyncState("acct", "INBOX", 1L, 99L), m.toList(), reset)

    private fun dir(db: MailDb, uid: Long) = File(mailDir, "messages/" + db.messageKey("acct", "INBOX", uid))

    private val small = AttachmentData("report.pdf", "application/pdf", bytes(4000, 1))
    private val small2 = AttachmentData("photo.jpg", "image/jpeg", bytes(3000, 7))

    @Test fun receivedAttachmentsAreStoredEncryptedAndReadBackForForwarding() {
        val db = MailDb(ctx)
        sync(db, msg(1, listOf(small, small2)))
        val files = dir(db, 1).listFiles()!!.sortedBy { it.name }
        assertEquals(listOf("0.bin", "1.bin"), files.map { it.name })
        files.forEach { f ->
            val raw = f.readBytes()
            assertTrue(FileCipher.isEncrypted(raw))
            assertFalse(raw.toString(Charsets.ISO_8859_1).contains("report"))
        }
        val fa = db.forwardAttachments("acct", "INBOX", 1)
        assertTrue(fa.known)
        assertEquals(listOf("report.pdf", "photo.jpg"), fa.attachments.map { it.filename })
        assertEquals(listOf("application/pdf", "image/jpeg"), fa.attachments.map { it.mime })
        assertArrayEquals(small.bytes, fa.attachments[0].bytes)
        assertArrayEquals(small2.bytes, fa.attachments[1].bytes)
        assertTrue(fa.notCached.isEmpty() && fa.unreadable.isEmpty())
        db.close()
    }

    @Test fun forwardDraftAndOutboxKeepIndependentCopiesAfterTheOriginalMessageIsDeleted() {
        val db = MailDb(ctx)
        sync(db, msg(2, listOf(small)))
        val fwd = db.forwardAttachments("acct", "INBOX", 2).attachments
        val d = Draft("fwd1", "acct", emptyList(), emptyList(), emptyList(), "Fwd: x", "body", fwd)
        db.saveDraft(d)
        db.SqlOutboxStore().put(OutboxItem(d.copy(id = "fwd2"), OutState.QUEUED, null, 0, 1L))
        db.deleteAccount("acct")
        assertFalse(dir(db, 2).exists())
        assertArrayEquals(small.bytes, db.draft("fwd1")!!.attachments.single().bytes)
        assertArrayEquals(small.bytes, db.SqlOutboxStore().get("fwd2")!!.draft.attachments.single().bytes)
        assertEquals("report.pdf", db.draft("fwd1")!!.attachments.single().filename)
        db.close()
    }

    @Test fun attachmentsOverFiveMibAreNotCachedAndAreReportedWhileNormalOnesStillForward() {
        val db = MailDb(ctx)
        val big = AttachmentData("big.zip", "application/zip", bytes(MailAttachmentFiles.MAX_FILE_BYTES + 1, 3))
        sync(db, msg(3, listOf(small, big), omitted = listOf("huge.iso")))
        val fa = db.forwardAttachments("acct", "INBOX", 3)
        assertEquals(listOf("report.pdf"), fa.attachments.map { it.filename })
        assertEquals(listOf("big.zip"), fa.notCached)
        assertTrue(fa.unreadable.isEmpty())
        assertEquals(listOf("huge.iso"), db.messages("acct").single().omittedAttachments)
        assertFalse(File(dir(db, 3), "1.bin").exists())
        db.close()
    }

    @Test fun aMessageSyncedBeforeAttachmentCachingIsReportedAsNotCached() {
        val db = MailDb(ctx)
        sync(db, msg(4, listOf(small)))
        // simulate an older row: remove the marker written by this version
        db.writableDatabase.execSQL("UPDATE messages SET json = replace(json, '\"attcached\":true,', '') WHERE uid=4")
        val fa = db.forwardAttachments("acct", "INBOX", 4)
        assertFalse(fa.known)
        assertTrue(fa.attachments.isEmpty())
        assertEquals(listOf("report.pdf"), fa.notCached)
        db.close()
    }

    @Test fun aMissingOrUnreadableCachedAttachmentIsReportedWithoutCrashing() {
        val db = MailDb(ctx)
        sync(db, msg(5, listOf(small, small2)))
        assertTrue(File(dir(db, 5), "0.bin").delete())
        File(dir(db, 5), "1.bin").writeBytes(ByteArray(80) { 9 }) // damaged encrypted file
        val fa = db.forwardAttachments("acct", "INBOX", 5)
        assertTrue(fa.attachments.isEmpty())
        assertEquals(listOf("report.pdf", "photo.jpg"), fa.unreadable)
        db.close()
    }

    @Test fun deletingAnAccountFolderResetAndStartupSweepRemoveUnreferencedMessageAttachmentFolders() {
        val db = MailDb(ctx)
        sync(db, msg(6, listOf(small)), msg(7, listOf(small2)))
        assertTrue(dir(db, 6).exists())
        // folder reset (UIDVALIDITY change) drops the old rows and their attachment folders
        sync(db, msg(8, listOf(small)), reset = true)
        assertFalse(dir(db, 6).exists()); assertFalse(dir(db, 7).exists()); assertTrue(dir(db, 8).exists())
        // orphan folder nothing references
        val orphan = File(mailDir, "messages/orphan").apply { mkdirs() }
        File(orphan, "0.bin").writeBytes(ByteArray(4))
        val q = File(AtRest.keyDir(ctx), "unreadable_mail_attachments").apply { mkdirs() }
        File(q, "kept.bin").writeBytes(ByteArray(4))
        assertEquals(1, db.sweepOrphanAttachments())
        assertFalse(orphan.exists()); assertTrue(dir(db, 8).exists()); assertTrue(File(q, "kept.bin").exists())
        db.deleteAccount("acct")
        assertFalse(dir(db, 8).exists())
        db.close()
    }

    @Test fun startupSweepDoesNothingWhenTheMailDatabaseIsLocked() {
        MailStore.engineOverride = engine
        AtRest.wrapperOverride = wrapper
        val db = MailDb(ctx)
        sync(db, msg(9, listOf(small)))
        db.close()
        val orphan = File(mailDir, "messages/orphan").apply { mkdirs() }
        File(orphan, "0.bin").writeBytes(ByteArray(4))
        wrapper.mode = FakeKeyWrapper.Mode.DOWN
        val locked = MailDb(ctx)
        assertEquals(ArchiveRuntime.Protection.LOCKED, locked.status.protection)
        assertEquals(-1, locked.sweepOrphanAttachments())
        assertTrue(File(orphan, "0.bin").exists())
        locked.close()
    }
}
