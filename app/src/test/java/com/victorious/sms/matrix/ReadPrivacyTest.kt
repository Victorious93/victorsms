package com.victorious.sms.matrix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Read receipts and typing in Matrix chats (plain JVM; no homeserver). */
class ReadPrivacyTest {
    private val me = "@victor:example.org"

    @Test fun privateReceiptsUnlessTheOwnerSharesReadState() {
        assertEquals(ReadPrivacy.Receipt.PRIVATE, ReadPrivacy.receiptFor(false))
        assertEquals(ReadPrivacy.Receipt.PUBLIC, ReadPrivacy.receiptFor(true))
    }

    @Test fun theTypingLineLeavesOutTheOwnerAndUsesNames() {
        assertNull(ReadPrivacy.typingLine(emptyList(), me))
        assertNull(ReadPrivacy.typingLine(listOf(me), me))
        assertEquals("Alex is typing…", ReadPrivacy.typingLine(listOf(me, "@alex:example.org"), me, mapOf("@alex:example.org" to "Alex")))
        assertEquals("whatsapp_123 is typing…", ReadPrivacy.typingLine(listOf("@whatsapp_123:example.org"), me))
        assertEquals("Alex and sam are typing…",
            ReadPrivacy.typingLine(listOf("@alex:example.org", "@sam:example.org", "@alex:example.org"), me, mapOf("@alex:example.org" to "Alex")))
        assertEquals("3 people are typing…", ReadPrivacy.typingLine(listOf("@a:x.org", "@b:x.org", "@c:x.org"), me))
    }

    @Test fun typingNoticesOnlyWhenSharedAndNotTooOften() {
        assertFalse("off by default means never", ReadPrivacy.shouldSendTyping(false, "hello", 0, 100_000))
        assertFalse(ReadPrivacy.shouldSendTyping(true, "   ", 0, 100_000))
        assertTrue(ReadPrivacy.shouldSendTyping(true, "h", 0, 100_000))
        assertFalse(ReadPrivacy.shouldSendTyping(true, "he", 100_000, 100_000 + ReadPrivacy.TYPING_REFRESH_MS - 1))
        assertTrue(ReadPrivacy.shouldSendTyping(true, "hel", 100_000, 100_000 + ReadPrivacy.TYPING_REFRESH_MS))
    }
}
