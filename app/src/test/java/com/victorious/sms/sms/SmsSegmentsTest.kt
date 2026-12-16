package com.victorious.sms.sms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** SMS part estimate for the compose screen (provider audit gap 5). Plain JVM; nothing is sent. */
class SmsSegmentsTest {
    @Test fun gsmTextsSplitAt160Then153() {
        assertEquals(SmsSegments.Info(1, false, 0), SmsSegments.info("a".repeat(160)))
        assertEquals(SmsSegments.Info(2, false, 145), SmsSegments.info("a".repeat(161)))
        assertEquals(SmsSegments.Info(2, false, 0), SmsSegments.info("a".repeat(306)))
        assertEquals(3, SmsSegments.info("a".repeat(307)).parts)
        assertEquals("1,600 characters", 11, SmsSegments.info("a".repeat(1600)).parts)
    }

    @Test fun extensionCharactersCountTwice() {
        assertEquals(SmsSegments.Info(1, false, 0), SmsSegments.info("€".repeat(80)))
        assertEquals(2, SmsSegments.info("€".repeat(81)).parts)
    }

    @Test fun anyOtherCharacterSwitchesTheWholeTextToUnicode() {
        assertEquals(SmsSegments.Info(1, true, 0), SmsSegments.info("ç".repeat(70)))
        assertEquals(SmsSegments.Info(2, true, 63), SmsSegments.info("ç".repeat(71)))
        assertTrue(SmsSegments.info("hi 😀").unicode)
        assertEquals("an emoji is two UTF-16 units", 67, SmsSegments.info("a".repeat(1) + "😀").leftInPart)
    }

    @Test fun theLabelStaysQuietUntilItMatters() {
        assertNull(SmsSegments.label("", false))
        assertNull(SmsSegments.label("see you at 8", false))
        assertEquals("15 characters left in this SMS", SmsSegments.label("a".repeat(145), false))
        val two = SmsSegments.label("a".repeat(200), billedPerPart = true)!!
        assertTrue(two.startsWith("Sends as 2 SMS parts"))
        assertTrue(two.contains("Twilio bills each part"))
        assertFalse(SmsSegments.label("a".repeat(200), billedPerPart = false)!!.contains("Twilio"))
        assertTrue(SmsSegments.label("ç".repeat(100), false)!!.contains("emoji"))
        assertTrue(SmsSegments.label("a".repeat(1600), false)!!.contains("MMS"))
    }
}
