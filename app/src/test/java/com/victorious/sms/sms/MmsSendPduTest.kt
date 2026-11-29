package com.victorious.sms.sms

import org.junit.Assert.*
import org.junit.Test

class MmsSendPduTest {
    private val image = MmsSendPdu.Image("image/jpeg", byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xd9.toByte()))
    private fun encode(caption: String = "hello ✓", images: List<MmsSendPdu.Image> = listOf(image), limit: Int = 100_000) =
        MmsSendPdu.encode("+15551234567", "test-1", caption, images, limit)

    @Test fun mandatoryHeadersAndPayloadRoundTripThroughExistingMultipartDecoder() {
        val packet = encode()
        assertEquals(0x8c, packet[0].toInt() and 0xff)
        assertEquals(0x80, packet[1].toInt() and 0xff)
        // The multipart representation is shared by send.req and retrieve.conf.
        // Change only the type marker for structural testing; this is not a carrier acceptance test.
        val decoded = MmsRetrieve.parse(packet.copyOf().apply { this[1] = 0x84.toByte() })!!
        assertEquals("test-1", decoded.transactionId)
        assertEquals(listOf("+15551234567"), decoded.to)
        assertEquals("application/vnd.wap.multipart.mixed", decoded.contentType)
        assertEquals(2, decoded.parts.size)
        assertEquals("hello ✓", decoded.parts[0].text())
        assertEquals(106, decoded.parts[0].charset)
        assertEquals("image/jpeg", decoded.parts[1].contentType)
        assertArrayEquals(image.bytes, decoded.parts[1].data)
    }

    @Test fun multipleImagesUseDistinctNamesAndCorrectMultiByteLengths() {
        val larger = image.copy(bytes = image.bytes + ByteArray(300) { it.toByte() })
        val packet = encode("", listOf(image, larger))
        val decoded = MmsRetrieve.parse(packet.copyOf().apply { this[1] = 0x84.toByte() })!!
        assertEquals(listOf("image-1.jpg", "image-2.jpg"), decoded.parts.map { it.name })
        assertArrayEquals(larger.bytes, decoded.parts[1].data)
    }

    @Test fun refusesInvalidRecipientHeaderInjectionAndUnsupportedData() {
        for (recipient in listOf("", "+15551234567,+15557654321", "123\n456", "abc")) {
            assertTrue(runCatching { MmsSendPdu.encode(recipient, "test", "", listOf(image), 1000) }.isFailure)
        }
        assertTrue(runCatching { MmsSendPdu.encode("12345", "bad\u0000id", "", listOf(image), 1000) }.isFailure)
        assertTrue(runCatching { encode(images = listOf(image.copy(mime = "application/pdf"))) }.isFailure)
        assertTrue(runCatching { encode(images = listOf(image.copy(bytes = byteArrayOf(1, 2, 3)))) }.isFailure)
        assertTrue(runCatching { encode(images = emptyList()) }.isFailure)
        assertTrue(runCatching { encode(images = List(9) { image }) }.isFailure)
    }

    @Test fun sizeLimitIncludesHeadersAndCaption() {
        val exact = encode().size
        assertEquals(exact, encode(limit = exact).size)
        assertTrue(runCatching { encode(limit = exact - 1) }.isFailure)
        assertTrue(runCatching { encode(caption = "x".repeat(16 * 1024 + 1)) }.isFailure)
    }
}
