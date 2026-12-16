package com.victorious.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.security.KeyStore
import java.util.Collections
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket

/**
 * The mail TLS policy in [Net], which the other tests only reach indirectly:
 * the Jakarta Mail properties it sets (STARTTLS required, hostname check only without a pin, XOAUTH2 only for OAuth), and
 * the trust decision itself, checked with real TLS handshakes against a self-signed server (system trust refuses it,
 * the right pin accepts it in any case or colon form, a wrong pin refuses it).
 */
class NetPolicyTest {
    private fun cfg(security: Security, auth: Auth = Auth.Password("u", "p"), pin: String? = null) =
        ServerConfig("mail.example.test", if (security == Security.SSL_TLS) 465 else 587, security, auth, pin)

    @Test fun implicitTlsUsesTheSecureProtocolKeysAndChecksTheHostname() {
        val p = Net.props("smtp", cfg(Security.SSL_TLS))
        assertEquals("mail.example.test", p["mail.smtps.host"])
        assertEquals("465", p["mail.smtps.port"])
        assertEquals("true", p["mail.smtps.ssl.enable"])
        assertEquals("true", p["mail.smtps.ssl.checkserveridentity"])
        assertEquals("true", p["mail.smtps.peek"])
        assertNull("no keys for the plain protocol", p["mail.smtp.host"])
        assertNull(p["mail.smtps.starttls.enable"])
    }

    @Test fun starttlsIsRequiredNeverOptional() {
        val p = Net.props("imap", cfg(Security.STARTTLS))
        assertEquals("true", p["mail.imap.starttls.enable"])
        assertEquals("true", p["mail.imap.starttls.required"])
        assertEquals("true", p["mail.imap.ssl.checkserveridentity"])
        assertNull("the implicit-TLS key is not set for STARTTLS", p["mail.imap.ssl.enable"])
    }

    @Test fun aPinTurnsOffTheHostnameCheckBecauseThePinIsTheIdentity() {
        val p = Net.props("imap", cfg(Security.SSL_TLS, pin = "ab".repeat(32)))
        assertEquals("false", p["mail.imaps.ssl.checkserveridentity"])
    }

    @Test fun timeoutsApplyToConnectReadAndWrite() {
        val p = Net.props("smtp", cfg(Security.STARTTLS), timeoutMs = 1234)
        assertEquals("1234", p["mail.smtp.connectiontimeout"])
        assertEquals("1234", p["mail.smtp.timeout"])
        assertEquals("1234", p["mail.smtp.writetimeout"])
    }

    @Test fun oauthSelectsXoauth2AndDisablesPasswordMechanisms() {
        val p = Net.props("imap", cfg(Security.SSL_TLS, Auth.OAuth("u") { "tok" }))
        assertEquals("XOAUTH2", p["mail.imaps.auth.mechanisms"])
        assertEquals("false", p["mail.imaps.sasl.enable"])
        assertEquals("true", p["mail.imaps.auth.login.disable"])
        assertEquals("true", p["mail.imaps.auth.plain.disable"])
        val pw = Net.props("imap", cfg(Security.SSL_TLS))
        assertNull("a password account leaves the mechanisms alone", pw["mail.imaps.auth.mechanisms"])
        assertNull(pw["mail.imaps.auth.login.disable"])
    }

    @Test fun userAndSecretComeFromTheAuthKind() {
        assertEquals("alice", Net.user(Auth.Password("alice", "pw")))
        assertEquals("pw", Net.secret(Auth.Password("alice", "pw")))
        var calls = 0
        val oauth = Auth.OAuth("bob") { calls++; "token-$calls" }
        assertEquals("bob", Net.user(oauth))
        assertEquals("the token is fetched fresh on each use", "token-1", Net.secret(oauth))
        assertEquals("token-2", Net.secret(oauth))
    }

    /** A TLS server with a fresh self-signed certificate; [handshakes] counts the handshakes it completed. */
    private class SelfSignedServer {
        val ss = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val pin: String
        val handshakes: MutableList<Boolean> = Collections.synchronizedList(mutableListOf())

        init {
            val dir = java.nio.file.Files.createTempDirectory("netpol").toFile()
            val ks = File(dir, "k.p12")
            ProcessBuilder("keytool", "-genkeypair", "-alias", "k", "-keyalg", "EC", "-groupname", "secp256r1", "-dname", "CN=127.0.0.1",
                "-ext", "san=ip:127.0.0.1", "-validity", "3", "-storetype", "PKCS12", "-keystore", ks.path, "-storepass", "changeit")
                .redirectErrorStream(true).start().also { it.inputStream.readBytes() }.waitFor()
            val k = KeyStore.getInstance("PKCS12").apply { load(ks.inputStream(), "changeit".toCharArray()) }
            pin = (k.getCertificate("k") as java.security.cert.X509Certificate).sha256Hex()
            val ctx = SSLContext.getInstance("TLS").apply {
                init(KeyManagerFactory.getInstance("SunX509").apply { init(k, "changeit".toCharArray()) }.keyManagers, null, null)
            }
            Thread {
                while (true) {
                    val raw = try { ss.accept() } catch (e: Exception) { return@Thread }
                    Thread {
                        try {
                            val s = ctx.socketFactory.createSocket(raw, "127.0.0.1", raw.port, true) as SSLSocket
                            s.useClientMode = false
                            s.startHandshake()
                            handshakes += true
                            s.close()
                        } catch (e: Exception) { handshakes += false; try { raw.close() } catch (_: Exception) { } }
                    }.start()
                }
            }.apply { isDaemon = true }.start()
        }

        /** True when a client built from [pin] completes a TLS handshake with this server. */
        fun connects(pin: String?): Boolean = try {
            val c = Net.sslContext(pin).socketFactory.createSocket("127.0.0.1", ss.localPort) as SSLSocket
            try { c.soTimeout = 5000; c.startHandshake(); true } finally { c.close() }
        } catch (e: javax.net.ssl.SSLException) { false } catch (e: java.io.IOException) { false }

        fun close() = ss.close()
    }

    @Test fun trustDecisionFollowsThePinAndNothingElse() {
        val server = SelfSignedServer()
        try {
            assertFalse("system trust refuses a self-signed certificate", server.connects(null))
            assertTrue("the exact pin accepts it", server.connects(server.pin))
            assertTrue("upper case and colon-separated pins are the same pin",
                server.connects(server.pin.uppercase().chunked(2).joinToString(":")))
            assertFalse("a different pin refuses it, even though the connection is otherwise valid", server.connects("00".repeat(32)))
            assertFalse("a pin is not a prefix match", server.connects(server.pin.take(32)))
        } finally { server.close() }
    }
}
