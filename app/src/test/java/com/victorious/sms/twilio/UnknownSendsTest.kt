package com.victorious.sms.twilio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class UnknownSendsTest {
    private var stored = emptySet<String>()
    private var time = 1_800_000_000_000L
    private val sends = UnknownSends({ stored }, { stored = it }, { time })
    private val from = "+15550100001"
    private val to = "+15550100002"

    private fun known(body: String = "running late") = sends.contains(from, to, body, null)

    private fun send(body: String = "running late", action: () -> Unit) = sends.track(from, to, body, null, action)

    private fun lose(body: String = "running late") {
        assertThrows(TwilioUnknownOutcome::class.java) { send(body) { throw TwilioUnknownOutcome() } }
    }

    @Test fun anUnknownOutcomeIsRememberedForThatMessageOnly() {
        lose()
        assertTrue(known())
        assertFalse(known("running later"))
        assertFalse(sends.contains(from, "+15550100003", "running late", null))
        assertFalse(sends.contains(from, to, "running late", "https://example.org/a.jpg"))
        assertTrue("formatting of a number does not matter", sends.contains(from, "+1 (555) 010-0002", "running late", null))
        assertTrue("survives a restart", UnknownSends({ stored }, { stored = it }, { time }).contains(from, to, "running late", null))
    }

    @Test fun theRecordExistsWhileTheRequestIsOut() {
        send { assertTrue(known()) }
        assertFalse("answered, so forgotten", known())
    }

    @Test fun aDefiniteFailureLeavesNothingButKeepsAnEarlierUnknown() {
        assertThrows(IOException::class.java) { send { throw IOException("no route") } }
        assertFalse(known())
        lose()
        assertThrows(TwilioException::class.java) { send { throw TwilioException(400, "bad number") } }
        assertTrue(known())
        send {}
        assertFalse("a later accepted send clears it", known())
    }

    @Test fun nothingReadableIsStoredAndOldOrExcessEntriesGo() {
        lose()
        val entry = stored.single()
        assertFalse(entry.contains("running") || entry.contains("5550100002"))
        time += UnknownSends.KEEP_MS + 1
        assertFalse(known())
        repeat(UnknownSends.MAX_ENTRIES + 5) { time++; lose("message $it") }
        assertEquals(UnknownSends.MAX_ENTRIES, stored.size)
        assertFalse(known("message 0"))
        assertTrue(known("message ${UnknownSends.MAX_ENTRIES + 4}"))
    }
}
