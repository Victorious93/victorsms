package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonaPromptFilterTest {
    @Test fun personaSecretLinesAreLeftOutAndIdentifiersMasked() {
        val persona = listOf(
            "I write short replies.",
            "wifi is Bluebird42",
            "Call me on +15552018899",
            "Your verification code is 482913",
        ).joinToString("\n")
        val r = PcPromptFilter.forPersona(persona)
        val out = r.text!!
        assertTrue(out.contains("I write short replies."))
        assertFalse(out.contains("Bluebird42"))
        assertFalse(out.contains("482913"))
        assertFalse(out.contains("5552018899"))
        assertTrue(out.contains("[phone]"))
        assertTrue(r.note!!.contains("left out"))
    }

    @Test fun personaOfOnlySecretsBecomesAPlaceholder() {
        val r = PcPromptFilter.forPersona("password is sunflower42")
        assertEquals(PcPromptFilter.PERSONA_ALL_LEFT, r.text)
        assertFalse(r.text!!.contains("sunflower42"))
    }

    @Test fun ordinaryPersonaIsUnchanged() {
        val r = PcPromptFilter.forPersona("Keep it casual. Use contractions.")
        assertEquals("Keep it casual. Use contractions.", r.text)
        assertNull(r.note)
    }

    @Test fun blankPersonaStaysBlank() {
        val r = PcPromptFilter.forPersona("")
        assertEquals("", r.text)
        assertNull(r.note)
    }
}
