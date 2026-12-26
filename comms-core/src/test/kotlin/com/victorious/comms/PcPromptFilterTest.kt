package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PcPromptFilterTest {
    @Test fun summarizerLeavesOutSecretLinesAndMasksIdentifiers() {
        val r = PcPromptFilter.forSummarizer("Your verification code is 482913\nCall me on +15552018899\nwifi is Bluebird42\nDinner at 7?")
        val out = r.text!!
        assertFalse(out.contains("482913"))
        assertFalse(out.contains("Bluebird42"))
        assertFalse(out.contains("5552018899"))
        assertTrue(out.contains("[phone]"))
        assertTrue(out.contains("Dinner at 7?"))
        assertTrue(r.note!!.contains("left out"))
    }

    @Test fun summarizerSendsNothingWhenEveryLineIsASecret() {
        val r = PcPromptFilter.forSummarizer("Your code is four eight two nine\npassword is sunflower42")
        assertNull(r.text)
        assertEquals(PcPromptFilter.SUMMARY_NOTHING_LEFT, r.note)
    }

    @Test fun summarizerKeepsOrdinaryTextUnchanged() {
        val r = PcPromptFilter.forSummarizer("Lunch tomorrow?\nYes, noon.")
        assertEquals("Lunch tomorrow?\nYes, noon.", r.text)
        assertNull(r.note)
    }

    @Test fun translationIsBlockedForSecrets() {
        assertEquals(PcPromptFilter.TRANSLATE_BLOCKED, PcPromptFilter.translationBlock("Your OTP is 1234"))
        assertEquals(PcPromptFilter.TRANSLATE_BLOCKED, PcPromptFilter.translationBlock("hola\npassword is sunflower42"))
        assertNull(PcPromptFilter.translationBlock("See you at 7 by the station"))
    }

    @Test fun translationMasksIdentifiers() {
        val (t, n) = PcPromptFilter.translationText("Call +15552018899 or ana@example.org")
        assertEquals("Call [phone] or [email]", t)
        assertEquals(2, n)
    }
}
