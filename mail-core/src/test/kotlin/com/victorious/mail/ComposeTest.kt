package com.victorious.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pins [Compose]: reply recipient selection, own-address filtering, header carry-over, and forward drafts. */
class ComposeTest {
    private val cfg = ServerConfig("h", 993, Security.SSL_TLS, Auth.Password("u", "p"))
    private val me = MailAccount("acct", "Me@Example.test", "Me", cfg, cfg)

    private fun msg(
        from: List<Addr> = listOf(Addr("alice@example.test")), replyTo: List<Addr> = emptyList(),
        to: List<Addr> = listOf(Addr("me@example.test")), cc: List<Addr> = emptyList(),
        subject: String = "Hello", id: String? = "<p1@x>", refs: List<String> = emptyList(),
        text: String? = "body", att: List<AttachmentData> = emptyList(),
    ) = MailMessage("acct", "INBOX", 1L, id, null, refs, from, replyTo, to, cc, subject, 0L, text, null, att, false)

    @Test fun replyGoesToFromAndCarriesThreadingHeaders() {
        val d = Compose.reply(msg(refs = listOf("<root@x>")), me, "hi", all = false, id = "d1")
        assertEquals(listOf("alice@example.test"), d.to.map { it.address })
        assertTrue(d.cc.isEmpty())
        assertEquals("<p1@x>", d.inReplyTo)
        assertEquals(listOf("<root@x>", "<p1@x>"), d.references)
        assertEquals("acct", d.accountId)
        assertEquals("hi", d.body)
    }

    @Test fun replyPrefersReplyToOverFrom() {
        val d = Compose.reply(msg(replyTo = listOf(Addr("list@example.test"))), me, "x", false, "d")
        assertEquals(listOf("list@example.test"), d.to.map { it.address })
    }

    @Test fun replyAllAddsToAndCcMinusSelfCaseInsensitivelyAndDeduplicated() {
        val parent = msg(
            to = listOf(Addr("ME@example.test"), Addr("bob@example.test")),
            cc = listOf(Addr("Bob@Example.test"), Addr("carol@example.test"), Addr("alice@example.test")),
        )
        val d = Compose.reply(parent, me, "x", all = true, id = "d")
        assertEquals(listOf("alice@example.test"), d.to.map { it.address })
        assertEquals(listOf("bob@example.test", "carol@example.test"), d.cc.map { it.address })
    }

    @Test fun replyAllWithReplyToAlsoCopiesTheOriginalSender() {
        val parent = msg(replyTo = listOf(Addr("list@example.test")), to = listOf(Addr("me@example.test")))
        val d = Compose.reply(parent, me, "x", all = true, id = "d")
        assertEquals(listOf("list@example.test"), d.to.map { it.address })
        assertEquals(listOf("alice@example.test"), d.cc.map { it.address })
    }

    @Test fun replyToOwnMessageKeepsTheRecipientRatherThanEmptyTo() {
        val d = Compose.reply(msg(from = listOf(Addr("me@example.test"))), me, "x", false, "d")
        assertEquals(listOf("me@example.test"), d.to.map { it.address })
    }

    @Test fun replyWithoutMessageIdHasNoInReplyTo() {
        val d = Compose.reply(msg(id = null), me, "x", false, "d")
        assertNull(d.inReplyTo)
        assertTrue(d.references.isEmpty())
    }

    @Test fun forwardStartsNewThreadWithQuotedHeadersAndAttachments() {
        val a = AttachmentData("f.txt", "text/plain", byteArrayOf(1))
        val p = msg(subject = "Plans", att = listOf(a), text = "original")
        val d = Compose.forward(p, me, listOf(Addr("dave@example.test")), "fyi", "f1")
        assertEquals("Fwd: Plans", d.subject)
        assertNull(d.inReplyTo); assertTrue(d.references.isEmpty())
        assertEquals(listOf(a), d.attachments)
        assertTrue(d.body.startsWith("fyi\n\n---------- Forwarded message ----------\n"))
        assertTrue(d.body.contains("From: alice@example.test"))
        assertTrue(d.body.contains("Subject: Plans"))
        assertTrue(d.body.endsWith("original"))
        assertTrue(Compose.forward(p, me, emptyList(), "", "f2", includeAttachments = false).attachments.isEmpty())
    }

    @Test fun forwardWithNullTextQuotesEmptyBody() {
        val d = Compose.forward(msg(text = null), me, emptyList(), "n", "f")
        assertTrue(d.body.endsWith("\n\n"))
    }

    @Test fun prefixesAreNotDoubledAndAreCaseInsensitive() {
        assertEquals("Re: Hi", Compose.rePrefix("Hi"))
        assertEquals("RE: Hi", Compose.rePrefix("RE: Hi"))
        assertEquals("  re : Hi", Compose.rePrefix("  re : Hi"))
        assertEquals("Fwd: Hi", Compose.fwdPrefix("Hi"))
        assertEquals("fw: Hi", Compose.fwdPrefix("fw: Hi"))
        assertEquals("Fwd: Reunion", Compose.fwdPrefix("Reunion"))
    }
}
