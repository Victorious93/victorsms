package com.victorious.sms.sms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SmsAlertDetailsTest {
    @Test fun previewFoldsSpaceAndDropsControlCharacters() {
        assertEquals("On my way, 10 min", SmsAlertDetails.preview("  On my\tway,  10 min\u0007 ", mms = false))
        assertEquals("a\n\nb", SmsAlertDetails.preview("a\n\n\n\nb", mms = false))
    }

    @Test fun longTextIsCutAndPictureMessagesAreNamed() {
        val p = SmsAlertDetails.preview("x".repeat(500), mms = false)
        assertEquals(SmsAlertDetails.MAX_PREVIEW, p.length)
        assertEquals('…', p.last())
        assertEquals("Picture message", SmsAlertDetails.preview("ignored", mms = true))
        assertEquals("Empty message", SmsAlertDetails.preview(" \u0000 ", mms = false))
    }

    @Test fun blankRepliesAreNeverSent() {
        assertNull(SmsAlertDetails.replyText(null))
        assertNull(SmsAlertDetails.replyText("   \n"))
        assertEquals("Thanks!", SmsAlertDetails.replyText("  Thanks! "))
    }
}
