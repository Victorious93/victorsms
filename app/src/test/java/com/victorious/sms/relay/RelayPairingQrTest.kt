package com.victorious.sms.relay

import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import javax.net.ssl.SSLHandshakeException

/** Pairing QR payload: parsing and validation of untrusted scanned text, the QR round trip, and that nothing is granted by scanning. */
class RelayPairingQrTest {
    private val fp = "ab12".repeat(16)
    private val good = "victorsms-pair:v1|10.0.0.7:47320|" + fp

    private fun invalid(raw: String?): RelayPairingQr.Reason = (RelayPairingQr.parse(raw) as RelayPairingQr.Result.Invalid).reason

    @Test fun aWellFormedPayloadIsAcceptedAndNormalised() {
        val v = RelayPairingQr.parse(good) as RelayPairingQr.Result.Valid
        assertEquals(RelayPairingQr.Payload("10.0.0.7:47320", fp), v.payload)
        val upper = RelayPairingQr.parse("victorsms-pair:v1|phone-a.tail1234.ts.net:47320|" + fp.uppercase()) as RelayPairingQr.Result.Valid
        assertEquals("phone-a.tail1234.ts.net:47320", upper.payload.address)
        assertEquals("fingerprint is stored lower-case", fp, upper.payload.fingerprint)
    }

    @Test fun emptyAndNullAreRefused() {
        assertEquals(RelayPairingQr.Reason.EMPTY, invalid(null))
        assertEquals(RelayPairingQr.Reason.EMPTY, invalid(""))
    }

    @Test fun wrongSchemesAndVersionsAreRefused() {
        for (raw in listOf(
            "victor-voip:{\"server\":\"x\"}", "https://example.org/pair", "tel:+15551234567", "10.0.0.7:47320|" + fp,
            "victorsms-pair:v2|10.0.0.7:47320|" + fp, "VICTORSMS-PAIR:v1|10.0.0.7:47320|" + fp, " " + good, "victorsms-pair|10.0.0.7:47320|" + fp,
            "{\"address\":\"10.0.0.7:47320\",\"fingerprint\":\"" + fp + "\"}",
        )) assertEquals(raw, RelayPairingQr.Reason.NOT_PAIRING_CODE, invalid(raw))
    }

    @Test fun wrongNumberOfFieldsIsRefused() {
        assertEquals(RelayPairingQr.Reason.NOT_PAIRING_CODE, invalid("victorsms-pair:v1|10.0.0.7:47320"))
        assertEquals(RelayPairingQr.Reason.NOT_PAIRING_CODE, invalid("victorsms-pair:v1|10.0.0.7:47320|" + fp + "|extra"))
        assertEquals(RelayPairingQr.Reason.BAD_ADDRESS, invalid("victorsms-pair:v1||"))
    }

    @Test fun oversizedPayloadsAreRefusedBeforeAnythingElse() {
        assertEquals(RelayPairingQr.Reason.TOO_LONG, invalid(good + "x".repeat(RelayPairingQr.MAX_CHARS)))
        assertEquals(RelayPairingQr.Reason.TOO_LONG, invalid("a".repeat(1_000_000)))
        assertEquals(RelayPairingQr.Reason.TOO_LONG, invalid("victorsms-pair:v1|" + "a".repeat(250) + ".example:1|" + fp))
        // the real payload is far below the cap; a long mesh name still fits
        assertTrue(good.length < RelayPairingQr.MAX_CHARS / 2)
        val longestHost = "a".repeat(63) + ".tailnet.ts.net:65535"
        assertTrue(("victorsms-pair:v1|" + longestHost + "|" + fp).length <= RelayPairingQr.MAX_CHARS)
    }

    @Test fun badAddressesAreRefused() {
        val bad = listOf(
            "", ":47320", "10.0.0.7", "10.0.0.7:", "10.0.0.7:0", "10.0.0.7:65536", "10.0.0.7:-1", "10.0.0.7:4x", "10.0.0.7:123456", "10.0.0.7:+1",
            "999.1.1.1:47320", "1.2.3:47320", "1.2.3.4.5:47320", "0.0.0.0:47320", "127.0.0.1:47320", "224.0.0.1:47320", "255.255.255.255:47320",
            "[::1]:47320", "fe80::1:47320", "user@10.0.0.7:47320", "10.0.0.7/path:47320", "10.0.0.7 :47320", "10 .0.0.7:1", "phone name:47320",
            "-bad.example:47320", "bad-.example:47320", "bad..example:47320", ".example:47320", "bad_name.example:47320", "Phone.Example:47320",
            "m\u00FCnchen.example:47320", "a\nb:47320", "a\u0000b:47320", "http://10.0.0.7:47320",
        )
        for (a in bad) {
            assertEquals("address: " + a.replace("\u0000", "NUL").replace("\n", "NL"), RelayPairingQr.Reason.BAD_ADDRESS, invalid("victorsms-pair:v1|" + a + "|" + fp))
        }
    }

