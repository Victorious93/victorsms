package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

/** Bad-input behaviour of [SmsBackupXmlImporter]: damaged files give errors, never invented or blank messages. */
class SmsBackupXmlBadInputTest {
    private val utc = ParseOptions(zone = ZoneOffset.UTC)
    private fun parse(xml: String) = SmsBackupXmlImporter().parse(ImportInput("b.xml", xml.toByteArray()), utc)

    @Test fun truncatedFileGivesOneErrorAndNoMessages() {
        val r = parse("""<?xml version="1.0"?><smses count="2"><sms address="1" date="1767614400000" type="1" body="a" /><sms address="1" date=""")
        assertTrue(r.messages.isEmpty())
        assertEquals(1, r.errors.size)
        assertEquals(0, r.errors[0].line)
        assertTrue(r.errors[0].message.startsWith("XML could not be read"))
    }

    @Test fun emptyAndNonXmlFilesGiveAnErrorAndNoMessages() {
        for (text in listOf("", "   ", "not xml at all", "{\"messages\": []}")) {
            val r = parse(text)
            assertTrue("'$text'", r.messages.isEmpty())
            assertEquals("'$text'", 1, r.errors.size)
        }
    }

    @Test fun aDoctypeIsRefusedAndNoMessageSurvives() {
        val r = parse("""<?xml version="1.0"?><!DOCTYPE smses []><smses><sms address="1" date="1767614400000" type="1" body="a" /></smses>""")
        assertTrue(r.messages.isEmpty())
        assertEquals(1, r.errors.size)
    }

    @Test fun smsWithoutDateOrBodyOrWithAnUnreadableDateIsAnErrorByPositionAndTheRestIsKept() {
        val r = parse(
            """<smses><sms address="1" date="1767614400000" type="1" body="first" />
            <sms address="1" type="1" body="no date" />
            <sms address="1" date="1767614460000" type="1" />
            <sms address="1" date="yesterday" type="1" body="bad date" />
            <sms address="1" date="1767614520000" type="2" body="last" /></smses>"""
        )
        assertEquals(listOf("first", "last"), r.messages.map { it.body })
        assertEquals(listOf(2, 3, 4), r.errors.map { it.line })
    }

    @Test fun anUnreadableOrUnknownTypeIsSkippedNotImported() {
        val r = parse(
            """<smses><sms address="1" date="1767614400000" type="x" body="a" />
            <sms address="1" date="1767614460000" body="b" />
            <sms address="1" date="1767614520000" type="9" body="c" /></smses>"""
        )
        assertTrue(r.messages.isEmpty())
        assertTrue(r.errors.isEmpty())
        assertTrue(r.warnings.any { it.contains("3 drafts") })
    }

    @Test fun mmsWithoutADateOrWithAnUnsupportedBoxIsSkipped() {
        val r = parse(
            """<smses><mms address="1" msg_box="1"><parts><part ct="text/plain" text="no date" /></parts></mms>
            <mms address="1" date="1767614400" msg_box="3"><parts><part ct="text/plain" text="draft" /></parts></mms>
            <mms address="1" date="1767614460" msg_box="1"><parts><part ct="text/plain" text="ok" /></parts></mms></smses>"""
        )
        assertEquals(listOf("ok"), r.messages.map { it.body })
        assertEquals(1767614460000L, r.messages[0].ts)
        assertTrue(r.warnings.any { it.contains("2 drafts") })
    }

    @Test fun sniffNeedsTheSmsesRootNearTheStart() {
        val importer = SmsBackupXmlImporter()
        assertEquals(90, importer.sniff(ImportInput("b.xml", "<?xml version=\"1.0\"?><smses count=\"0\"></smses>".toByteArray())))
        assertEquals(0, importer.sniff(ImportInput("b.xml", "<root><sms/></root>".toByteArray())))
        assertEquals(0, importer.sniff(ImportInput("b.xml", ByteArray(0))))
    }
}
