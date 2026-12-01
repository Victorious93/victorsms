package com.victorious.sms.mail

import com.victorious.sms.voip.CertPin
import com.victorious.sms.voip.SipProvisioning
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SipProvisioningTest {
    private val pw = "Secret-Password-1234567"
    private val pin = "ab".repeat(32)
    private fun doc(vararg over: Pair<String, Any>) = org.json.JSONObject(mapOf("domain" to "sip.example.org", "port" to 5061, "transport" to "tls", "username" to "1001",
        "password" to pw, "display_name" to "pixel", "srtp" to "required", "server_cert_sha256" to pin) + over).toString()

    @Test fun acceptsPlainJsonFencedJsonAndPrefixedQrPayload() {
        for (raw in listOf(doc(), "  \n" + doc() + "\n ", "```json\n" + doc() + "\n```", "victor-voip:" + doc())) {
            assertEquals(raw, "sip.example.org", SipProvisioning.parse(raw).getOrThrow().domain)
        }
    }

    @Test fun refusesNonJsonTrailingJunkAndOversizedInput() {
        assertNull(SipProvisioning.extractJson("hello"))
        assertNull(SipProvisioning.extractJson(doc() + " trailing"))
        assertNull(SipProvisioning.extractJson("x" + doc()))
        val huge = doc("display_name" to "x".repeat(SipProvisioning.MAX_INPUT_CHARS))
        assertEquals("input is too large", SipProvisioning.parse(huge).exceptionOrNull()?.message)
    }

    @Test fun refusesWeakConfigsWithSafeMessages() {
        assertEquals("only TLS is supported", SipProvisioning.parse(doc("transport" to "udp")).exceptionOrNull()?.message)
        assertEquals("SRTP must be required", SipProvisioning.parse(doc("srtp" to "optional")).exceptionOrNull()?.message)
        assertEquals("password too weak", SipProvisioning.parse(doc("password" to "short")).exceptionOrNull()?.message)
        assertEquals("bad certificate pin", SipProvisioning.parse(doc("server_cert_sha256" to "00")).exceptionOrNull()?.message)
    }

    @Test fun errorMessagesNeverEchoSecretsOrInput() {
        val missingPort = org.json.JSONObject(doc()).apply { remove("port") }.toString()
        val broken = "{\"password\":\"$pw\", \"server_cert_sha256\":\"$pin\""   // unterminated
        for (raw in listOf(missingPort, broken, doc("password" to "short-$pin"))) {
            val m = SipProvisioning.parse(raw).exceptionOrNull()?.message.orEmpty()
            assertTrue(m.isNotBlank())
            assertFalse(m, m.contains(pw) || m.contains(pin) || m.contains("sip.example.org"))
        }
    }

    @Test fun reviewShowsServerAndGroupedPinButNoPassword() {
        val c = SipProvisioning.parse(doc()).getOrThrow()
        val r = SipProvisioning.review(c)
        assertEquals("sip.example.org:5061 (TLS, SRTP required)", r.server)
        assertEquals(("AB:".repeat(31) + "AB"), r.pinGroups)
        assertEquals("AB:AB:AB:AB … AB:AB:AB:AB", r.pinShort)
        assertFalse(r.toString().contains(pw))
    }

    @Test fun sipConfigToStringRedactsPasswordAndPin() {
        val s = SipProvisioning.parse(doc()).getOrThrow().toString()
        assertFalse(s.contains(pw)); assertFalse(s.contains(pin)); assertTrue(s.contains("<redacted>"))
    }

    @Test fun groupPinAcceptsColonFormAndRejectsGarbage() {
        assertEquals(SipProvisioning.groupPin(pin), SipProvisioning.groupPin("AB:".repeat(31) + "AB"))
        assertEquals("invalid", SipProvisioning.groupPin("nope"))
    }

    @Test fun describeNeverLeaksPem() {
        assertEquals("Connected: the server's certificate matches the pin.", SipProvisioning.describe(CertPin.Verdict.Pinned("-----BEGIN CERTIFICATE-----")))
        assertEquals("Refused: the server certificate does not match the pin.", SipProvisioning.describe(CertPin.Verdict.Refused("the server certificate does not match the pin")))
    }
}
