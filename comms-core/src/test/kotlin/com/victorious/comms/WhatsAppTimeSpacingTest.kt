package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

/**
 * WhatsApp exports from newer phones put a narrow no-break space (U+202F) or a no-break space (U+00A0)
 * between the time and "AM"/"PM", and some locales write "p. m.". Every fixture is synthetic.
 */
class WhatsAppTimeSpacingTest {
    private val utc = ParseOptions(zone = ZoneOffset.UTC)
    private fun parse(text: String) = WhatsAppTextImporter().parse(ImportInput("WhatsApp Chat with Sam.txt", text.toByteArray()), utc)
    private fun sniff(text: String) = WhatsAppTextImporter().sniff(ImportInput("chat.txt", text.toByteArray()))

    private fun check(text: String, firstMs: String, secondMs: String) {
        assertEquals("sniff", 85, sniff(text))
        val r = parse(text)
        assertTrue(r.errors.toString(), r.errors.isEmpty())
        assertEquals(2, r.messages.size)
        assertEquals(Instant.parse(firstMs).toEpochMilli(), r.messages[0].ts)
        assertEquals(Instant.parse(secondMs).toEpochMilli(), r.messages[1].ts)
        assertEquals("Sam", r.messages[0].sender)
        assertEquals("hello", r.messages[0].body)
    }

    @Test fun androidNarrowNoBreakSpaceBeforePm() =
        check("12/31/23, 9:41\u202FPM - Sam: hello\n12/31/23, 9:42\u202FPM - Alex: hi\n", "2023-12-31T21:41:00Z", "2023-12-31T21:42:00Z")

    @Test fun androidNoBreakSpaceBeforeAm() =
        check("12/31/23, 9:41\u00A0AM - Sam: hello\n12/31/23, 9:42\u00A0AM - Alex: hi\n", "2023-12-31T09:41:00Z", "2023-12-31T09:42:00Z")

    @Test fun iosNarrowNoBreakSpaceBeforePm() =
        check("[12/31/23, 9:41:05\u202FPM] Sam: hello\n[12/31/23, 9:42:06\u202FPM] Alex: hi\n", "2023-12-31T21:41:05Z", "2023-12-31T21:42:06Z")

    @Test fun spanishDottedMeridiemWithSpaces() =
        check("31/12/23, 9:41 p. m. - Sam: hello\n31/12/23, 9:42 p. m. - Alex: hi\n", "2023-12-31T21:41:00Z", "2023-12-31T21:42:00Z")

    @Test fun spanishDottedMeridiemWithNoBreakSpaces() =
        check("31/12/23, 9:41\u202Fp.\u00A0m. - Sam: hello\n31/12/23, 9:42\u202Fp.\u00A0m. - Alex: hi\n", "2023-12-31T21:41:00Z", "2023-12-31T21:42:00Z")
}
