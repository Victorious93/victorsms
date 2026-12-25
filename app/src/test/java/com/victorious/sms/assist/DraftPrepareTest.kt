package com.victorious.sms.assist

import com.victorious.comms.DraftFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The review screen shows exactly the conversation part of the request that Send to PC sends. */
class DraftPrepareTest {
    private fun prepared(history: List<Pair<Boolean, String>>, label: String): Drafter.Prepared {
        val checked = DraftFilter.filter(history)
        return Drafter.Prepared(
            PcLlm.Destination("http://100.64.0.2:11434", "llama3.1"),
            Drafter.prompt("I write short replies.", DraftFilter.label(label), checked.lines),
            DraftFilter.summary(checked),
            22,
        )
    }

    @Test fun previewIsTheFilteredConversationThatWillBeSent() {
        val p = prepared(listOf(false to "Your code is 482913", false to "call +1 555 201 8899 when free"), "+15552018899")
        val preview = Drafter.previewText(p)
        assertEquals(p.messages.last().content, preview)
        assertTrue(preview.contains(DraftFilter.PLACEHOLDER))
        assertTrue(preview.contains("[phone]"))
        assertFalse(preview.contains("482913"))
        assertFalse(preview.contains("8899"))
        assertTrue(preview.contains("Contact (Contact)"))
        assertEquals("1 message left out (looked like a verification code); 1 phone number or email address masked.", p.filterNote)
    }

    @Test fun thePersonaIsNotInThePreviewButItsLengthIsShown() {
        val p = prepared(listOf(true to "hi"), "Ana")
        assertFalse(Drafter.previewText(p).contains("I write short replies."))
        assertEquals(22, p.personaChars)
        assertTrue(p.messages.first().content.contains("I write short replies."))
    }
}
