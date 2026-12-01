package com.victorious.sms.relay

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket

/**
 * Runs on a device/emulator: the relay identity lives in the real Android Keystore, and a mutual TLS 1.3 handshake
 * over loopback is gated by PeerPin exactly as RelayNode does it. No network beyond 127.0.0.1.
 */
@RunWith(AndroidJUnit4::class)
class RelayTlsInstrumentedTest {

    @Test fun identityIsStableAndFingerprintIsSha256Hex() {
        RelayCrypto.ensureIdentity()
        val a = RelayCrypto.myFingerprint()
        val b = RelayCrypto.myFingerprint()
        assertEquals(a, b)
        assertTrue(Regex("^[0-9a-f]{64}$").matches(a))
        assertEquals("EC", RelayCrypto.myCertificate().publicKey.algorithm)
    }

    @Test fun pinnedPeerCompletesMutualTls() {
        val me = RelayCrypto.myFingerprint()
        assertTrue(handshake(serverAccepts = { PeerPin.acceptInbound(it, listOf(me), pairingOpen = false) },
            clientAccepts = { PeerPin.acceptOutbound("sms.send", me, it) }))
    }

    @Test fun wrongPinIsRefusedByClient() {
        val me = RelayCrypto.myFingerprint()
        val other = "0".repeat(64)
        assertFalse(handshake(serverAccepts = { PeerPin.acceptInbound(it, listOf(me), false) },
            clientAccepts = { PeerPin.acceptOutbound("sms.send", other, it) }))
    }

    @Test fun unpairedClientIsRefusedByServerWhenPairingClosed() {
        val me = RelayCrypto.myFingerprint()
        assertFalse(handshake(serverAccepts = { PeerPin.acceptInbound(it, emptyList(), pairingOpen = false) },
            clientAccepts = { PeerPin.acceptOutbound("sms.send", me, it) }))
    }

    @Test fun pairingHelloWithoutPinIsAcceptedOnlyWhilePairingOpen() {
        assertTrue(handshake(serverAccepts = { PeerPin.acceptInbound(it, emptyList(), pairingOpen = true) },
            clientAccepts = { PeerPin.acceptOutbound("relay.pair.hello", null, it) }))
        // Any other op with no pin never trusts the server.
        assertFalse(handshake(serverAccepts = { PeerPin.acceptInbound(it, emptyList(), pairingOpen = true) },
            clientAccepts = { PeerPin.acceptOutbound("sms.send", null, it) }))
    }

    /** True if both sides finished the handshake and exchanged one byte. */
    private fun handshake(serverAccepts: (String) -> Boolean, clientAccepts: (String) -> Boolean): Boolean {
        val loop = InetAddress.getByName("127.0.0.1")
        val server = RelayCrypto.sslContext(serverAccepts).serverSocketFactory.createServerSocket(0, 1, loop) as SSLServerSocket
        server.needClientAuth = true
        server.soTimeout = 10_000
        val pool = Executors.newSingleThreadExecutor()
        try {
            val srv = pool.submit<Boolean> {
                runCatching {
                    (server.accept() as SSLSocket).use { s ->
                        s.soTimeout = 10_000
                        s.startHandshake()
                        val b = s.inputStream.read()
                        s.outputStream.write(b); s.outputStream.flush()
                        b == 42
                    }
                }.getOrDefault(false)
            }
            val clientOk = runCatching {
                (RelayCrypto.sslContext(clientAccepts).socketFactory.createSocket(loop, server.localPort) as SSLSocket).use { c ->
                    c.soTimeout = 10_000
                    c.startHandshake()
                    c.outputStream.write(42); c.outputStream.flush()
                    c.inputStream.read() == 42
                }
            }.getOrDefault(false)
            val serverOk = runCatching { srv.get(15, TimeUnit.SECONDS) }.getOrDefault(false)
            return clientOk && serverOk
        } finally {
            runCatching { server.close() }
            pool.shutdownNow()
        }
    }
}
