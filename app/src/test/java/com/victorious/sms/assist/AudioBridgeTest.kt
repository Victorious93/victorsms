package com.victorious.sms.assist

import androidx.test.core.app.ApplicationProvider
import com.victorious.sms.atrest.AtRest
import com.victorious.sms.atrest.FileCipher
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Audio bridging rules: which voice notes may go by MMS or to a Matrix room, and how received audio is labelled and played. Synthetic bytes only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AudioBridgeTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun ascii(vararg parts: Any): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        for (p in parts) when (p) { is String -> out.write(p.toByteArray(Charsets.ISO_8859_1)); is Int -> out.write(ByteArray(p)) }
        return out.toByteArray()
    }
    private val wav = ascii("RIFF", 4, "WAVE", "fmt ", 40)
    private val mp3 = ascii("ID3", 3, 20)
    private val mp3Frame = byteArrayOf(0xff.toByte(), 0xfb.toByte(), 0x90.toByte(), 0x00) + ByteArray(20)
    private val amr = ascii("#!AMR\n", 20)
    private val m4a = ascii(4, "ftypM4A ", 20)
    private val mp4Other = ascii(4, "ftypisom", 20)
    private val ogg = ascii("OggS", 20)

    @After fun tearDown() { AtRest.resetForTests(); VoiceNotes.clearTemporary(ApplicationProvider.getApplicationContext()) }

    @Test fun theHeaderDecidesTheTypeNeverTheNameOrAStatedType() {
        assertEquals(AudioBridge.Kind.WAV, AudioBridge.sniff(wav))
        assertEquals(AudioBridge.Kind.MP3, AudioBridge.sniff(mp3))
        assertEquals(AudioBridge.Kind.MP3, AudioBridge.sniff(mp3Frame))
        assertEquals(AudioBridge.Kind.AMR, AudioBridge.sniff(amr))
        assertEquals(AudioBridge.Kind.M4A, AudioBridge.sniff(m4a))
        assertEquals(AudioBridge.Kind.OGG, AudioBridge.sniff(ogg))
        assertNull(AudioBridge.sniff(ByteArray(0)))
        assertNull(AudioBridge.sniff("not audio at all, just words".toByteArray()))
        assertNull("a truncated header is not audio", AudioBridge.sniff("RIFF".toByteArray()))
    }

    @Test fun aMatrixRoomTakesAnyRecognisedAudioUpToTwentyMegabytes() {
        for (b in listOf(wav, mp3, amr, m4a, mp4Other, ogg)) assertTrue(AudioBridge.forMatrix(b) is AudioBridge.Check.Ok)
        assertTrue(AudioBridge.forMatrix(ByteArray(0)) is AudioBridge.Check.No)
        assertTrue(AudioBridge.forMatrix("plain text".toByteArray()) is AudioBridge.Check.No)
        val big = wav + ByteArray(AudioBridge.MATRIX_MAX_BYTES)
        val no = AudioBridge.forMatrix(big) as AudioBridge.Check.No
        assertTrue(no.reason.contains("20 MB"))
    }

    @Test fun anMmsCarriesOnlyAmrMp3AndM4aAndSaysWhyForWav() {
        assertTrue(AudioBridge.forMms(mp3) is AudioBridge.Check.Ok)
        assertTrue(AudioBridge.forMms(mp3Frame) is AudioBridge.Check.Ok)
        assertTrue(AudioBridge.forMms(amr) is AudioBridge.Check.Ok)
        assertTrue(AudioBridge.forMms(m4a) is AudioBridge.Check.Ok)
        val w = AudioBridge.forMms(wav) as AudioBridge.Check.No
        assertTrue(w.reason.contains("WAV") && w.reason.contains("MP3"))
        assertTrue((AudioBridge.forMms(ogg) as AudioBridge.Check.No).reason.contains("OGG"))
        assertTrue("an M4A brand the MMS sender rejects is refused here, not at send time", AudioBridge.forMms(mp4Other) is AudioBridge.Check.No)
        assertTrue(AudioBridge.forMms(ByteArray(0)) is AudioBridge.Check.No)
    }

    @Test fun theMmsAttachmentCarriesTheRealTypeAndPassesTheMmsSendersOwnChecks() {
        val a = AudioBridge.mmsAttachment(mp3)!!
        assertEquals("audio/mpeg", a.mime); assertEquals("voice-note.mp3", a.filename); assertArrayEquals(mp3, a.bytes)
        assertEquals("voice-note.amr", AudioBridge.mmsAttachment(amr)!!.filename)
        assertNull(AudioBridge.mmsAttachment(wav))
        for (b in listOf(mp3, mp3Frame, amr, m4a)) {
            val item = AudioBridge.mmsAttachment(b)!!
            assertTrue(com.victorious.sms.sms.MmsSendPdu.matchesSignature(com.victorious.sms.sms.MmsSendPdu.Media(item.mime, item.bytes)))
            assertTrue(item.mime in com.victorious.sms.sms.MmsSendPdu.supportedTypes)
        }
    }

    @Test fun receivedAudioLabelsAreShortAndPlain() {
        assertEquals("0:07", AudioBridge.durationLabel(7_000))
        assertEquals("0:08", AudioBridge.durationLabel(7_500))
        assertEquals("12:03", AudioBridge.durationLabel(723_000))
        assertEquals("", AudioBridge.durationLabel(null))
        assertEquals("", AudioBridge.durationLabel(-1))
        assertEquals("Voice message · 0:07", AudioBridge.receivedLabel(true, 7_000, 50_000))
        assertEquals("Audio message · 12 KB", AudioBridge.receivedLabel(false, null, 12_000))
        assertEquals("Audio message", AudioBridge.receivedLabel(false, null, null))
    }

    @Test fun receivedAudioIsOnlyDownloadedWithinTheSizeLimit() {
        assertTrue(AudioBridge.downloadAllowed(null))
        assertTrue(AudioBridge.downloadAllowed(1_000))
        assertFalse(AudioBridge.downloadAllowed(AudioBridge.MATRIX_MAX_BYTES + 1L))
        assertFalse(AudioBridge.downloadAllowed(-5))
        assertTrue(AudioBridge.downloadAllowed(null, 100))
        assertFalse("an empty download is not audio", AudioBridge.downloadAllowed(null, 0))
        assertFalse("a download bigger than it claimed is refused", AudioBridge.downloadAllowed(100, AudioBridge.MATRIX_MAX_BYTES + 1))
    }

    @Test fun theTemporaryUploadCopyDirectoryIsClearedOnStart() {
        val cache = tmp.newFolder("cache")
        val dir = AudioBridge.sendTempDir(cache).also { it.mkdirs() }
        File(dir, "left-over.mp3").writeBytes(mp3)
        AudioBridge.clearSendTemp(cache)
        assertFalse(dir.exists())
        AudioBridge.clearSendTemp(cache) // nothing to clear is fine
    }

    @Test fun playbackReadsBytesFromMemoryWithoutGoingPastTheEnd() {
        val src = BytesMediaSource(ByteArray(10) { it.toByte() })
        assertEquals(10L, src.size)
        val buf = ByteArray(8)
        assertEquals(4, src.readAt(6, buf, 0, 8))
        assertEquals(listOf<Byte>(6, 7, 8, 9), buf.take(4))
        assertEquals(8, src.readAt(0, buf, 0, 8))
        assertEquals(-1, src.readAt(10, buf, 0, 8))
        assertEquals(-1, src.readAt(-1, buf, 0, 8))
        src.close()
    }

    @Test fun aSavedVoiceNoteStaysEncryptedOnDiskAndReadsBackInMemoryForTheBridge() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        AtRest.resetForTests()
        val note = VoiceNotes.save(ctx, "note_bridge.mp3", mp3 + ByteArray(2000) { 7 })
        assertTrue(FileCipher.isEncrypted(note.readBytes()))
        val bytes = VoiceNotes.read(ctx, note)
        assertEquals(AudioBridge.Kind.MP3, AudioBridge.sniff(bytes))
        assertNotNull(AudioBridge.mmsAttachment(bytes))
        assertTrue("reading for a send writes no readable copy", !File(ctx.cacheDir, "received_attachment_shares/voice").exists() ||
            File(ctx.cacheDir, "received_attachment_shares/voice").listFiles().isNullOrEmpty())
        note.delete()
    }
}
