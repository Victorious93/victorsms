package com.victorious.mail

import com.icegreen.greenmail.util.GreenMail
import com.icegreen.greenmail.util.GreenMailUtil
import com.icegreen.greenmail.util.ServerSetupTest
import jakarta.mail.internet.MimeMessage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import javax.net.ssl.SSLContext

/** A message whose body declares a charset or encoding Java does not know must not stop the folder from syncing. */
class ImapUnreadablePartTest {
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

    private fun deliver(subject: String, headers: String, body: String) {
        val raw = "From: x@example.test\r\nTo: u@example.test\r\nSubject: $subject\r\nMIME-Version: 1.0\r\n$headers\r\n\r\n$body\r\n"
        val m: MimeMessage = GreenMailUtil.newMimeMessage(raw)
        gm.userManager.getUser("u@example.test").deliver(m)
    }

    private fun syncAll() = ImapClient(account).sync("INBOX", null).second

    @Test fun unknownCharsetDoesNotBlockSync() {
        deliver("odd", "Content-Type: text/plain; charset=x-no-such-charset", "plain ascii words")
        deliver("fine", "Content-Type: text/plain; charset=utf-8", "hello")
        val got = syncAll()
        assertEquals(listOf("odd", "fine"), got.map { it.subject })
        assertEquals(listOf("plain ascii words", "hello"), got.map { it.text?.trim() })
    }

    @Test fun unknownTransferEncodingDoesNotBlockSync() {
        deliver("odd", "Content-Type: text/plain\r\nContent-Transfer-Encoding: x-no-such-encoding", "raw words")
        deliver("fine", "Content-Type: text/plain", "hello")
        val got = syncAll()
        assertEquals(listOf("odd", "fine"), got.map { it.subject })
    }
}
