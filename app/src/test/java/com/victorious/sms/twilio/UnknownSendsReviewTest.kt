package com.victorious.sms.twilio

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reviewing alias sends with no known outcome (provider audit gap 4). Plain JVM; no Twilio account, nothing is sent. */
class UnknownSendsReviewTest {
    private var stored = emptySet<String>()
    private var time = 1_800_000_000_000L
    private val sends = UnknownSends({ stored }, { stored = it }, { time })
    private val from = "+15550100001"
    private val to = "+15550100002"

    private fun lose(body: String, media: String? = null) {
        assertThrows(TwilioUnknownOutcome::class.java) { sends.track(from, to, body, media) { throw TwilioUnknownOutcome() } }
    }

    @Test fun countFollowsTheEntries() {
        assertEquals(0, sends.count())
        lose("one"); lose("two")
        assertEquals(2, sends.count())
        time += UnknownSends.KEEP_MS + 1
        assertEquals(0, sends.count())
    }

    @Test fun aMatchingSentMessageClearsOnlyThatEntry() {
        lose("running late")
        lose("see you at 8")
        val cleared = sends.resolve(listOf(SentMessage(from, "+1 (555) 010-0002", "running late", time + 2_000)))
        assertEquals(1, cleared)
        assertFalse(sends.contains(from, to, "running late", null))
        assertTrue(sends.contains(from, to, "see you at 8", null))
    }

    @Test fun anOlderCopyOfTheSameTextDoesNotCount() {
        lose("ok")
        val old = time - UnknownSends.CLOCK_SKEW_MS - 1
        assertEquals(0, sends.resolve(listOf(SentMessage(from, to, "ok", old))))
        assertTrue(sends.contains(from, to, "ok", null))
        assertEquals("small clock differences are allowed", 1,
            sends.resolve(listOf(SentMessage(from, to, "ok", time - UnknownSends.CLOCK_SKEW_MS + 1))))
    }

    @Test fun pictureMessagesAndChangedTextsStayUnknown() {
        lose("photo", "https://example.org/a.jpg")
        lose("smart “quotes”")
        val cleared = sends.resolve(listOf(
            SentMessage(from, to, "photo", time),
            SentMessage(from, to, "smart \"quotes\"", time),
            SentMessage("+15550100009", to, "smart “quotes”", time),
        ))
        assertEquals(0, cleared)
        assertEquals(2, sends.count())
    }

    @Test fun clearEmptiesTheList() {
        lose("a"); lose("b")
        sends.clear()
        assertEquals(0, sends.count())
        assertTrue(stored.isEmpty())
    }

    @Test fun theSentListKeepsOnlyOutboundTextFromTheAlias() {
        fun row(direction: String, from: String, to: String, body: Any, media: String, created: Any) = JSONObject()
            .put("direction", direction).put("from", from).put("to", to).put("body", body)
            .put("num_media", media).put("date_created", created)
        val page = JSONObject().put("messages", JSONArray()
            .put(row("outbound-api", from, to, "running late", "0", "Tue, 15 Dec 2026 03:30:00 +0000"))
            .put(row("inbound", to, from, "reply", "0", "Tue, 15 Dec 2026 03:31:00 +0000"))
            .put(row("outbound-api", from, to, "photo", "1", "Tue, 15 Dec 2026 03:32:00 +0000"))
            .put(row("outbound-api", "+15550100009", to, "other alias", "0", "Tue, 15 Dec 2026 03:33:00 +0000"))
            .put(row("outbound-api", from, to, JSONObject.NULL, "0", JSONObject.NULL)))
        val sent = sentMessages(from, page)
        assertEquals(listOf("running late", ""), sent.map { it.body })
        assertEquals(1_797_305_400_000L, sent[0].timeMs)
        assertEquals("no readable time never clears anything", 0L, sent[1].timeMs)
        assertTrue(sentMessages(from, JSONObject()).isEmpty())
    }
}
