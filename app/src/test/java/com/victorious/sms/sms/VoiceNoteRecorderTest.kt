package com.victorious.sms.sms

import org.junit.Assert.*
import org.junit.Test

class VoiceNoteRecorderTest {
    @Test fun validAmrCanEnterExistingReviewedMmsEncoder() {
        val bytes = "#!AMR\n".toByteArray(Charsets.US_ASCII) + byteArrayOf(0x3c, 0)
        assertTrue(VoiceNoteRecorder.isAmr(bytes))
        val packet = MmsSendPdu.encodeMedia(
            "+15551234567", "recording-test", "", listOf(MmsSendPdu.Media("audio/amr", bytes)), 100_000,
        )
        val parsed = MmsRetrieve.parse(packet.copyOf().apply { this[1] = 0x84.toByte() })!!
        assertEquals("audio/amr", parsed.parts.single().contentType)
        assertArrayEquals(bytes, parsed.parts.single().data)
    }

    @Test fun emptyTruncatedAndOtherFormatRecordingsAreRejected() {
        assertFalse(VoiceNoteRecorder.isAmr(byteArrayOf()))
        assertFalse(VoiceNoteRecorder.isAmr("#!AMR\n".toByteArray()))
        assertFalse(VoiceNoteRecorder.isAmr("#!AMR-WB\n".toByteArray()))
        assertFalse(VoiceNoteRecorder.isAmr("RIFFxxxxWAVE".toByteArray()))
    }
}
