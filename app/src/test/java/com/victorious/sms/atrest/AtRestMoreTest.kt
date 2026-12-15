package com.victorious.sms.atrest

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.victorious.comms.Author
import com.victorious.sms.archive.AndroidSqlDb
import com.victorious.sms.archive.ArchiveRuntime
import com.victorious.sms.assist.VoiceNotes
import com.victorious.sms.block.SpamFolder
import com.victorious.sms.block.SpamMessage
import com.victorious.sms.sms.MmsIngest
import com.victorious.sms.sms.SmsSendStore
import com.victorious.sms.sms.SmsSim
import com.victorious.sms.ui.screens.sendHistoryProtectionLines
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Follow-up to the archive encryption: the SMS and MMS send journals, the spam folder, MMS recovery copies and voice notes.
 * Journals run through the real [ProtectedJournals] open path with a cipher double (SQLCipher cannot load on the JVM; the
 * instrumented test covers the real library). Synthetic numbers and text only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AtRestMoreTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val engine = FakeCipherEngine()
    private val wrapper = FakeKeyWrapper()
    private val dbDir: File get() = ctx.getDatabasePath("carrier_sms.db").parentFile!!

    @Before fun setUp() {
        ProtectedJournals.resetForTests(); AtRest.resetForTests(); SpamFolder.resetForTests()
        AtRest.wrapperOverride = wrapper
        ProtectedJournals.engineOverride = engine
        dbDir.listFiles()?.filter { it.name.startsWith("carrier_") }?.forEach { it.delete() }
        AtRest.keyDir(ctx).deleteRecursively()
        File(ctx.filesDir, "spam_sms.json").delete()
        File(ctx.filesDir, "mms").deleteRecursively(); File(ctx.filesDir, "voice_notes").deleteRecursively()
        VoiceNotes.clearTemporary(ctx)
    }

    @After fun tearDown() {
        engine.closeAll(); ProtectedJournals.engineOverride = null
        ProtectedJournals.resetForTests(); AtRest.resetForTests(); SpamFolder.resetForTests()
    }

    private val sim = SmsSim(1, "SIM 1")
    private fun seedPlainSmsJournal(): File {
        val plain = File(dbDir, "carrier_sms.db").also { it.parentFile?.mkdirs() }
        val db = SQLiteDatabase.openOrCreateDatabase(plain, null)
        SmsSendStore(AndroidSqlDb(db)).begin("req-1", "+15550100142", "synthetic lantern text", sim, Author.OWNER, 1, 1000L)
        db.close()
        return plain
    }

    // ---- journals ----
    @Test fun aFreshInstallGetsAnEncryptedJournalWithItsOwnKeyPerKind() {
        val sms = ProtectedJournals.open(ctx, ProtectedJournals.Kind.SMS)
        val mms = ProtectedJournals.open(ctx, ProtectedJournals.Kind.MMS)
        assertEquals(ArchiveRuntime.Protection.ENCRYPTED, sms.status.protection)
        assertEquals(ArchiveRuntime.Protection.ENCRYPTED, mms.status.protection)
        assertTrue(File(dbDir, "carrier_sms-encrypted.db").exists() && File(dbDir, "carrier_mms-encrypted.db").exists())
        assertFalse(File(dbDir, "carrier_sms.db").exists())
        val a = File(AtRest.keyDir(ctx), "sms_journal_db.key").readBytes()
        val b = File(AtRest.keyDir(ctx), "mms_journal_db.key").readBytes()
        assertFalse("each journal has its own wrapped key", a.contentEquals(b))
        assertTrue(ProtectedJournals.exists(ctx, ProtectedJournals.Kind.SMS))
    }

    @Test fun anOlderPlaintextJournalIsMigratedWithItsSendIntactAndThePlainFilesAreGone() {
        val plain = seedPlainSmsJournal()
        val o = ProtectedJournals.open(ctx, ProtectedJournals.Kind.SMS)
        assertEquals(ArchiveRuntime.Protection.ENCRYPTED, o.status.protection)
        assertFalse(plain.exists())
        listOf("-wal", "-shm", "-journal").forEach { assertFalse(File(plain.path + it).exists()) }
        val receipt = SmsSendStore(o.sql).byKey("req-1")
        assertNotNull(receipt)
        assertEquals("synthetic lantern text", receipt!!.body)
    }

    @Test fun aFailedMigrationKeepsThePlaintextJournalWorkingAndRetriesNextStart() {
        val plain = seedPlainSmsJournal()
        engine.failExport = true
        val first = ProtectedJournals.open(ctx, ProtectedJournals.Kind.SMS)
        assertEquals(ArchiveRuntime.Protection.NOT_YET_ENCRYPTED, first.status.protection)
        assertTrue(plain.exists())
        assertEquals("synthetic lantern text", SmsSendStore(first.sql).byKey("req-1")!!.body)
        engine.closeAll(); ProtectedJournals.resetForTests(); engine.failExport = false
        val second = ProtectedJournals.open(ctx, ProtectedJournals.Kind.SMS)
        assertEquals(ArchiveRuntime.Protection.ENCRYPTED, second.status.protection)
        assertFalse(plain.exists())
        assertNotNull(SmsSendStore(second.sql).byKey("req-1"))
    }

    @Test fun aLostKeySetsTheJournalAsideAndStartsANewOneWithoutDeletingAnything() {
        seedPlainSmsJournal()
        ProtectedJournals.open(ctx, ProtectedJournals.Kind.SMS)
        engine.closeAll(); ProtectedJournals.resetForTests()
        wrapper.reset() // a Keystore reset: the wrapped key can no longer be unwrapped
        val o = ProtectedJournals.open(ctx, ProtectedJournals.Kind.SMS)
        assertEquals(ArchiveRuntime.Protection.ENCRYPTED, o.status.protection)
        assertTrue("Settings is told an older copy was kept", o.status.keptUnreadable)
        assertNull("the new journal starts empty", SmsSendStore(o.sql).byKey("req-1"))
        val kept = File(AtRest.keyDir(ctx), "unreadable_sms_journal").walkTopDown().filter { it.isFile }.toList()
        assertTrue("the unreadable journal is kept, not deleted", kept.any { it.length() > 0 })
    }

    @Test fun aKeystoreThatDoesNotAnswerLocksTheJournalForThisRunOnlyAndTouchesNothing() {
        seedPlainSmsJournal()
        ProtectedJournals.open(ctx, ProtectedJournals.Kind.SMS)
        engine.closeAll(); ProtectedJournals.resetForTests()
        val before = File(dbDir, "carrier_sms-encrypted.db").readBytes()
        wrapper.mode = FakeKeyWrapper.Mode.DOWN
        val locked = ProtectedJournals.open(ctx, ProtectedJournals.Kind.SMS)
        assertEquals(ArchiveRuntime.Protection.LOCKED, locked.status.protection)
        // sending still works against the temporary in-memory journal
        assertTrue(SmsSendStore(locked.sql).begin("req-2", "+15550100143", "while locked", sim, Author.OWNER, 1, 2000L).created)
        assertArrayEquals(before, File(dbDir, "carrier_sms-encrypted.db").readBytes())
        engine.closeAll(); ProtectedJournals.resetForTests(); wrapper.mode = FakeKeyWrapper.Mode.OK
        val back = ProtectedJournals.open(ctx, ProtectedJournals.Kind.SMS)
        assertEquals(ArchiveRuntime.Protection.ENCRYPTED, back.status.protection)
        assertNotNull("the earlier history is back after the next start", SmsSendStore(back.sql).byKey("req-1"))
        assertNull("history made while locked was not kept", SmsSendStore(back.sql).byKey("req-2"))
    }

    @Test fun aKeystoreThatIsDownBeforeMigrationLeavesThePlaintextJournalInUse() {
        val plain = seedPlainSmsJournal()
        wrapper.mode = FakeKeyWrapper.Mode.DOWN
        val o = ProtectedJournals.open(ctx, ProtectedJournals.Kind.SMS)
        assertEquals(ArchiveRuntime.Protection.NOT_YET_ENCRYPTED, o.status.protection)
        assertTrue(plain.exists())
        assertNotNull(SmsSendStore(o.sql).byKey("req-1"))
    }

    @Test fun sendHistorySettingsLinesAreClearAboutEveryState() {
        fun st(p: ArchiveRuntime.Protection, kept: Boolean = false) = ArchiveRuntime.Status(p, if (p == ArchiveRuntime.Protection.NOT_YET_ENCRYPTED) "the copy did not match" else null, kept)
        val enc = st(ArchiveRuntime.Protection.ENCRYPTED)
        assertEquals(listOf("Send history (texts and picture messages): encrypted on this phone"), sendHistoryProtectionLines(enc, enc))
        assertEquals("Send history: checking…", sendHistoryProtectionLines(null, enc)[0])
        assertEquals("Send history: locked right now", sendHistoryProtectionLines(enc, st(ArchiveRuntime.Protection.LOCKED))[0])
        val not = sendHistoryProtectionLines(st(ArchiveRuntime.Protection.NOT_YET_ENCRYPTED), enc)
        assertEquals("Send history: not encrypted yet", not[0])
        assertTrue(not[1].contains("the copy did not match") && not[1].contains("Nothing was lost"))
        assertTrue(sendHistoryProtectionLines(st(ArchiveRuntime.Protection.ENCRYPTED, kept = true), enc).last().contains("could not be unlocked"))
    }

    // ---- spam folder ----
    private fun raw(f: File) = String(f.readBytes(), Charsets.ISO_8859_1)

    @Test fun spamIsEncryptedOnDiskAndRoundTrips() {
        val folder = SpamFolder(ctx)
        folder.add(SpamMessage("+15550100901", "synthetic win a prize", 5L))
        folder.add(SpamMessage("+15550100902", "synthetic cheap pills", 6L))
        val f = File(ctx.filesDir, "spam_sms.json")
        assertTrue(FileCipher.isEncrypted(f.readBytes()))
        assertFalse(raw(f).contains("prize") || raw(f).contains("+1555"))
        assertEquals(listOf("synthetic cheap pills", "synthetic win a prize"), SpamFolder(ctx).all().map { it.body })
        folder.remove(SpamMessage("+15550100901", "synthetic win a prize", 5L))
        assertEquals(1, SpamFolder(ctx).all().size)
        folder.clear()
        assertTrue(SpamFolder(ctx).all().isEmpty())
    }

    @Test fun anOlderPlaintextSpamListIsStillReadAndConvertedOnce() {
        val f = File(ctx.filesDir, "spam_sms.json")
        f.writeText("""[{"a":"+15550100903","b":"synthetic old spam","d":7}]""")
        assertEquals("synthetic old spam", SpamFolder(ctx).all().single().body)
        AtRest.protectLegacyFiles(ctx)
        assertTrue(FileCipher.isEncrypted(f.readBytes()))
        assertEquals("synthetic old spam", SpamFolder(ctx).all().single().body)
    }

    @Test fun spamArrivingWhileTheKeystoreIsDownIsHeldInMemoryAndWrittenLater() {
        SpamFolder(ctx).add(SpamMessage("+15550100904", "synthetic first", 1L))
        AtRest.resetForTests(); AtRest.wrapperOverride = wrapper
        wrapper.mode = FakeKeyWrapper.Mode.DOWN
        val folder = SpamFolder(ctx)
        folder.add(SpamMessage("+15550100905", "synthetic during outage", 2L)) // must not throw inside a receiver
        assertEquals(listOf("synthetic during outage"), folder.all().map { it.body })
        assertFalse("nothing plain was written", raw(File(ctx.filesDir, "spam_sms.json")).contains("outage"))
        wrapper.mode = FakeKeyWrapper.Mode.OK
        AtRest.resetForTests(); AtRest.wrapperOverride = wrapper
        folder.add(SpamMessage("+15550100906", "synthetic after", 3L))
        assertEquals(listOf("synthetic after", "synthetic during outage", "synthetic first"), SpamFolder(ctx).all().map { it.body })
    }

    @Test fun aFilesKeyThatWasLostSetsTheOldSpamListAsideInsteadOfOverwritingIt() {
        SpamFolder(ctx).add(SpamMessage("+15550100907", "synthetic before reset", 1L))
        AtRest.resetForTests(); AtRest.wrapperOverride = wrapper
        wrapper.reset()
        val folder = SpamFolder(ctx)
        assertTrue("an unreadable list reads as empty, not as a crash", folder.all().isEmpty())
        folder.add(SpamMessage("+15550100908", "synthetic after reset", 2L))
        assertEquals(listOf("synthetic after reset"), SpamFolder(ctx).all().map { it.body })
        val kept = ctx.filesDir.listFiles().orEmpty().filter { it.name.startsWith("spam_sms.json.unreadable-") }
        assertEquals("the old encrypted list is kept", 1, kept.size)
    }

    // ---- MMS recovery copies and voice notes ----
    @Test fun mmsRecoveryCopiesAreEncryptedAndOlderPlainOnesAreConverted() {
        val id = "%032x".format(1)
        val pdu = ByteArray(64) { (it * 7).toByte() }
        assertTrue(MmsIngest.keepRecovery(ctx, id, pdu))
        val f = File(File(ctx.filesDir, "mms"), id + ".pdu")
        assertTrue(FileCipher.isEncrypted(f.readBytes()))
        assertArrayEquals(pdu, AtRest.protectedFiles(ctx).readBytes(f, AtRest.Purpose.MMS_RECOVERY))
        val older = File(File(ctx.filesDir, "mms"), "%032x".format(2) + ".pdu").also { it.writeBytes(pdu) }
        AtRest.protectLegacyFiles(ctx)
        assertTrue(FileCipher.isEncrypted(older.readBytes()))
        assertArrayEquals(pdu, AtRest.protectedFiles(ctx).readBytes(older, AtRest.Purpose.MMS_RECOVERY))
    }

    @Test fun voiceNotesAreEncryptedAtRestAndOnlyAPlayableCopyIsClear() {
        val audio = ByteArray(2048) { (it % 251).toByte() }
        val note = VoiceNotes.save(ctx, "note_1.wav", audio)
        assertTrue(FileCipher.isEncrypted(note.readBytes()))
        assertFalse(note.readBytes().contentEquals(audio))
        val clear = VoiceNotes.playable(ctx, note)
        assertArrayEquals(audio, clear.readBytes())
        assertTrue(clear.path.contains("received_attachment_shares"))
        VoiceNotes.clearTemporary(ctx)
        assertFalse(clear.exists())
        val older = File(VoiceNotes.dir(ctx), "note_0.mp3").also { it.writeBytes(audio) }
        AtRest.protectLegacyFiles(ctx)
        assertTrue(FileCipher.isEncrypted(older.readBytes()))
        assertArrayEquals(audio, VoiceNotes.playable(ctx, older).readBytes())
    }

    @Test fun voiceNotesCannotBeWrittenOrReadWhileTheKeystoreIsDown() {
        val note = VoiceNotes.save(ctx, "note_2.wav", ByteArray(100) { 1 })
        AtRest.resetForTests(); AtRest.wrapperOverride = wrapper
        wrapper.mode = FakeKeyWrapper.Mode.DOWN
        assertTrue(runCatching { VoiceNotes.save(ctx, "note_3.wav", ByteArray(100) { 2 }) }.isFailure)
        assertFalse("no plain copy was left behind", File(VoiceNotes.dir(ctx), "note_3.wav").exists())
        assertTrue(runCatching { VoiceNotes.playable(ctx, note) }.isFailure)
    }

    @Test fun backupAndTransferRulesExcludeTheNewFilesToo() {
        val rules = File("src/main/res/xml/data_extraction_rules.xml").readText()
        val old = File("src/main/res/xml/backup_rules.xml").readText()
        for (text in listOf(rules, old)) {
            for (name in listOf("carrier_sms.db", "carrier_sms-encrypted.db", "carrier_sms-encrypted.db.tmp", "carrier_mms-encrypted.db-wal", "spam_sms.json", "mms/", "voice_notes/")) {
                assertTrue(name, text.contains("path=\"" + name + "\""))
            }
        }
        assertTrue(rules.substringAfter("<device-transfer>").contains("carrier_mms-encrypted.db"))
    }
}
