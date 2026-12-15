package com.victorious.sms.archive

import android.database.sqlite.SQLiteDatabase
import com.victorious.comms.Archive
import com.victorious.comms.ArchiveSearch
import com.victorious.comms.Direction
import com.victorious.comms.LiveIngest
import com.victorious.sms.atrest.FakeCipherEngine
import com.victorious.sms.atrest.FakeKeyWrapper
import com.victorious.sms.atrest.KeyVault
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * The migration order and every failure path, on Robolectric's real SQLite with a cipher double (SQLCipher's native library
 * cannot load on the JVM; AtRestInstrumentedTest runs the real one on an emulator). Synthetic messages only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ArchiveDbOpenerTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var dbDir: File
    private lateinit var quarantine: File
    private val engine = FakeCipherEngine()
    private val wrapper = FakeKeyWrapper()
    private lateinit var keyFile: File
    private val t0 = 1_800_000_000_000L

    @Before fun setUp() {
        dbDir = tmp.newFolder("databases"); quarantine = File(tmp.root, "no_backup/unreadable_archive")
        keyFile = File(tmp.root, "no_backup/archive_db.key")
    }

    @After fun tearDown() { engine.closeAll() }

    private fun opener() = ArchiveDbOpener(dbDir, quarantine, engine, KeyVault(keyFile, wrapper)) { t0 }

    private val plain get() = File(dbDir, ArchiveDbOpener.PLAIN_NAME)
    private val enc get() = File(dbDir, ArchiveDbOpener.ENCRYPTED_NAME)

    /** A plaintext archive as an older version left it: WAL mode, some messages, the full-text index filled. */
    private fun seedPlain(n: Int = 5) {
        val db = SQLiteDatabase.openOrCreateDatabase(plain, null)
        db.enableWriteAheadLogging()
        val a = Archive(AndroidSqlDb(db)) { t0 }
        repeat(n) { LiveIngest(a).record("+15550100" + (10 + it % 2), "synthetic note " + it + " about the lantern", t0 + it, Direction.IN) }
        db.close()
    }

    private fun archiveOf(o: ArchiveDbOpener.Outcome): Archive = when (o) {
        is ArchiveDbOpener.Outcome.Encrypted -> Archive(o.db.sql) { t0 }
        is ArchiveDbOpener.Outcome.Plain -> Archive(o.db.sql) { t0 }
        else -> error("no database: " + o)
    }

    private fun messages(a: Archive) = a.conversations().sumOf { it.messageCount }

    @Test fun aFreshInstallStartsEncrypted() {
        val o = opener().open()
        assertTrue(o is ArchiveDbOpener.Outcome.Encrypted)
        o as ArchiveDbOpener.Outcome.Encrypted
        assertFalse(o.migrated); assertNull(o.keptUnreadable)
        assertTrue(enc.exists()); assertFalse(plain.exists()); assertTrue(keyFile.exists())
    }

    @Test fun aPlaintextArchiveIsCopiedVerifiedSwappedAndOnlyThenDeleted() {
        seedPlain(7)
        val before = engine.inventory(plain, null)
        val o = opener().open()
        assertTrue(o.toString(), o is ArchiveDbOpener.Outcome.Encrypted && o.migrated)
        DbFiles.withSidecars(plain).forEach { assertFalse(it.name + " deleted", it.exists()) }
        assertFalse(File(enc.path + ".tmp").exists())
        val a = archiveOf(o)
        assertEquals(7L, messages(a))
        assertEquals("the full-text index came across", 7, ArchiveSearch(a).search("lantern", limit = 50).hits.size)
        engine.closeAll()
        val key = KeyVault(keyFile, wrapper).load()!!
        assertEquals("same tables, same row counts, same schema version", before, engine.inventory(enc, key))
        assertEquals(before.counts["message_fts"], engine.inventory(enc, key).counts["message_fts"])
        // Opening again is a plain open of the encrypted file.
        val again = opener().open()
        assertTrue(again is ArchiveDbOpener.Outcome.Encrypted && !again.migrated)
        assertEquals(7L, messages(archiveOf(again)))
    }

    @Test fun aFailedCopyKeepsThePlaintextArchiveWorkingAndTheNextStartRetries() {
        seedPlain(4)
        engine.failExport = true
        val o = opener().open()
        assertTrue(o is ArchiveDbOpener.Outcome.Plain)
        assertEquals("the copy could not be made", (o as ArchiveDbOpener.Outcome.Plain).reason)
        assertTrue(plain.exists()); assertFalse(enc.exists()); assertFalse(File(enc.path + ".tmp").exists())
        val a = archiveOf(o)
        assertEquals(4L, messages(a))
        LiveIngest(a).record("+15550100", "written while unencrypted", t0 + 100, Direction.IN)
        engine.closeAll()
        engine.failExport = false
        val retry = opener().open()
        assertTrue(retry is ArchiveDbOpener.Outcome.Encrypted && retry.migrated)
        assertEquals("nothing written in between was lost", 5L, messages(archiveOf(retry)))
        assertFalse(plain.exists())
    }

    @Test fun aCopyThatDoesNotMatchIsThrownAwayAndThePlaintextIsKept() {
        seedPlain(3)
        engine.dropRowAfterExport = true
        val o = opener().open()
        assertTrue(o is ArchiveDbOpener.Outcome.Plain)
        assertEquals("the copy did not match", (o as ArchiveDbOpener.Outcome.Plain).reason)
        assertFalse(enc.exists()); assertFalse(File(enc.path + ".tmp").exists())
        assertEquals(3L, messages(archiveOf(o)))
    }

    @Test fun failureOpeningTheFinalCopyKeepsTheOriginalForTheNextStart() {
        seedPlain(3)
        val before = engine.inventory(plain, null)
        var failFinalOpen = true
        val transientEngine = object : ArchiveDbEngine by engine {
            override fun open(file: File, key: ByteArray): OpenDb {
                if (file == enc && failFinalOpen) throw IllegalStateException("synthetic final-open failure")
                return engine.open(file, key)
            }
        }
        val opener = ArchiveDbOpener(dbDir, quarantine, transientEngine, KeyVault(keyFile, wrapper)) { t0 }
        assertTrue(runCatching { opener.open() }.exceptionOrNull() is IllegalStateException)
        assertTrue("keep the source until the promoted file opens", plain.exists())
        assertTrue("the encrypted copy was already promoted", enc.exists())
        // SQLite may update the source journal header when opened. Check logical data, not header bytes.
        assertEquals(before, engine.inventory(plain, null))

        failFinalOpen = false
        val retry = opener.open()
        assertTrue(retry is ArchiveDbOpener.Outcome.Encrypted)
        val recovered = archiveOf(retry)
        assertEquals(3L, messages(recovered))
        assertEquals(3, ArchiveSearch(recovered).search("lantern", limit = 50).hits.size)
        assertFalse(plain.exists())
    }

    @Test fun aCrashAfterTheSwapLeavesLeftoversThatTheNextStartDeletes() {
        seedPlain(3)
        val bytes = plain.readBytes()
        val o = opener().open()
        assertTrue(o is ArchiveDbOpener.Outcome.Encrypted)
        engine.closeAll()
        // Simulate the process dying between the rename and the delete: the plaintext files are back.
        plain.writeBytes(bytes); File(plain.path + "-wal").writeBytes(ByteArray(10)); File(plain.path + "-shm").writeBytes(ByteArray(10))
        val next = opener().open()
        assertTrue(next is ArchiveDbOpener.Outcome.Encrypted && !next.migrated)
        DbFiles.withSidecars(plain).forEach { assertFalse(it.exists()) }
        assertEquals(3L, messages(archiveOf(next)))
    }

    @Test fun aLostKeySetsTheUnreadableArchiveAsideAndStartsAFreshOneWithoutDeletingAnything() {
        assertTrue(opener().open() is ArchiveDbOpener.Outcome.Encrypted)
        engine.closeAll()
        val bytes = enc.readBytes()
        wrapper.reset() // factory reset of the key store: the wrapped key no longer opens
        val o = opener().open()
        assertTrue(o is ArchiveDbOpener.Outcome.Encrypted)
        o as ArchiveDbOpener.Outcome.Encrypted
        val kept = o.keptUnreadable!!
        assertTrue(kept.exists())
        assertArrayEquals("moved, byte for byte", bytes, kept.readBytes())
        assertTrue(kept.path.startsWith(quarantine.path))
        assertTrue("a new archive", enc.exists())
        assertEquals(0L, messages(archiveOf(o)))
    }

    @Test fun aLostKeyWithAPlaintextLeftoverRecoversFromTheLeftover() {
        seedPlain(4)
        val bytes = plain.readBytes()
        assertTrue(opener().open() is ArchiveDbOpener.Outcome.Encrypted)
        engine.closeAll()
        plain.writeBytes(bytes) // crash left the verified plaintext copy behind
        wrapper.mode = FakeKeyWrapper.Mode.LOST
        val o = opener().open()
        wrapper.mode = FakeKeyWrapper.Mode.OK
        assertTrue(o.toString(), o is ArchiveDbOpener.Outcome.Encrypted && o.migrated && o.keptUnreadable != null)
        assertEquals(4L, messages(archiveOf(o)))
    }

    @Test fun anEncryptedArchiveWithoutItsKeyFileOrWithTheWrongKeyIsSetAsideNotDeleted() {
        assertTrue(opener().open() is ArchiveDbOpener.Outcome.Encrypted)
        engine.closeAll()
        keyFile.delete()
        val o = opener().open() as ArchiveDbOpener.Outcome.Encrypted
        assertNotNull(o.keptUnreadable); assertTrue(o.keptUnreadable!!.exists())
        engine.closeAll()
        // Now replace the key file with a valid key that is not this database's key.
        KeyVault(keyFile, wrapper).create()
        val o2 = opener().open() as ArchiveDbOpener.Outcome.Encrypted
        assertNotNull(o2.keptUnreadable)
        assertEquals("both unreadable copies kept", 2, quarantine.listFiles()!!.count { it.name.endsWith(".db") })
    }

    @Test fun aKeyStoreThatDoesNotAnswerNeverMovesOrDeletesAnything() {
        assertTrue(opener().open() is ArchiveDbOpener.Outcome.Encrypted)
        engine.closeAll()
        val bytes = enc.readBytes(); val keyBytes = keyFile.readBytes()
        wrapper.mode = FakeKeyWrapper.Mode.DOWN
        val o = opener().open()
        assertTrue(o is ArchiveDbOpener.Outcome.Unavailable)
        assertArrayEquals(bytes, enc.readBytes()); assertArrayEquals(keyBytes, keyFile.readBytes())
        assertFalse(quarantine.exists() && quarantine.listFiles()!!.isNotEmpty())
        wrapper.mode = FakeKeyWrapper.Mode.OK
        assertTrue(opener().open() is ArchiveDbOpener.Outcome.Encrypted)
    }

    @Test fun aKeyStoreThatDoesNotAnswerBeforeMigrationKeepsThePlaintextArchive() {
        seedPlain(2)
        wrapper.mode = FakeKeyWrapper.Mode.DOWN
        val o = opener().open()
        assertTrue(o is ArchiveDbOpener.Outcome.Plain)
        assertEquals(2L, messages(archiveOf(o)))
        assertFalse(enc.exists())
    }
}
