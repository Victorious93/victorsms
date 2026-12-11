package com.victorious.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Pins [Threading]: the thread key precedence, subject normalisation, and the headers a reply carries. */
class ThreadingTest {
    private fun msg(
        id: String? = null, irt: String? = null, refs: List<String> = emptyList(), subject: String = "Hello",
    ) = MailMessage("acct", "INBOX", 1L, id, irt, refs, emptyList(), emptyList(), emptyList(), emptyList(), subject, 0L, null, null, emptyList(), false)

    @Test fun normSubjectStripsReplyAndForwardPrefixesInAnyCase() {
        assertEquals("hi", Threading.normSubject("Re: Hi"))
        assertEquals("hi", Threading.normSubject("RE: re: Fwd: Hi"))
        assertEquals("hi", Threading.normSubject("AW: SV: FW: Hi"))
        assertEquals("hi", Threading.normSubject("Re[2]: Hi"))
        assertEquals("hi", Threading.normSubject("  Re : Hi  "))
    }

    @Test fun normSubjectKeepsWordsThatMerelyStartWithAPrefix() {
        assertEquals("reunion: plan", Threading.normSubject("Reunion: plan"))
        assertEquals("re", Threading.normSubject("Re"))
        assertEquals("hi re: there", Threading.normSubject("Hi Re: there"))   // only a leading run is stripped
    }

    @Test fun keyPrefersFirstReferenceThenInReplyToThenOwnMessageId() {
        assertEquals("<root>", Threading.key(msg(id = "<c>", irt = "<b>", refs = listOf("<root>", "<b>"))))
        assertEquals("<b>", Threading.key(msg(id = "<c>", irt = "<b>")))
        assertEquals("<c>", Threading.key(msg(id = "<c>")))
    }

    @Test fun keyTrimsWhitespaceAroundIds() {
        assertEquals("<root>", Threading.key(msg(refs = listOf("  <root>  "))))
        assertEquals("<b>", Threading.key(msg(irt = " <b> ")))
        assertEquals("<c>", Threading.key(msg(id = "<c>\r\n")))
    }

    @Test fun keyFallsBackToNormalisedSubjectOnlyWhenNoIdsExist() {
        assertEquals("subj:status", Threading.key(msg(subject = "Re: Status")))
        assertEquals(Threading.key(msg(subject = "Status")), Threading.key(msg(subject = "FWD: status")))
    }

    @Test fun threadKeyPropertyDelegatesToThreading() {
        val m = msg(id = "<c>", irt = "<b>")
        assertEquals(Threading.key(m), m.threadKey)
    }

    @Test fun replyHeadersAppendParentIdToParentReferences() {
        val (irt, refs) = Threading.replyHeaders(msg(id = "<c>", refs = listOf("<a>", "<b>")))
        assertEquals("<c>", irt)
        assertEquals(listOf("<a>", "<b>", "<c>"), refs)
    }

    @Test fun replyHeadersDoNotRepeatAnIdAlreadyInReferences() {
        val (_, refs) = Threading.replyHeaders(msg(id = "<b>", refs = listOf("<a>", "<b>")))
        assertEquals(listOf("<a>", "<b>"), refs)
    }

    @Test fun replyHeadersKeepOnlyTheLast20References() {
        val many = (1..25).map { "<r$it>" }
        val (_, refs) = Threading.replyHeaders(msg(id = "<p>", refs = many))
        assertEquals(20, refs.size)
        assertEquals("<p>", refs.last())
        assertEquals("<r7>", refs.first())   // 25 refs + parent = 26; the oldest 6 are dropped
    }

    @Test fun replyHeadersToAParentWithoutAMessageIdHaveNoInReplyTo() {
        val (irt, refs) = Threading.replyHeaders(msg(id = null, refs = listOf("<a>")))
        assertNull(irt)
        assertEquals(listOf("<a>"), refs)
    }
}
