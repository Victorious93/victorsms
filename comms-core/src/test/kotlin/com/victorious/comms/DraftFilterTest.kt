package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DraftFilterTest {
    private fun reason(t: String) = DraftFilter.check(t)

    @Test fun verificationCodesAreLeftOut() {
        assertEquals(DraftFilter.Reason.CODE, reason("Your verification code is 482913"))
        assertEquals(DraftFilter.Reason.CODE, reason("G-552041 is your Google verification code."))
        assertEquals(DraftFilter.Reason.CODE, reason("OTP 1234, don't share it"))
        assertEquals(DraftFilter.Reason.CODE, reason("Use login code 381 552"))
        assertNull(reason("See you at 1930 by the station"))
        assertNull(reason("The code review went fine"))
    }

    @Test fun credentialsAreLeftOut() {
        assertEquals(DraftFilter.Reason.CREDENTIAL, reason("wifi password is sunflower42"))
        assertEquals(DraftFilter.Reason.CREDENTIAL, reason("here: sk-proj-AbCdEfGhIjKlMnOpQrStUv"))
        assertEquals(DraftFilter.Reason.CREDENTIAL, reason("token ghp_0123456789abcdefghijABCDEFGHIJ"))
        assertEquals(DraftFilter.Reason.CREDENTIAL, reason("-----BEGIN OPENSSH PRIVATE KEY----- abc"))
        assertEquals(DraftFilter.Reason.CREDENTIAL, reason("my seed phrase starts with apple"))
    }

    @Test fun paymentDetailsAreLeftOut() {
        assertEquals(DraftFilter.Reason.PAYMENT, reason("card 4111 1111 1111 1111 exp 09/29"))
        assertEquals(DraftFilter.Reason.PAYMENT, reason("cvv is 123"))
        assertEquals(DraftFilter.Reason.PAYMENT, reason("Account number 00123456, sort code 12-34-56"))
        assertEquals(DraftFilter.Reason.PAYMENT, reason("IBAN GB82 WEST 1234 5698 7654 32"))
        // 16 digits that fail the card check are a phone-like number, masked rather than left out.
        assertNull(reason("ref 4111 1111 1111 1112"))
    }

    @Test fun identifiersAreMaskedNotDropped() {
        val (t, n) = DraftFilter.mask("Call me on +1 (555) 201-8899 or mail ana.r@example.org")
        assertEquals("Call me on [phone] or mail [email]", t)
        assertEquals(2, n)
        assertEquals("Meet at 7 on the 5th" to 0, DraftFilter.mask("Meet at 7 on the 5th"))
    }

    @Test fun filterKeepsOrderAndPlaceholdersAndNeverChangesTheInput() {
        val history = listOf(
            false to "Your code is 99812",
            true to "thanks, dinner at 8?",
            false to "sure, text 555-201-8899 if late",
        )
        val copy = history.toList()
        val r = DraftFilter.filter(history)
        assertEquals(copy, history)
        assertEquals(listOf(false to DraftFilter.PLACEHOLDER, true to "thanks, dinner at 8?", false to "sure, text [phone] if late"), r.lines)
        assertEquals(mapOf(DraftFilter.Reason.CODE to 1), r.heldBack)
        assertEquals(1, r.masked)
        assertFalse(r.nothingLeft)
        assertEquals("1 message left out (looked like a verification code); 1 phone number or email address masked.", DraftFilter.summary(r))
    }

    @Test fun allLeftOutMeansNothingIsSent() {
        val r = DraftFilter.filter(listOf(false to "password: hunter2", false to "PIN 4821"))
        assertTrue(r.nothingLeft)
        assertEquals(2, r.heldBackTotal)
        assertNull(DraftFilter.summary(DraftFilter.filter(listOf(true to "hi"))))
    }

    @Test fun aNumberOrAddressAsTheContactLabelIsMasked() {
        assertEquals("Contact", DraftFilter.label("+15552018899"))
        assertEquals("Contact", DraftFilter.label("ana@example.org"))
        assertEquals("Ana", DraftFilter.label("Ana"))
    }
}
