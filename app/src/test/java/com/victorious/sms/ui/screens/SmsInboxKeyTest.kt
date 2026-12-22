package com.victorious.sms.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Test

class SmsInboxKeyTest {
    @Test fun threadKeyMatchesInboxEntry() {
        assertEquals("sms:42", smsInboxKey(42))
        assertEquals(smsInboxKey(7), InboxEntry.Sms(com.victorious.sms.sms.SmsThread(7, "+15550100", "hi", 0L, false)).key)
    }

    @Test fun matrixKeyMatchesInboxEntry() {
        assertEquals("mx:@a:hs:!r:hs", matrixInboxKey("@a:hs", "!r:hs"))
    }

    @Test fun mailKeyMatchesInboxEntryKey() {
        val key = com.victorious.mail.ConversationKey(com.victorious.mail.Transport.EMAIL, "acc|1", "t|9")
        assertEquals("mail:" + key.encode(), mailInboxKey("acc|1", "t|9"))
    }
}
