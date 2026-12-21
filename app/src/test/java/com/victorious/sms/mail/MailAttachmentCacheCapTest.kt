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

/** Total cap for cached received attachments, and composer limits that count forwarded/resumed attachments. Synthetic mail only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MailAttachmentCacheCapTest {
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

    private fun bytes(n: Int, seed: Int) = ByteArray(n) { ((it + seed) % 251).toByte() }
    private fun att(n: Int, seed: Int) = AttachmentData("file" + seed + ".bin", "application/octet-stream", bytes(n, seed))

    private fun msg(uid: Long, atts: List<AttachmentData>) = MailMessage(
        "acct", "INBOX", uid, "<m" + uid + "@example.test>", null, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(),
        "synthetic subject " + uid, 1000L + uid, "synthetic body", null, atts, false, emptyList(),
    )

    private fun sync(db: MailDb, vararg m: MailMessage) = db.storeSync(SyncState("acct", "INBOX", 1L, 99L), m.toList(), false)
    private fun dir(db: MailDb, uid: Long) = File(mailDir, "messages/" + db.messageKey("acct", "INBOX", uid))
    private fun snapshot(d: File): Map<String, String> = d.walkTopDown().filter { it.isFile }.associate { it.relativeTo(d).path to it.readBytes().contentHashCode().toString() + ":" + it.length() }

    private val size = 20_000

    @Test fun syncingPastTheCapEvictsOldestFirstKeepsNewestReadableAndMarksEvicted() {
        val db = MailDb(ctx)
        assertEquals(50L * 1024 * 1024, db.messageCacheCapBytes)
        // Room for two cached attachments (each stored file is a little larger than its plaintext).
        db.messageCacheCapBytes = 2L * (size + 200)
        sync(db, msg(1, listOf(att(size, 1))))
        sync(db, msg(2, listOf(att(size, 2))))
        assertTrue(dir(db, 1).exists() && dir(db, 2).exists())
        sync(db, msg(3, listOf(att(size, 3))))
        assertFalse(dir(db, 1).exists())
        assertTrue(dir(db, 2).exists() && dir(db, 3).exists())
        assertTrue(File(mailDir, "messages").walkTopDown().filter { it.isFile }.sumOf { it.length() } <= db.messageCacheCapBytes)
        val f1 = db.forwardAttachments("acct", "INBOX", 1)
        assertFalse(f1.known)
        assertTrue(f1.evicted)
        assertTrue(f1.attachments.isEmpty())
        assertTrue(f1.unreadable.isEmpty())
        assertEquals(listOf("file1.bin"), f1.notCached)
        for (uid in listOf(2L, 3L)) {
            val f = db.forwardAttachments("acct", "INBOX", uid)
            assertTrue(f.known && !f.evicted)
            assertArrayEquals(att(size, uid.toInt()).bytes, f.attachments.single().bytes)
        }
        // One more pushes out message 2, the oldest still cached.
        sync(db, msg(4, listOf(att(size, 4))))
        assertFalse(dir(db, 2).exists())
        assertTrue(dir(db, 3).exists() && dir(db, 4).exists())
        assertTrue(db.forwardAttachments("acct", "INBOX", 2).evicted)
        db.close()
    }

    @Test fun evictionLeavesDraftsOutboxAndQuarantineFoldersUntouched() {
        val db = MailDb(ctx)
        val d = Draft("draftcap", "acct", emptyList(), emptyList(), emptyList(), "s", "b", listOf(att(size, 9)))
        db.saveDraft(d)
        db.SqlOutboxStore().put(OutboxItem(d.copy(id = "outcap"), OutState.QUEUED, null, 0, 1L))
        val qa = File(AtRest.keyDir(ctx), "unreadable_mail_attachments").apply { mkdirs() }
        File(qa, "kept-a.bin").writeBytes(bytes(100, 5))
        val qm = File(AtRest.keyDir(ctx), "unreadable_mail").apply { mkdirs() }
        File(qm, "kept-m.db").writeBytes(bytes(100, 6))
        val draftsBefore = snapshot(File(mailDir, "drafts"))
        val outboxBefore = snapshot(File(mailDir, "outbox"))
        assertTrue(draftsBefore.isNotEmpty() && outboxBefore.isNotEmpty())
        db.messageCacheCapBytes = 1L * (size + 200)
        sync(db, msg(1, listOf(att(size, 1))), msg(2, listOf(att(size, 2))), msg(3, listOf(att(size, 3))))
        assertFalse(dir(db, 1).exists() || dir(db, 2).exists())
        assertTrue(dir(db, 3).exists())
        assertEquals(draftsBefore, snapshot(File(mailDir, "drafts")))
        assertEquals(outboxBefore, snapshot(File(mailDir, "outbox")))
        assertArrayEquals(bytes(100, 5), File(qa, "kept-a.bin").readBytes())
        assertArrayEquals(bytes(100, 6), File(qm, "kept-m.db").readBytes())
        assertArrayEquals(att(size, 9).bytes, db.draft("draftcap")!!.attachments.single().bytes)
        db.close()
    }

    @Test fun evictionRemovesUnreferencedFoldersFirst() {
        val db = MailDb(ctx)
        sync(db, msg(1, listOf(att(size, 1))))
        val orphan = File(mailDir, "messages/orphan").apply { mkdirs() }
        File(orphan, "0.bin").writeBytes(bytes(size, 8))
        db.messageCacheCapBytes = 1L * (size + 200)
        assertEquals(1, db.enforceMessageCacheCap())
        assertFalse(orphan.exists())
        assertTrue(dir(db, 1).exists())
        assertTrue(db.forwardAttachments("acct", "INBOX", 1).known)
        db.close()
    }

    @Test fun evictionDoesNothingWhenTheMailDatabaseIsLocked() {
        MailStore.engineOverride = engine
        AtRest.wrapperOverride = wrapper
        val db = MailDb(ctx)
        sync(db, msg(1, listOf(att(size, 1))), msg(2, listOf(att(size, 2))))
        db.close()
        val before = snapshot(File(mailDir, "messages"))
        assertEquals(2, before.size)
        wrapper.mode = FakeKeyWrapper.Mode.DOWN
        val locked = MailDb(ctx)
        assertEquals(ArchiveRuntime.Protection.LOCKED, locked.status.protection)
        locked.messageCacheCapBytes = 1L
        assertEquals(-1, locked.enforceMessageCacheCap())
        assertEquals(-1, locked.sweepOrphanAttachments())
        assertEquals(before, snapshot(File(mailDir, "messages")))
        locked.close()
    }

    @Test fun composerLimitsCountForwardedOrResumedAttachments() {
        val mib = 1024 * 1024
        val fwd = List(7) { att(1000, it) }
        assertTrue(AttachmentInput.canAdd(fwd))
        assertFalse(AttachmentInput.overLimit(fwd))
        assertEquals(null, AttachmentInput.limitNotice(fwd))
        // Eight files already (for example forwarded): no more can be added, but it is not over the limit.
        val eight = List(8) { att(1000, it) }
        assertFalse(AttachmentInput.canAdd(eight))
        assertFalse(AttachmentInput.overLimit(eight))
        assertTrue(AttachmentInput.limitNotice(eight)!!.startsWith("Attachment limit reached"))
        // More than eight forwarded attachments: kept, over the limit until the owner removes some.
        val nine = List(9) { att(1000, it) }
        assertTrue(AttachmentInput.overLimit(nine))
        assertFalse(AttachmentInput.canAdd(nine))
        assertTrue(AttachmentInput.limitNotice(nine)!!.contains("Remove some"))
        // Bytes: three resumed 3 MiB attachments fill 9 MiB, still room; adding one more 3 MiB would exceed 10 MiB.
        val resumed = List(3) { att(3 * mib, it) }
        assertEquals(9L * mib, AttachmentInput.totalBytes(resumed))
        assertTrue(AttachmentInput.canAdd(resumed))
        val full = resumed + att(mib, 9)
        assertFalse(AttachmentInput.canAdd(full))
        assertFalse(AttachmentInput.overLimit(full))
        // Four forwarded 3 MiB attachments exceed 10 MiB in total: kept, over the limit.
        val big = List(4) { att(3 * mib, it) }
        assertTrue(AttachmentInput.overLimit(big))
        assertTrue(AttachmentInput.limitNotice(big)!!.contains("12.0 MiB"))
        assertTrue(AttachmentInput.canAdd(emptyList()))
    }
}
