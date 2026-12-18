package com.victorious.mail

import com.icegreen.greenmail.util.GreenMail
import com.icegreen.greenmail.util.GreenMailUtil
import com.icegreen.greenmail.util.ServerSetupTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import javax.net.ssl.SSLContext

/** An incoming attachment over the cap must never be buffered whole; the rest of the message still syncs. */
class AttachmentCapTest {
    @Test fun readCappedBoundaries() {
        val ten = ByteArray(10) { it.toByte() }
        assertArrayEquals(ten, readCapped(ByteArrayInputStream(ten), 10))
        assertNull(readCapped(ByteArrayInputStream(ten), 9))
        assertArrayEquals(ByteArray(0), readCapped(ByteArrayInputStream(ByteArray(0)), 0))
        assertNull(readCapped(ByteArrayInputStream(ByteArray(1)), 0))
    }

    @Test fun readCappedStopsReadingPastTheCap() {
        var read = 0L
        val endless = object : java.io.InputStream() {
            override fun read() = 1.also { read++ }
            override fun read(b: ByteArray, o: Int, l: Int): Int { java.util.Arrays.fill(b, o, o + l, 1); read += l; return l }
        }
        assertNull(readCapped(endless, 20_000))
        assertEquals(true, read < 20_000 + 8192)
    }

    private lateinit var gm: GreenMail
    private lateinit var account: MailAccount

    @Before fun start() {
        gm = GreenMail(arrayOf(ServerSetupTest.IMAPS)); gm.start()
        gm.setUser("u@example.test", "u@example.test", "pw")
        val ctx = SSLContext.getInstance("TLS").apply { init(null, arrayOf(object : javax.net.ssl.X509TrustManager {
            override fun checkClientTrusted(c: Array<java.security.cert.X509Certificate>, a: String) {}
            override fun checkServerTrusted(c: Array<java.security.cert.X509Certificate>, a: String) {}
            override fun getAcceptedIssuers() = arrayOf<java.security.cert.X509Certificate>() }), null) }
        val s = ctx.socketFactory.createSocket("127.0.0.1", ServerSetupTest.IMAPS.port) as javax.net.ssl.SSLSocket; s.startHandshake()
        val pin = (s.session.peerCertificates[0] as java.security.cert.X509Certificate).sha256Hex(); s.close()
        val cfg = ServerConfig("127.0.0.1", ServerSetupTest.IMAPS.port, Security.SSL_TLS, Auth.Password("u@example.test", "pw"), pin)
        account = MailAccount("a", "u@example.test", "A", cfg, cfg, null)
    }
    @After fun stop() { gm.stop() }

    private fun deliverWithAttachments(vararg files: Pair<String, ByteArray>) {
        val b = "BND"
        val sb = StringBuilder("From: x@example.test\r\nTo: u@example.test\r\nSubject: att\r\nMIME-Version: 1.0\r\n" +
            "Content-Type: multipart/mixed; boundary=$b\r\n\r\n--$b\r\nContent-Type: text/plain\r\n\r\nbody text\r\n")
        files.forEach { (n, bytes) ->
            sb.append("--$b\r\nContent-Type: application/octet-stream\r\nContent-Transfer-Encoding: base64\r\n")
                .append("Content-Disposition: attachment; filename=\"$n\"\r\n\r\n")
                .append(java.util.Base64.getMimeEncoder().encodeToString(bytes)).append("\r\n")
        }
        sb.append("--$b--\r\n")
        gm.userManager.getUser("u@example.test").deliver(GreenMailUtil.newMimeMessage(sb.toString()))
    }

    @Test fun oversizeAttachmentIsOmittedAndTheRestSyncs() {
        deliverWithAttachments("small.bin" to ByteArray(100) { 7 }, "big.bin" to ByteArray(5000) { 9 })
        val m = ImapClient(account, maxAttachmentBytes = 1000).sync("INBOX", null).second.single()
        assertEquals("body text", m.text?.trim())
        assertEquals(listOf("small.bin"), m.attachments.map { it.filename })
        assertEquals(100, m.attachments.single().bytes.size)
        assertEquals(listOf("big.bin"), m.omittedAttachments)
    }

    @Test fun attachmentAtTheCapIsKept() {
        deliverWithAttachments("exact.bin" to ByteArray(1000) { 3 })
        val m = ImapClient(account, maxAttachmentBytes = 1000).sync("INBOX", null).second.single()
        assertEquals(listOf("exact.bin"), m.attachments.map { it.filename })
        assertEquals(emptyList<String>(), m.omittedAttachments)
    }
}
