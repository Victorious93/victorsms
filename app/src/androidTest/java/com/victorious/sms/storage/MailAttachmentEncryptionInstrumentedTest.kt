package com.victorious.sms.storage

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.victorious.mail.Addr
import com.victorious.mail.AttachmentData
import com.victorious.mail.Draft
import com.victorious.mail.OutState
import com.victorious.mail.OutboxItem
import com.victorious.sms.atrest.AtRest
import com.victorious.sms.atrest.FileCipher
import com.victorious.sms.atrest.KeystoreKeyWrapper
import com.victorious.sms.mail.MailAttachmentFiles
import com.victorious.sms.mail.MailDb
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyStore

/**
 * Emulator or device: real Android Keystore AES-GCM on draft and outbox mail attachment files.
 * Uses its own Keystore alias; the files it creates are removed afterwards. Synthetic data only.
 */
@RunWith(AndroidJUnit4::class)
class MailAttachmentEncryptionInstrumentedTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val alias = "victorsms_mail_attachment_test"
    private val mailDir get() = File(ctx.filesDir, "mail")
    private val quarantine get() = File(AtRest.keyDir(ctx), MailAttachmentFiles.QUARANTINE_DIR)
    private val replacedMarker get() = File(AtRest.keyDir(ctx), "files_key_replaced")

    @Before fun setUp() { clean(); AtRest.wrapperOverride = KeystoreKeyWrapper(alias) }

    @After fun tearDown() { clean(); deleteAlias() }

    private fun deleteAlias() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)

    private fun clean() {
        ctx.deleteDatabase("victor_mail.db"); ctx.deleteDatabase("victor_mail-encrypted.db")
        mailDir.deleteRecursively(); quarantine.deleteRecursively(); replacedMarker.delete()
        File(AtRest.keyDir(ctx), AtRest.FILES_KEY_FILE).delete()
        AtRest.resetForTests()
    }

    private val payload = "synthetic lantern attachment content ".repeat(200).toByteArray()

    private fun draft(id: String) = Draft(
        id, "acct", listOf(Addr("to@example.test")), emptyList(), emptyList(), "synthetic subject", "synthetic body",
        listOf(AttachmentData("lantern-report.pdf", "application/pdf", payload)), null, emptyList(), null,
    )

    private fun file(kind: String, id: String) = File(mailDir, kind + "/" + id + "/0.bin")

    private fun makeLegacyPlaintext(kind: String, id: String) {
        val f = file(kind, id)
        f.writeBytes(AtRest.protectedFiles(ctx).readBytes(f, MailAttachmentFiles.PURPOSE)!!)
        assertFalse(FileCipher.isEncrypted(f.readBytes()))
    }

    private fun assertCiphertext(f: File) {
        val raw = f.readBytes()
        assertTrue(FileCipher.isEncrypted(raw))
        val s = raw.toString(Charsets.ISO_8859_1)
        assertFalse(s.contains("lantern") || s.contains("report"))
    }

    @Test fun draftAndOutboxAttachmentFilesAreRealCiphertextOnDiskAndReadBackExactly() {
        val db = MailDb(ctx)
        db.saveDraft(draft("d1"))
        db.SqlOutboxStore().put(OutboxItem(draft("o1"), OutState.QUEUED, null, 0, 1L))
        assertCiphertext(file("drafts", "d1"))
        assertCiphertext(file("outbox", "o1"))
        assertArrayEquals(payload, db.drafts().single().attachments.single().bytes)
        assertArrayEquals(payload, db.SqlOutboxStore().get("o1")!!.draft.attachments.single().bytes)
        db.close()
    }

    @Test fun legacyPlaintextAttachmentsAreMigratedWithTheirContentAndReplacedOnlyAfterAVerifiedWrite() {
        val db = MailDb(ctx)
        db.saveDraft(draft("d2"))
        db.SqlOutboxStore().put(OutboxItem(draft("o2"), OutState.QUEUED, null, 0, 1L))
        makeLegacyPlaintext("drafts", "d2"); makeLegacyPlaintext("outbox", "o2")
        assertEquals(2, MailAttachmentFiles(ctx).protectLegacy())
        assertCiphertext(file("drafts", "d2"))
        assertCiphertext(file("outbox", "o2"))
        assertArrayEquals(payload, db.drafts().single().attachments.single().bytes)
        assertArrayEquals(payload, db.SqlOutboxStore().get("o2")!!.draft.attachments.single().bytes)
        db.close()
    }

    @Test fun aLostKeystoreKeySetsTheUnreadableAttachmentAsideInsteadOfDeletingIt() {
        val db = MailDb(ctx)
        db.SqlOutboxStore().put(OutboxItem(draft("o3"), OutState.QUEUED, null, 0, 1L))
        val before = file("outbox", "o3").readBytes()
        db.close()
        // The stored files key can no longer be unwrapped (as after a Keystore reset). Only the files key is damaged:
        // deleting the Keystore alias would also lock the encrypted mail database, which has its own wrapped key.
        val keyFile = File(AtRest.keyDir(ctx), AtRest.FILES_KEY_FILE)
        val blob = keyFile.readBytes()
        blob[blob.size - 1] = (blob[blob.size - 1].toInt() xor 0x55).toByte()
        keyFile.writeBytes(blob)
        AtRest.resetForTests()
        AtRest.wrapperOverride = KeystoreKeyWrapper(alias)
        assertTrue("a new files key is made and the replacement is recorded", AtRest.files(ctx) != null)
        assertTrue(AtRest.filesKeyWasReplaced(ctx))
        val db2 = MailDb(ctx)
        val item = db2.SqlOutboxStore().get("o3")!!
        assertEquals(OutState.FAILED, item.state)
        assertFalse(file("outbox", "o3").exists())
        val kept = quarantine.listFiles().orEmpty()
        assertEquals(1, kept.size)
        assertArrayEquals(before, kept.single().readBytes())
        db2.close()
    }
}