    @Test fun badFingerprintsAreRefused() {
        val bad = listOf("", "ab", fp.take(63), fp + "a", fp.replaceRange(0, 1, "g"), fp.chunked(2).joinToString(":"), " " + fp, fp + "\n", fp.take(63) + "\u00E9", "-".repeat(64))
        for (f in bad) assertEquals(RelayPairingQr.Reason.BAD_FINGERPRINT, invalid("victorsms-pair:v1|10.0.0.7:47320|" + f))
    }

    @Test fun trailingWhitespaceOrNewlineIsNotForgiven() {
        assertEquals(RelayPairingQr.Reason.BAD_FINGERPRINT, invalid(good + "\n"))
        assertEquals(RelayPairingQr.Reason.BAD_FINGERPRINT, invalid(good + " "))
    }

    @Test fun refusalMessagesNeverEchoTheScannedText() {
        val secret = "TOKEN-123456-SECRET"
        for (raw in listOf(secret, "victorsms-pair:v1|" + secret + ":1|" + fp, "victorsms-pair:v1|10.0.0.7:47320|" + secret, secret.repeat(40))) {
            val msg = invalid(raw).message
            assertFalse(msg, msg.contains("SECRET") || msg.contains("123456"))
        }
        assertTrue(RelayPairingQr.Reason.values().none { it.message.contains(fp) })
    }

    @Test fun encodeOnlyProducesWhatParseAccepts() {
        assertEquals(good, RelayPairingQr.encode("10.0.0.7:47320", fp))
        assertEquals(good, RelayPairingQr.encode("10.0.0.7:47320", fp.uppercase()))
        assertNull(RelayPairingQr.encode("[fe80::1]:47320", fp))
        assertNull(RelayPairingQr.encode("10.0.0.7:47320", "short"))
        assertNull(RelayPairingQr.encode("a|b:1", fp))
    }

    @Test fun theQrCodeRoundTripsThroughARealDecoder() {
        val matrix = RelayPairingQr.matrix(good)!!
        val quiet = 4
        val scale = 4
        val n = matrix.size + quiet * 2
        val size = n * scale
        val pixels = IntArray(size * size) { 0xFFFFFFFF.toInt() }
        for (y in 0 until size) for (x in 0 until size) {
            val mx = x / scale - quiet
            val my = y / scale - quiet
            if (mx in matrix.indices && my in matrix.indices && matrix[my][mx]) pixels[y * size + x] = 0xFF000000.toInt()
        }
        val text = QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(size, size, pixels)))).text
        assertEquals(good, text)
        assertTrue(RelayPairingQr.parse(text) is RelayPairingQr.Result.Valid)
    }

    @Test fun aScannedPayloadCarriesNoPermissionAndANewPairedPhoneStartsWithEverythingOff() {
        val fields = RelayPairingQr.Payload::class.java.declaredFields.map { it.name }.filterNot { it.contains('$') }.toSet()
        assertEquals("a payload holds only address and fingerprint, so it cannot carry a grant", setOf("address", "fingerprint"), fields)
        val p = PairedPhone(fp, "Pixel", "10.0.0.7:47320")
        assertFalse(p.allowSmsSend); assertFalse(p.allowCalls); assertFalse(p.mirrorInboxToPeer)
    }

    @Test fun theQrFingerprintPinsThePairHelloSoAnotherPhoneIsRefused() {
        val other = "cd".repeat(32)
        assertTrue(PeerPin.acceptOutbound("relay.pair.hello", fp, fp))
        assertFalse(PeerPin.acceptOutbound("relay.pair.hello", fp, other))
        assertTrue("manual pairing without a QR still works", PeerPin.acceptOutbound("relay.pair.hello", null, other))
    }

    @Test fun pairFailureMessagesAreSpecificAndLeakNothing() {
        val mismatch = RelayPairingQr.pairFailureMessage(true, null, "peer_cert_mismatch")
        assertTrue(mismatch.contains("not the one in the QR code"))
        assertEquals(mismatch, RelayPairingQr.pairFailureMessage(true, IOException("x", SSLHandshakeException("peer not paired")), null))
        val connect = RelayPairingQr.pairFailureMessage(false, IOException("10.0.0.7 refused"), null)
        assertTrue(connect.startsWith("Could not connect"))
        assertFalse(connect.contains("10.0.0.7"))
        assertEquals("a TLS failure with no QR is just a connection problem", connect.startsWith("Could not connect"), RelayPairingQr.pairFailureMessage(false, SSLHandshakeException("x"), null).startsWith("Could not connect"))
        assertEquals("Pairing refused by the other phone (not_pairing).", RelayPairingQr.pairFailureMessage(false, null, "not_pairing"))
        assertEquals("Pairing refused by the other phone.", RelayPairingQr.pairFailureMessage(false, null, "Weird Text 123"))
    }

    @Test fun deniedCameraMessageSaysManualEntryStillWorks() {
        assertTrue(RelayPairingQr.CAMERA_DENIED_MESSAGE.contains("typing the other phone's address"))
        assertNotNull(RelayPairingQr.matrix("x"))
    }
}
