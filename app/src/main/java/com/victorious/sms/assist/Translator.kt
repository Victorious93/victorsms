
package com.victorious.sms.assist

import android.content.Context

/**
 * Sends one translation request to the owner's PC (the same PC LLM URL, token and approved model that drafting uses) when the
 * owner taps Translate. Blocking; call off the main thread. Nothing is stored: the result lives in the screen's memory only.
 */
object Translator {
    class TranslationException(message: String) : Exception(message)

    /** The saved default target language (English unless the owner chose another). */
    fun defaultLanguage(context: Context): String =
        Translation.storedOrDefault(context.applicationContext.getSharedPreferences("translation", Context.MODE_PRIVATE).getString("target", null))

    fun saveDefaultLanguage(context: Context, language: String) {
        val ok = Translation.checkLanguage(language) as? Translation.LanguageCheck.Ok ?: return
        context.applicationContext.getSharedPreferences("translation", Context.MODE_PRIVATE).edit().putString("target", ok.name).apply()
    }

    fun translate(context: Context, text: String, language: String): String {
        val input = when (val c = Translation.checkInput(text)) {
            is Translation.InputCheck.Ok -> c.text
            is Translation.InputCheck.No -> throw TranslationException(c.reason)
        }
        val lang = when (val c = Translation.checkLanguage(language)) {
            is Translation.LanguageCheck.Ok -> c.name
            is Translation.LanguageCheck.No -> throw TranslationException(c.reason)
        }
        val settings = PcSettings(context)
        if (!settings.llmUrl.startsWith("http")) {
            throw TranslationException("No PC is set up for translation. Set the PC LLM URL in Settings, Assistant & persona. VictorSMS never uses an online translation service.")
        }
        com.victorious.comms.PcPromptFilter.translationBlock(input)?.let { throw TranslationException(it) }
        val (safe, _) = com.victorious.comms.PcPromptFilter.translationText(input)
        val reply = PcLlm.chat(settings, Translation.prompt(safe, lang))
        return when (val r = Translation.clean(reply)) {
            is Translation.Result.Ok -> r.text
            is Translation.Result.No -> throw TranslationException(r.reason)
        }
    }
}
