package com.victorious.sms.sms

import java.util.Locale

/**
 * Finds a verification code in an incoming text (roadmap 9d, like Google Messages' "Copy code"). Pure Kotlin,
 * unit-tested on the JVM. It errs towards finding nothing: a text needs a code word ("code", "OTP", "verification",
 * "passcode"...) and one 4- to 8-digit number (or two groups of three, "123 456") that is not money, a percentage,
 * a time or part of a longer number.
 */
object OneTimeCodes {
    private val KEYWORDS = Regex(
        "\\b(codes?|otp|passcode|pass code|verification|verify|one[- ]time|2fa|two[- ]factor|pin|c[oó]digo|kode|codice)\\b",
        RegexOption.IGNORE_CASE,
    )

    /**
     * 4 to 8 digits alone, or 3+3 digits split by one space or hyphen. A digit, slash, colon, currency sign, plus or hash just
     * before it, a decimal point or separator between digits, or a digit, colon, slash or percent sign just after it disqualifies.
     */
    private val CANDIDATE = Regex("(?<![\\d/:$€£¥+#])(?<!\\d[.,-])(\\d{3}[ -]\\d{3}|\\d{4,8})(?!\\d|[.,]\\d|[/:%]|[ -]\\d)")

    /** The code with any separator removed, or null when the text does not look like a verification message. */
    fun find(body: String?): String? {
        if (body.isNullOrBlank() || body.length > 600) return null
        val text = body.replace('\u00A0', ' ')
        if (!KEYWORDS.containsMatchIn(text)) return null
        val found = CANDIDATE.findAll(text).map { it.groupValues[1].filter(Char::isDigit) }.distinct().toList()
        // Two different numbers (an amount and a code, or two codes) is ambiguous: offer nothing rather than guess.
        return found.singleOrNull()?.takeUnless { looksLikeYear(it, text) }
    }

    private fun looksLikeYear(code: String, text: String): Boolean =
        code.length == 4 && code.toInt() in 1900..2099 &&
            Regex("\\b(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\\.? \\d{1,2},? $code\\b").containsMatchIn(text.lowercase(Locale.US))
}
