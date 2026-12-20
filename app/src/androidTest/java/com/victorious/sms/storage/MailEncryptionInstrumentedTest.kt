package com.victorious.sms.storage

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.victorious.mail.MailMessage
import com.victorious.mail.SyncState
import com.victorious.sms.archive.ArchiveRuntime
import com.victorious.sms.archive.SqlCipherEngine
import com.victorious.sms.atrest.AtRest
import com.victorious.sms.atrest.KeystoreKeyWrapper
import com.victorious.sms.mail.MailDb
import com.victorious.sms.mail.MailStore
import com.victorious.sms.mail.PlatformMailSql
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyStore

/**
 * Emulator or device: the real SQLCipher library and the real Android Keystore on the mail cache.
 * Uses its own Keystore alias; the mail files it creates are removed afterwards. Synthetic mail only.
 */
@RunWith(AndroidJUnit4::class)
class MailEncryptionInstrumentedTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val alias = "victorsms_mail_encrypt_test"

    private val plain get() = ctx.getDatabasePath(MailStore.PLAIN_NAME)
    private val enc get() = ctx.getDatabasePath(MailStore.ENCRYPTED_NAME)
    private val keyFile get() = File(AtRest.keyDir(ctx), MailStore.KEY_FILE)
    private val quarantine get() = File(AtRest.keyDir(ctx), "unreadable_mail")

    @Before fun setUp() { clean(); AtRest.wrapperOverride = KeystoreKeyWrapper(alias); MailStore.engineOverride = SqlCipherEngine() }

    @After fun tearDown() { clean(); deleteAlias(); AtRest.resetForTests() }

    private fun deleteAlias() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)

    private fun clean() {
        listOf(MailStore.PLAIN_NAME, MailStore.ENCRYPTED_NAME, MailStore.ENCRYPTED_NAME + ".tmp").forEach { ctx.deleteDatabase(it) }
        keyFile.delete(); quarantine.deleteRecursively()
        File(AtRest.keyDir(ctx), "mail_unreadable_kept").delete()
        MailStore.resetForTests(); AtRest.resetForTests()
    }

    private fun msg(uid: Long, omitted: List<String> = emptyList()) = MailMessage(
        "acct", "INBOX", uid, "<m" + uid + "@example.test>", null, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(),
        "synthetic lantern subject " + uid, 1000L + uid, "synthetic lantern body " + uid, null, emptyList(), false, omitted,
    )

    private fun seedPlain(version: Int) {
        val path = plain.also { it.parentFile?.mkdirs() }
        val old = SQLiteDatabase.openOrCreateDatabase(path, null)
        MailDb.createSchema(PlatformMailSql(old))
        for (uid in 1..3) {
            val omitted = if (version >= 2) ",\"omitted\":[\"big" + uid + ".bin\"]" else ""
            val json = "{\"mid\":null,\"irt\":null,\"refs\":[],\"from\":[],\"rt\":[],\"to\":[],\"cc\":[],\"subject\":\"synthetic lantern old " + uid +
                "\",\"text\":\"synthetic lantern body\",\"html\":null,\"atts\":[]" + omitted + ",\"date\":" + (1000 + uid) + ",\"account\":\"acct\",\"folder\":\"INBOX\",\"uid\":" + uid + "}"
            old.execSQL("INSERT INTO messages VALUES('acct','INBOX',?,'k',?,0,?)", arrayOf<Any>(uid, 1000 + uid, json))
        }
        old.version = version
        old.close()
    }

    private fun assertCiphertext(f: File) {
        val header = f.inputStream().use { s -> ByteArray(16).also { s.read(it) } }
        assertFalse("not a plaintext SQLite header", String(header, Charsets.ISO_8859_1).startsWith("SQLite format 3"))
        val bytes = f.readBytes().toString(Charsets.ISO_8859_1)
        assertFalse(bytes.contains("lantern") || bytes.contains("big2.bin") || bytes.contains("messages"))
    }

    @Test fun aFreshMailCacheIsRealCiphertextOnDiskAndRoundTrips() {
        val db = MailDb(ctx)
        assertEquals(ArchiveRuntime.Protection.ENCRYPTED, db.status.protection)
        db.storeSync(SyncState("acct", "INBOX", 1L, 99L), listOf(msg(1, listOf("big2.bin"))), false)
        db.close()
        assertTrue(enc.exists()); assertFalse(plain.exists()); assertTrue(keyFile.exists())
        assertCiphertext(enc)
        val again = MailDb(ctx)
        assertEquals(listOf("big2.bin"), again.messages("acct").single().omittedAttachments)
        assertEquals("synthetic lantern body 1", again.messages("acct").single().text)
        again.close()
    }

    @Test fun aPlaintextV2MailCacheIsMigratedWithItsRowsAndOmittedNamesAndDeletedOnlyAfterTheEncryptedCopyOpens() {
        seedPlain(2)
        val db = MailDb(ctx)
        assertEquals(ArchiveRuntime.Protection.ENCRYPTED, db.status.protection)
        val rows = db.messages("acct")
        assertEquals(listOf("synthetic lantern old 1", "synthetic lantern old 2", "synthetic lantern old 3"), rows.map { it.subject })
        assertEquals(listOf("big2.bin"), rows[1].omittedAttachments)
        db.close()
        assertFalse(plain.exists()); assertFalse(File(plain.path + "-wal").exists())
        assertCiphertext(enc)
        val again = MailDb(ctx)
        assertEquals(3, again.messages("acct").size)
        again.close()
    }

    @Test fun aPlaintextV1MailCacheIsMigratedAndUpgradedToV2() {
        seedPlain(1)
        val db = MailDb(ctx)
        assertEquals(ArchiveRuntime.Protection.ENCRYPTED, db.status.protection)
        assertEquals(3, db.messages("acct").size)
        assertTrue(db.messages("acct").all { it.omittedAttachments.isEmpty() })
        assertEquals(2, db.readableDatabase.version)
        db.storeSync(SyncState("acct", "INBOX", 1L, 99L), listOf(msg(4, listOf("later.bin"))), false)
        assertEquals(4, db.messages("acct").size)
        db.close()
        assertFalse(plain.exists())
        assertCiphertext(enc)
    }

    @Test fun aLostKeystoreKeySetsTheUnreadableMailCacheAsideInsteadOfDeletingIt() {
        MailDb(ctx).also { it.storeSync(SyncState("acct", "INBOX", 1L, 99L), listOf(msg(1), msg(2)), false); it.close() }
        val size = enc.length()
        val before = enc.readBytes()
        deleteAlias() // the wrapping key is gone, as after a Keystore reset or a restore onto another phone
        val db = MailDb(ctx)
        assertEquals(ArchiveRuntime.Protection.ENCRYPTED, db.status.protection)
        assertTrue(db.status.keptUnreadable)
        assertEquals(0, db.messages("acct").size)
        db.close()
        val kept = quarantine.listFiles().orEmpty().filter { it.isFile && !it.name.endsWith("-wal") && !it.name.endsWith("-shm") && !it.name.endsWith("-journal") }
        assertEquals(1, kept.size)
        assertEquals(size, kept.single().length())
        assertTrue(before.contentEquals(kept.single().readBytes()))
    }
}
