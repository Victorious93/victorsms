package com.victorious.sms.atrest

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.victorious.comms.Direction
import com.victorious.comms.LiveIngest
import com.victorious.sms.archive.ArchiveDbOpener
import com.victorious.sms.archive.ArchiveRuntime
import com.victorious.sms.archive.LiveArchive
import com.victorious.sms.assist.ConsentedVoice
import com.victorious.sms.assist.PersonaStore
import com.victorious.sms.assist.VoiceOwnership
import com.victorious.sms.assist.VoiceRegistry
import com.victorious.sms.ui.screens.storageProtectionLines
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The app wiring: ArchiveRuntime through the opener, the Settings line, persona files, backup rules. Synthetic data only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AtRestRuntimeTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val engine = FakeCipherEngine()
    private val wrapper = FakeKeyWrapper()

    @Before fun setUp() {
        ArchiveRuntime.resetForTests(); AtRest.resetForTests()
        AtRest.wrapperOverride = wrapper
        ArchiveRuntime.engineOverride = engine
        val dir = ctx.getDatabasePath(ArchiveRuntime.DB_NAME).parentFile!!
        dir.listFiles()?.forEach { it.delete() }
        AtRest.keyDir(ctx).deleteRecursively()
        listOf("persona.txt", "voices.json").forEach { File(ctx.filesDir, it).delete() }
        File(ctx.filesDir, "personas").deleteRecursively(); File(ctx.filesDir, "originals").deleteRecursively()
    }

    @After fun tearDown() {
        engine.closeAll()
        ArchiveRuntime.engineOverride = null
        ArchiveRuntime.resetForTests(); AtRest.resetForTests()
    }

    @Test fun theRuntimeOpensEncryptedAndTheSettingsLineSaysSo() {
        val s = ArchiveRuntime.protection(ctx)
        assertEquals(ArchiveRuntime.Protection.ENCRYPTED, s.protection)
        assertTrue(ArchiveRuntime.exists(ctx))
        assertTrue(File(ctx.getDatabasePath("x").parentFile, ArchiveDbOpener.ENCRYPTED_NAME).exists())
        assertTrue("the wrapped key is in no-backup storage", File(ctx.noBackupFilesDir, AtRest.DB_KEY_FILE).exists())
        assertEquals(listOf("Stored messages: encrypted on this phone"), storageProtectionLines(s, false))
    }

    @Test fun aLockedArchiveIsTemporaryAndLiveTextsAreNotCopiedIntoIt() {
        ArchiveRuntime.get(ctx)
        engine.closeAll(); ArchiveRuntime.resetForTests()
        wrapper.mode = FakeKeyWrapper.Mode.DOWN
        val s = ArchiveRuntime.protection(ctx)
        assertEquals(ArchiveRuntime.Protection.LOCKED, s.protection)
        assertTrue(ArchiveRuntime.isLocked())
        LiveArchive.setEnabled(ctx, true)
        val done = CountDownLatch(1)
        LiveArchive.recordIncoming(ctx, "+15550100", "synthetic while locked", 1L, { emptySet() }) { done.countDown() }
        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertEquals(0, ArchiveRuntime.get(ctx).archive.conversations().size)
        val lines = storageProtectionLines(s, false)
        assertEquals("Stored messages: locked right now", lines[0])
        assertTrue(lines[1].contains("Nothing was deleted"))
    }

    @Test fun settingsLinesExplainEveryProblemPlainly() {
        assertEquals("Stored messages: not encrypted yet",
            storageProtectionLines(ArchiveRuntime.Status(ArchiveRuntime.Protection.NOT_YET_ENCRYPTED, "the copy did not match", false), false)[0])
        val kept = storageProtectionLines(ArchiveRuntime.Status(ArchiveRuntime.Protection.ENCRYPTED, null, true), true)
        assertEquals(3, kept.size)
        assertTrue(kept[1].contains("could not be unlocked"))
        assertEquals("Stored messages: checking…", storageProtectionLines(null, false)[0])
    }

    @Test fun personaTextSavedCopiesAndTheVoiceListAreEncryptedOnDisk() {
        val store = PersonaStore(ctx)
        File(ctx.filesDir, "persona.txt").writeText("synthetic persona: short replies, says howdy") // as an older version left it
        File(ctx.filesDir, "voices.json").writeText("[]")
        AtRest.protectLegacyFiles(ctx)
        val active = File(ctx.filesDir, "persona.txt").readBytes()
        assertTrue(FileCipher.isEncrypted(active))
        assertFalse(String(active, Charsets.ISO_8859_1).contains("howdy"))
        assertEquals("synthetic persona: short replies, says howdy", store.text())
        store.saveAs("Work")
        val saved = File(ctx.filesDir, "personas").listFiles()!!.single()
        assertTrue(FileCipher.isEncrypted(saved.readBytes()))
        assertEquals(store.text(), store.savedText("Work"))
        VoiceRegistry(ctx).add(ConsentedVoice("v1", "My voice", VoiceOwnership.OWN, "", "", 1L))
        assertTrue(FileCipher.isEncrypted(File(ctx.filesDir, "voices.json").readBytes()))
        assertEquals(listOf("v1"), VoiceRegistry(ctx).all().map { it.pcVoiceId })
    }

    @Test fun aLostFilesKeyIsReportedAndNewFilesAreProtectedAgain() {
        PersonaStore(ctx).saveAs("Before")
        AtRest.resetForTests(); AtRest.wrapperOverride = wrapper
        wrapper.reset()
        assertEquals("unreadable reads as empty, never as a crash", null, PersonaStore(ctx).savedText("Before"))
        assertTrue(AtRest.filesKeyWasReplaced(ctx))
        PersonaStore(ctx).saveAs("After")
        assertTrue(PersonaStore(ctx).listSaved().contains("After"))
    }

    @Test fun backupAndDeviceTransferRulesExcludeTheArchiveAndItsFiles() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android:allowBackup=\"false\""))
        assertTrue(manifest.contains("android:dataExtractionRules=\"@xml/data_extraction_rules\""))
        val rules = File("src/main/res/xml/data_extraction_rules.xml").readText()
        val transfer = rules.substringAfter("<device-transfer>").substringBefore("</device-transfer>")
        val cloud = rules.substringAfter("<cloud-backup>").substringBefore("</cloud-backup>")
        for (part in listOf(transfer, cloud)) {
            for (path in listOf("archive.db", "archive.db-wal", "archive-encrypted.db", "archive-encrypted.db-wal", "archive-encrypted.db.tmp")) {
                assertTrue(path, part.contains("domain=\"database\" path=\"" + path + "\""))
            }
            for (path in listOf("originals/", "personas/", "persona.txt", "voices.json")) assertTrue(path, part.contains("domain=\"file\" path=\"" + path + "\""))
        }
        assertTrue(File("src/main/res/xml/backup_rules.xml").readText().contains("archive-encrypted.db"))
    }

    @Test fun liveRecordingStillWorksWhenTheArchiveIsEncrypted() {
        ArchiveRuntime.get(ctx)
        LiveIngest(ArchiveRuntime.get(ctx).archive).record("+15550100", "synthetic hello", 1L, Direction.IN)
        assertEquals(1, ArchiveRuntime.get(ctx).archive.conversations().size)
    }
}
