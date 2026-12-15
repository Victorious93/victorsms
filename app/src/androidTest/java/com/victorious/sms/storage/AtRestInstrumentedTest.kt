package com.victorious.sms.storage

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.victorious.comms.Archive
import com.victorious.comms.ArchiveSearch
import com.victorious.comms.Direction
import com.victorious.comms.LiveIngest
import com.victorious.sms.archive.AndroidSqlDb
import com.victorious.sms.archive.ArchiveDbOpener
import com.victorious.sms.archive.DbUnreadableException
import com.victorious.sms.archive.SqlCipherEngine
import com.victorious.sms.atrest.KeyLostException
import com.victorious.sms.atrest.KeyVault
import com.victorious.sms.atrest.KeystoreKeyWrapper
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyStore

/**
 * Runs on a device or emulator: the real Android Keystore and the real SQLCipher native library. Synthetic messages only.
 * Uses its own Keystore alias and folders, so it never touches the app's real archive or keys.
 */
@RunWith(AndroidJUnit4::class)
class AtRestInstrumentedTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val alias = "victorsms_at_rest_test"
    private lateinit var root: File

    @Before fun setUp() {
        root = File(ctx.cacheDir, "atrest-test").apply { deleteRecursively(); mkdirs() }
        deleteAlias()
    }

    @After fun tearDown() { root.deleteRecursively(); deleteAlias() }

    private fun deleteAlias() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)

    @Test fun theKeystoreWrapsAndUnwrapsAndALostKeystoreKeyIsReportedAsLost() {
        val w = KeystoreKeyWrapper(alias)
        val vault = KeyVault(File(root, "k.key"), w)
        val key = vault.create()
        assertArrayEquals(key, KeyVault(File(root, "k.key"), KeystoreKeyWrapper(alias)).load())
        deleteAlias() // what a key store reset does to us
        assertThrows(KeyLostException::class.java) { KeyVault(File(root, "k.key"), KeystoreKeyWrapper(alias)).load() }
    }

    @Test fun aPlaintextArchiveIsMigratedIntoARealSqlCipherFileWithItsSearchIndex() {
        val dbDir = File(root, "databases").apply { mkdirs() }
        val plain = File(dbDir, ArchiveDbOpener.PLAIN_NAME)
        val p = SQLiteDatabase.openOrCreateDatabase(plain, null)
        p.enableWriteAheadLogging()
        val a = Archive(AndroidSqlDb(p)) { 1_800_000_000_000L }
        repeat(25) { LiveIngest(a).record("+1555010" + (1000 + it % 3), "synthetic message " + it + " about the lantern", 1_800_000_000_000L + it, Direction.IN) }
        p.close()

        val engine = SqlCipherEngine()
        val before = engine.inventory(plain, null)
        val vault = KeyVault(File(root, "no_backup/archive_db.key"), KeystoreKeyWrapper(alias))
        val o = ArchiveDbOpener(dbDir, File(root, "no_backup/unreadable"), engine, vault).open()
        assertTrue(o.toString(), o is ArchiveDbOpener.Outcome.Encrypted && o.migrated)
        o as ArchiveDbOpener.Outcome.Encrypted
        val enc = File(dbDir, ArchiveDbOpener.ENCRYPTED_NAME)
        assertFalse(plain.exists()); assertFalse(File(plain.path + "-wal").exists())
        val archive = Archive(o.db.sql)
        assertEquals(25L, archive.conversations().sumOf { it.messageCount })
        assertEquals("FTS lives in the encrypted file", 25, ArchiveSearch(archive).search("lantern", limit = 100).hits.size)
        o.db.close()

        val key = vault.load()!!
        assertEquals(before, engine.inventory(enc, key))
        val header = enc.inputStream().use { s -> ByteArray(16).also { s.read(it) } }
        assertFalse("not a plaintext SQLite header", String(header, Charsets.ISO_8859_1).startsWith("SQLite format 3"))
        assertFalse(enc.readBytes().toString(Charsets.ISO_8859_1).contains("lantern"))
        try {
            SQLiteDatabase.openDatabase(enc.path, null, SQLiteDatabase.OPEN_READONLY).use { it.rawQuery("SELECT count(*) FROM sqlite_master", null).use { c -> c.moveToFirst() } }
            fail("platform SQLite must not read the encrypted archive")
        } catch (_: Exception) { }
        assertThrows(DbUnreadableException::class.java) { engine.open(enc, ByteArray(32) { 1 }) }
    }
}
