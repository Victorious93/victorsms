
package com.victorious.sms.assist

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Translator state on the JVM (Robolectric). No PC is contacted: every case here fails before any network call. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TranslatorStateTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun theDefaultLanguageIsEnglishAndAChoiceIsRemembered() {
        assertEquals("English", Translator.defaultLanguage(ctx))
        Translator.saveDefaultLanguage(ctx, "french")
        assertEquals("French", Translator.defaultLanguage(ctx))
        Translator.saveDefaultLanguage(ctx, "Esperanto")
        assertEquals("Esperanto", Translator.defaultLanguage(ctx))
        Translator.saveDefaultLanguage(ctx, "bad\nname") // refused, the saved choice stays
        assertEquals("Esperanto", Translator.defaultLanguage(ctx))
    }

    @Test fun withNoPcConfiguredItSaysSoAndDoesNotFallBackToAnyOnlineService() {
        PcSettings(ctx).llmUrl = ""
        val e = assertThrows(Translator.TranslationException::class.java) { Translator.translate(ctx, "Hola", "English") }
        assertTrue(e.message!!.contains("No PC is set up"))
        assertTrue(e.message!!.contains("never uses an online translation service"))
    }

    @Test fun badInputOrLanguageIsRefusedBeforeAnyRequest() {
        PcSettings(ctx).llmUrl = ""
        assertTrue(assertThrows(Translator.TranslationException::class.java) { Translator.translate(ctx, "  ", "English") }.message!!.contains("no text"))
        assertTrue(assertThrows(Translator.TranslationException::class.java) { Translator.translate(ctx, "x".repeat(Translation.MAX_INPUT_CHARS + 1), "English") }.message!!.contains("too long"))
        assertTrue(assertThrows(Translator.TranslationException::class.java) { Translator.translate(ctx, "Hola", "bad\nname") }.message!!.isNotBlank())
    }
}
