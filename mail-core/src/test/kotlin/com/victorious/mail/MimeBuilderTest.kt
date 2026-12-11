package com.victorious.mail

import jakarta.mail.Message
import jakarta.mail.internet.MimeMultipart
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

/** Pins [MimeBuilder] with no network: recipients, Bcc handling, header-injection refusal, threading headers, attachments. */
class MimeBuilderTest {
    private val cfg = ServerConfig("h", 465, Security.SSL_TLS, Auth.Password("u", "p"))
    private val acct = MailAccount("acct", "me@example.test", "Me", cfg, cfg)
    private val session = Net.session("smtp", cfg)

    private fun draft(
        to: List<Addr> = listOf(Addr("you@example.test", "You")),
        cc: List<Addr> = emptyList(),
        bcc: List<Addr> = emptyList(),
        subject: String = "Hi",
        body: String = "Hello",
        attachments: List<AttachmentData> = emptyList(),
        inReplyTo: String? = null,
        references: List<String> = emptyList(),
        messageId: String? = null,
    ) = Draft(id = "d1", accountId = "acct", to = to, cc = cc, bcc = bcc, subject = subject, body = body, attachments = attachments,
        inReplyTo = inReplyTo, references = references, messageId = messageId)

    private fun raw(m: jakarta.mail.internet.MimeMessage) = ByteArrayOutputStream().also { m.writeTo(it) }.toString(Charsets.ISO_8859_1)

    @Test fun plainDraftHasFromToSubjectAndTextBody() {
        val m = MimeBuilder.build(session, acct, draft())
        assertEquals("Me <me@example.test>", m.from.single().toString())
        assertEquals("You <you@example.test>", m.getRecipients(Message.RecipientType.TO).single().toString())
        assertEquals("Hi", m.subject)
        assertEquals("Hello", m.content.toString().trim())
    }

    @Test fun bccIsAnEnvelopeRecipientButNeverAWrittenHeader() {
        val m = MimeBuilder.build(session, acct, draft(bcc = listOf(Addr("secret@example.test"))))
        assertEquals("secret@example.test", m.getRecipients(Message.RecipientType.BCC).single().toString())
        // SMTPTransport.sendMessage serialises with ignore list {"Bcc","Content-Length"}; with that list the address must not appear.
        val out = ByteArrayOutputStream().also { m.writeTo(it, arrayOf("Bcc", "Content-Length")) }.toString(Charsets.ISO_8859_1)
        assertTrue(!out.contains("secret@example.test"))
    }

    @Test fun ccIsWrittenAsAHeader() {
        val m = MimeBuilder.build(session, acct, draft(cc = listOf(Addr("cc@example.test"))))
        assertTrue(raw(m).contains("cc@example.test"))
    }

    @Test fun aDraftWithOnlyBccIsAllowedAndOneWithNoRecipientsIsRefused() {
        MimeBuilder.build(session, acct, draft(to = emptyList(), bcc = listOf(Addr("b@example.test"))))
        assertThrows(IllegalArgumentException::class.java) { MimeBuilder.build(session, acct, draft(to = emptyList())) }
    }

    @Test fun lineBreaksInSubjectOrAddressAreRefused() {
        for (bad in listOf("a\nb", "a\rb", "x\r\nBcc: evil@example.test")) {
            assertThrows(IllegalArgumentException::class.java) { MimeBuilder.build(session, acct, draft(subject = bad)) }
        }
        assertThrows(IllegalArgumentException::class.java) { MimeBuilder.build(session, acct, draft(to = listOf(Addr("a@example.test\nBcc: x@example.test")))) }
        assertThrows(IllegalArgumentException::class.java) { MimeBuilder.build(session, acct, draft(cc = listOf(Addr("a@example.test\r")))) }
    }

    @Test fun suppliedMessageIdIsKeptAndOtherwiseOneIsGeneratedOnTheSenderDomain() {
        assertEquals("<fixed@example.test>", MimeBuilder.build(session, acct, draft(messageId = "<fixed@example.test>")).messageID)
        val a = MimeBuilder.build(session, acct, draft()).messageID
        val b = MimeBuilder.build(session, acct, draft()).messageID
        assertTrue(a, a.startsWith("<") && a.endsWith("@example.test>"))
        assertTrue("generated ids must differ", a != b)
    }

    @Test fun threadingHeadersAreWrittenOnlyWhenPresent() {
        val plain = MimeBuilder.build(session, acct, draft())
        assertNull(plain.getHeader("In-Reply-To"))
        assertNull(plain.getHeader("References"))
        val reply = MimeBuilder.build(session, acct, draft(inReplyTo = "<c@x>", references = listOf("<a@x>", "<b@x>", "<c@x>")))
        assertEquals("<c@x>", reply.getHeader("In-Reply-To").single())
        assertEquals("<a@x> <b@x> <c@x>", reply.getHeader("References").single())
    }

    @Test fun replyToComesFromTheAccountOnly() {
        // Without an explicit Reply-To, Jakarta Mail reports the From address.
        assertEquals("me@example.test", MimeBuilder.build(session, acct, draft()).replyTo.single().toString().substringAfter('<').substringBefore('>'))
        assertNull(MimeBuilder.build(session, acct, draft()).getHeader("Reply-To"))
        val withReplyTo = MimeBuilder.build(session, acct.copy(replyTo = "desk@example.test"), draft())
        assertEquals("desk@example.test", withReplyTo.replyTo.single().toString())
    }

    @Test fun nonAsciiSubjectNameAndBodySurviveTheRoundTrip() {
        val m = MimeBuilder.build(session, acct, draft(to = listOf(Addr("you@example.test", "Zoë")), subject = "Café ☕", body = "naïve — 日本語"))
        assertEquals("Café ☕", m.subject)
        assertTrue(m.getRecipients(Message.RecipientType.TO).single().let { (it as jakarta.mail.internet.InternetAddress).toUnicodeString() }.contains("Zoë"))
        assertEquals("naïve — 日本語", m.content.toString().trim())
        assertTrue("headers must be encoded, not raw UTF-8", raw(m).substringBefore("\r\n\r\n").all { it.code < 128 })
    }

    @Test fun attachmentsMakeAMixedMultipartWithTheBodyFirstAndBytesIntact() {
        val bytes = ByteArray(300) { (it * 7).toByte() }
        val m = MimeBuilder.build(session, acct, draft(attachments = listOf(AttachmentData("a.bin", "application/octet-stream", bytes), AttachmentData("n.txt", "text/plain", "note".toByteArray()))))
        assertTrue(m.contentType, m.contentType.startsWith("multipart/mixed"))
        val mp = m.content as MimeMultipart
        assertEquals(3, mp.count)
        assertEquals("Hello", mp.getBodyPart(0).content.toString().trim())
        assertEquals("a.bin", mp.getBodyPart(1).fileName)
        assertEquals("attachment", mp.getBodyPart(1).disposition)
        assertArrayEquals(bytes, mp.getBodyPart(1).inputStream.readBytes())
        assertEquals("n.txt", mp.getBodyPart(2).fileName)
    }
}
