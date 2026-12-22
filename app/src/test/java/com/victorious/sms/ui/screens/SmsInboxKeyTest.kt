package com.victorious.sms.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Test

class SmsInboxKeyTest {
    @Test fun threadKeyMatchesInboxEntry() {
        assertEquals("sms:42", smsInboxKey(42))
        assertEquals(smsInboxKey(7), InboxEntry.Sms(com.victorious.sms.sms.SmsThread(7, "+15550100", "hi", 0L, false)).key)
    }
}
