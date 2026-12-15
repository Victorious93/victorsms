package com.victorious.sms.assist

import android.media.MediaMetadataRetriever
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Emulator or device: the real media framework reads audio through the in-memory source used for received Matrix audio. Synthetic silence only; no speaker is needed. */
@RunWith(AndroidJUnit4::class)
class AudioBridgeInstrumentedTest {
    private fun silentWav(millis: Int): ByteArray {
        val rate = 8000
        val data = rate * millis / 1000 * 2
        val b = ByteBuffer.allocate(44 + data).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + data).put("WAVE".toByteArray()).put("fmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(data)
        return b.array()
    }

    @Test fun theMediaFrameworkReadsAudioFromTheInMemorySource() {
        val wav = silentWav(1000)
        assertEquals(AudioBridge.Kind.WAV, AudioBridge.sniff(wav))
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(BytesMediaSource(wav))
            val ms = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
            assertTrue("duration was " + ms, ms in 900..1100)
            assertEquals("0:01", AudioBridge.durationLabel(ms))
        } finally { r.release() }
    }

    @Test fun garbageIsNotPlayableAudioAndIsRefusedBeforeItGetsThatFar() {
        val junk = ByteArray(500) { (it * 31).toByte() }
        assertTrue(AudioBridge.sniff(junk) == null)
        assertTrue(AudioBridge.forMatrix(junk) is AudioBridge.Check.No)
    }
}
