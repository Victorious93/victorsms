package com.victorious.sms.storage

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.victorious.comms.Author
import com.victorious.sms.archive.AndroidSqlDb
import com.victorious.sms.archive.ArchiveDbOpener
import com.victorious.sms.archive.SqlCipherEngine
import com.victorious.sms.assist.VoiceNotes
import com.victorious.sms.atrest.AtRest
import com.victorious.sms.atrest.FileCipher
import com.victorious.sms.atrest.KeyVault
import com.victorious.sms.atrest.KeystoreKeyWrapper
import com.victorious.sms.block.SpamFolder
import com.victorious.sms.block.SpamMessage
import com.victorious.sms.sms.SmsSendStore
import com.victorious.sms.sms.SmsSim
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyStore

/**
 * Emulator or device: the real Keystore and the real SQLCipher library on the send journals, the spam folder and voice notes.
 * Uses its own Keystore alias and temporary folders; the files it creates in the app's own folders are removed afterwards.
 * Synthetic data only.
 */
@RunWith(AndroidJUnit4::class)
class AtRestMoreInstrumentedTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val alias = "victorsms_at_rest_more_test"
    private lateinit var root: File

    @Before fun setUp() {
        root = File(ctx.cacheDir, "atrest-more-test").apply { deleteRecursively(); mkdirs() }
        deleteAlias(); cleanApp()
        AtRest.resetForTests()
        AtRest.wrapperOverride = KeystoreKeyWrapper(alias)
    }

    @After fun tearDown() {
        root.deleteRecursively(); cleanApp(); deleteAlias(); AtRest.resetForTests(); SpamFolder.resetForTests()
    }

    private fun deleteAlias() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)

    private fun cleanApp() {
        File(ctx.filesDir, "spam_sms.json").delete()
        VoiceNotes.dir(ctx).deleteRecursively(); VoiceNotes.clearTemporary(ctx)
        File(AtRest.keyDir(ctx), AtRest.FILES_KEY_FILE).delete()
    }

    @Test fun aPlaintextSmsJournalIsMigratedIntoARealSqlCipherFileWithItsSendIntact() {
        val dbDir = File(root, "databases").apply { mkdirs() }
        val plain = File(dbDir, "carrier_sms.db")
        val p = SQLiteDatabase.openOrCreateDatabase(plain, null)
        p.enableWriteAheadLogging()
        SmsSendStore(AndroidSqlDb(p)).begin("req-1", "+15550100142", "synthetic lantern text", SmsSim(1, "SIM 1"), Author.OWNER, 1, 1000L)
        p.close()

        val engine = SqlCipherEngine()
        val vault = KeyVault(File(root, "no_backup/sms_journal_db.key"), KeystoreKeyWrapper(alias))
        val o = ArchiveDbOpener(dbDir, File(root, "no_backup/unreadable"), engine, vault, "carrier_sms.db", "carrier_sms-encrypted.db").open()
        assertTrue(o.toString(), o is ArchiveDbOpener.Outcome.Encrypted && o.migrated)
        o as ArchiveDbOpener.Outcome.Encrypted
        assertFalse(plain.exists()); assertFalse(File(plain.path + "-wal").exists())
        val receipt = SmsSendStore(o.db.sql).byKey("req-1")
        assertNotNull(receipt)
        assertEquals("synthetic lantern text", receipt!!.body)
        o.db.close()

        val enc = File(dbDir, "carrier_sms-encrypted.db")
        val header = enc.inputStream().use { s -> ByteArray(16).also { s.read(it) } }
        assertFalse("not a plaintext SQLite header", String(header, Charsets.ISO_8859_1).startsWith("SQLite format 3"))
        val bytes = enc.readBytes().toString(Charsets.ISO_8859_1)
        assertFalse(bytes.contains("lantern") || bytes.contains("5550100142"))
    }

    @Test fun theSpamFolderIsEncryptedOnDiskWithTheRealKeystoreAndRoundTrips() {
        SpamFolder(ctx).add(SpamMessage("+15550100901", "synthetic win a prize", 5L))
        val f = File(ctx.filesDir, "spam_sms.json")
        assertTrue(FileCipher.isEncrypted(f.readBytes()))
        val raw = String(f.readBytes(), Charsets.ISO_8859_1)
        assertFalse(raw.contains("prize") || raw.contains("5550100901"))
        assertEquals("synthetic win a prize", SpamFolder(ctx).all().single().body)
    }

    @Test fun voiceNotesAreEncryptedOnDiskWithTheRealKeystoreAndPlayFromATemporaryCopy() {
        val audio = ByteArray(4096) { (it % 253).toByte() }
        val note = VoiceNotes.save(ctx, "note_test.wav", audio)
        assertTrue(FileCipher.isEncrypted(note.readBytes()))
        val clear = VoiceNotes.playable(ctx, note)
        assertArrayEquals(audio, clear.readBytes())
        VoiceNotes.clearTemporary(ctx)
        assertFalse(clear.exists())
    }
}
