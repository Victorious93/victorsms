package com.victorious.comms

/**
 * Applies [DraftFilter] to text the owner sends to their PC outside Draft reply: the summarizer / triage bot and
 * Translate. Lines that look like a verification code, a credential or payment details are left out, and phone numbers
 * and email addresses are masked, before the request is built. Pure Kotlin; the stored messages are never changed.
 */
object PcPromptFilter {
    const val SUMMARY_NOTHING_LEFT =
        "Those messages look like codes, passwords or payment details, so nothing was sent to your PC."
    const val TRANSLATE_BLOCKED =
        "This text looks like a verification code, a password or payment details, so it was not sent to your PC for translation."

    /** [text] is what may be sent, or null when every line was left out. [note] says what was left out or masked. */
    data class SummaryInput(val text: String?, val note: String?)

    fun forSummarizer(text: String): SummaryInput {
        val lines = text.split("\n")
        val checked = DraftFilter.filter(lines.map { false to it })
        val note = DraftFilter.summary(checked)
        if (checked.nothingLeft) return SummaryInput(null, SUMMARY_NOTHING_LEFT)
        return SummaryInput(checked.lines.joinToString("\n") { it.second }, note)
    }

    /** Why [text] must not be translated on the PC, or null when it may go. */
    fun translationBlock(text: String): String? =
        if (text.split("\n").any { DraftFilter.check(it) != null } || DraftFilter.check(text) != null) TRANSLATE_BLOCKED else null

    /** [text] with phone numbers and email addresses masked, for a translation request. */
    fun translationText(text: String): Pair<String, Int> = DraftFilter.mask(text)

    const val PERSONA_ALL_LEFT = "[persona lines left out on this phone]"

    /**
     * Persona text as a draft or Shadow Mode request may send it. Lines that look like a verification code, a credential
     * or payment details are left out, and phone numbers and email addresses are masked. The saved persona is not changed.
     * If every line is left out, a short placeholder is sent instead, so drafting still works.
     */
    fun forPersona(text: String): SummaryInput {
        if (text.isBlank()) return SummaryInput(text, null)
        val checked = DraftFilter.filter(text.split("\n").map { false to it })
        val note = DraftFilter.summary(checked)
        if (checked.nothingLeft) return SummaryInput(PERSONA_ALL_LEFT, note)
        return SummaryInput(checked.lines.joinToString("\n") { it.second }, note)
    }

    const val VOICE_BLOCKED =
        "This text looks like a verification code, a password or payment details, so it was not sent to your PC for a voice note."

    /** Why [text] must not be spoken by the PC, or null when it may go. Phone numbers are left as they are, so the voice note says them. */
    fun voiceBlock(text: String): String? =
        if (text.split("\n").any { DraftFilter.check(it) != null } || DraftFilter.check(text) != null) VOICE_BLOCKED else null

    const val SEARCH_BLOCKED =
        "This search looks like a verification code, a password or payment details, so it was not sent to your PC."

    /** Why search words [text] must not go to the PC, or null when they may go. */
    fun searchBlock(text: String): String? =
        if (text.split("\n").any { DraftFilter.check(it) != null } || DraftFilter.check(text) != null) SEARCH_BLOCKED else null

    /** True when a saved message looks like a secret and must not be sent to the PC for search by meaning. */
    fun secretMessage(text: String): Boolean =
        text.split("\n").any { DraftFilter.check(it) != null } || DraftFilter.check(text) != null
}
