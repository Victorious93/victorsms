package com.victorious.sms.mail

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.victorious.mail.MailMessage
import com.victorious.mail.SyncState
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

/**
 * The mail cache open path: fresh start, migration of a plaintext cache (v1 and v2), a failed migration, key loss and a
 * Keystore that does not answer. Robolectric with the cipher double (real SQLCipher runs in the emulator test). Synthetic mail only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MailStoreTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val engine = FakeCipherEngine()
    private val wrapper = FakeKeyWrapper()

    private val plain get() = ctx.getDatabasePath(MailStore.PLAIN_NAME)
    private val enc get() = ctx.getDatabasePath(MailStore.ENCRYPTED_NAME)
    private val keyFile get() = File(AtRest.keyDir(ctx), MailStore.KEY_FILE)

    @Before fun setUp() { clean(); MailStore.engineOverride = engine; AtRest.wrapperOverride = wrapper }

    @After fun clean() {
        engine.closeAll()
        listOf(MailStore.PLAIN_NAME, MailStore.ENCRYPTED_NAME, MailStore.ENCRYPTED_NAME + ".tmp").forEach { ctx.deleteDatabase(it) }
        keyFile.delete()
        File(AtRest.keyDir(ctx), "unreadable_mail").deleteRecursively()
        MailStore.resetForTests(); AtRest.resetForTests()
    }

    private fun msg(uid: Long, omitted: List<String> = emptyList()) = MailMessage(
        "acct", "INBOX", uid, "<m" + uid + "@example.test>", null, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(),
        "synthetic subject " + uid, 1000L + uid, "synthetic body " + uid, null, emptyList(), false, omitted,
    )

    private fun sync(db: MailDb, vararg m: MailMessage) = db.storeSync(SyncState("acct", "INBOX", 1L, 99L), m.toList(), false)

    /** A plaintext cache as an older version left it. [version] 1 = before the omitted-attachment names, 2 = with them. */
    private fun seedPlain(version: Int) {
        val path = plain.also { it.parentFile?.mkdirs() }
        val old = SQLiteDatabase.openOrCreateDatabase(path, null)
        MailDb.createSchema(PlatformMailSql(old))
        for (uid in 1..3) {
            val omitted = if (version >= 2) ",\"omitted\":[\"big" + uid + ".bin\"]" else ""
            val json = "{\"mid\":null,\"irt\":null,\"refs\":[],\"from\":[],\"rt\":[],\"to\":[],\"cc\":[],\"subject\":\"old " + uid +
                "\",\"text\":\"body\",\"html\":null,\"atts\":[]" + omitted + ",\"date\":" + (1000 + uid) + ",\"account\":\"acct\",\"folder\":\"INBOX\",\"uid\":" + uid + "}"
            old.execSQL("INSERT INTO messages VALUES('acct','INBOX',?,'k',?,0,?)", arrayOf<Any>(uid, 1000 + uid, json))
        }
        old.execSQL("INSERT INTO drafts VALUES('d1','acct',5,'{}')")
        old.version = version
        old.close()
    }

    @Test fun aFreshInstallStartsEncryptedAndKeepsMail() {
        val db = MailDb(ctx)
        assertEquals(ArchiveRuntime.Protection.ENCRYPTED, db.status.protection)
        sync(db, msg(1, listOf("big.bin")))
        db.close()
        assertTrue(enc.exists()); assertFalse(plain.exists()); assertTrue(keyFile.exists())
        val again = MailDb(ctx)
        assertEquals(listOf("big.bin"), again.messages("acct").single().omittedAttachments)
        again.close()
    }

    @Test fun aPlaintextV2CacheIsMigratedWithItsOmittedAttachmentNames() {
        seedPlain(2)
        val db = MailDb(ctx)
        assertEquals(ArchiveRuntime.Protection.ENCRYPTED, db.status.protection)
        val rows = db.messages("acct")
        assertEquals(listOf("old 1", "old 2", "old 3"), rows.map { it.subject })
        assertEquals(listOf("big2.bin"), rows[1].omittedAttachments)
        assertEquals(2, db.readableDatabase.version)
        db.close()
        assertFalse("plaintext is removed only after the encrypted copy opened", plain.exists())
        assertTrue(enc.exists())
    }

    @Test fun aPlaintextV1CacheIsMigratedAndUpgradedToV2() {
        seedPlain(1)
        val db = MailDb(ctx)
        assertEquals(ArchiveRuntime.Protection.ENCRYPTED, db.status.protection)
        val rows = db.messages("acct")
        assertEquals(3, rows.size)
        assertTrue(rows.all { it.omittedAttachments.isEmpty() })
        assertEquals(2, db.readableDatabase.version)
        sync(db, msg(4, listOf("later.bin")))
        assertEquals(4, db.messages("acct").size)
        db.close()
        assertFalse(plain.exists())
    }

    @Test fun aFailedMigrationKeepsThePlaintextCacheUsableAndLosesNothing() {
        seedPlain(2)
        engine.failExport = true
        val db = MailDb(ctx)
        assertEquals(ArchiveRuntime.Protection.NOT_YET_ENCRYPTED, db.status.protection)
        assertEquals(3, db.messages("acct").size)
        db.close()
        assertTrue(plain.exists()); assertFalse(enc.exists())
        engine.failExport = false
        val again = MailDb(ctx)
        assertEquals(ArchiveRuntime.Protection.ENCRYPTED, again.status.protection)
        assertEquals(3, again.messages("acct").size)
        again.close()
        assertFalse(plain.exists())
    }

    @Test fun aLostKeySetsTheUnreadableMailCacheAsideInsteadOfDeletingIt() {
        MailDb(ctx).also { sync(it, msg(1), msg(2)); it.close() }
        val size = enc.length()
        wrapper.reset()
        val db = MailDb(ctx)
        assertEquals(ArchiveRuntime.Protection.ENCRYPTED, db.status.protection)
        assertTrue(db.status.keptUnreadable)
        assertEquals(0, db.messages("acct").size)
        db.close()
        val kept = File(AtRest.keyDir(ctx), "unreadable_mail").listFiles().orEmpty().filter { it.name.startsWith("archive-unreadable-") || it.name.contains("unreadable") }
        assertEquals(1, kept.size)
        assertEquals(size, kept.single().length())
    }

    @Test fun aKeystoreThatDoesNotAnswerLocksTheMailCacheAndTouchesNothing() {
        MailDb(ctx).also { sync(it, msg(1)); it.close() }
        val before = enc.readBytes()
        wrapper.mode = FakeKeyWrapper.Mode.DOWN
        val db = MailDb(ctx)
        assertEquals(ArchiveRuntime.Protection.LOCKED, db.status.protection)
        assertEquals(0, db.messages("acct").size)
        sync(db, msg(9))
        db.close()
        assertTrue(before.contentEquals(enc.readBytes()))
        wrapper.mode = FakeKeyWrapper.Mode.OK
        val again = MailDb(ctx)
        assertEquals(ArchiveRuntime.Protection.ENCRYPTED, again.status.protection)
        assertEquals(listOf(1L), again.messages("acct").map { it.uid })
        again.close()
    }
}
