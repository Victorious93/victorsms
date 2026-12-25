package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Secrets written so a plain ASCII pattern would miss them: hyphenated API keys, a JWT, digits of other scripts and
 * digits spaced apart. Every value is invented. The filter must leave the whole message out (or mask the identifier);
 * ordinary text next to them must still pass.
 */
class DraftFilterObfuscationTest {
    private fun held(text: String): DraftFilter.Reason? = DraftFilter.check(text)

    @Test fun hyphenatedApiKeysAreCredentials() {
        assertEquals(DraftFilter.Reason.CREDENTIAL, held("here: sk-ant-api03-abcdefghijklmnopqrstuvwx"))
        assertEquals(DraftFilter.Reason.CREDENTIAL, held("sk-proj-abcd_efgh-ijkl_mnop-qrst"))
    }

    @Test fun aJwtIsACredential() {
        val jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJzeW50aGV0aWMifQ.c3ludGhldGljc2lnbmF0dXJl"
        assertEquals(DraftFilter.Reason.CREDENTIAL, held("fyi $jwt"))
        assertFalse(DraftFilter.filter(listOf(false to "fyi $jwt")).lines.joinToString().contains("eyJ"))
    }

    @Test fun fullWidthAndArabicIndicDigitsDoNotHideACode() {
        assertEquals(DraftFilter.Reason.CODE, held("Your code is \uFF14\uFF18\uFF12\uFF19\uFF11\uFF13"))
        assertEquals(DraftFilter.Reason.CODE, held("verification code \u0664\u0668\u0662\u0669\u0661\u0663"))
    }

    @Test fun fullWidthCardDigitsAreStillPayment() {
        val card = "4111 1111 1111 1111".map { if (it.isDigit()) (it + 0xFEE0) else it }.joinToString("")
        assertEquals(DraftFilter.Reason.PAYMENT, held("my card $card"))
    }

    @Test fun fullWidthPhoneNumbersAreMasked() {
        val phone = "5552018899".map { it + 0xFEE0 }.joinToString("")
        val out = DraftFilter.filter(listOf(false to "call $phone")).lines.single().second
        assertEquals("call [phone]", out)
    }

    @Test fun digitsSpacedApartDoNotHideACode() {
        assertEquals(DraftFilter.Reason.CODE, held("Your code is 4 8 2 9 1 3"))
        assertEquals(DraftFilter.Reason.CODE, held("your OTP: 4-8-2-9"))
    }

    @Test fun ordinaryTextStillPasses() {
        assertNull(held("see you at 7, bring the sk-8 skates"))
        assertNull(held("room 1 2 3 are free tomorrow"))
        assertNull(held("the task-runner-with-a-long-hyphenated-name is fine"))
        val r = DraftFilter.filter(listOf(false to "lunch at 1 2 or 3?", true to "ok"))
        assertTrue(r.heldBack.isEmpty())
    }
}
