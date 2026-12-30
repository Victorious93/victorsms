package com.victorious.comms

/**
 * Checks the conversation lines a reply draft would send to the owner's PC model, before the request is built.
 *
 * A line that looks like a verification code, a credential or payment details is left out whole (only a short
 * placeholder takes its place, so the model still sees that a message was there). Email addresses and phone numbers
 * in the lines that remain are masked here on the phone. The stored conversation is never changed: this works on a
 * copy. Pure Kotlin, no Android types.
 *
 * The checks are pattern-based and err toward leaving a message out. They cannot recognise every secret. Since
 * 25 December 2026 a code written in number words ("four eight two nine") next to a code word, and a password-looking
 * value given with a short label such as "pw", "pass", "login" or "wifi", are left out too. A password with no label
 * and no recognisable shape is still not caught. Since 30 December 2026 a government ID number is left out too: a label
 * such as "SSN" or "passport number" with digits next to it, or the shape of a US social security number (123-45-6789).
 * Since 30 December 2026 a web address with a user name and password in it, a pasted "Authorization: Basic" header and a
 * link carrying a secret in its query ("?token=...", "&api_key=...") are left out too.
 */
object DraftFilter {
    enum class Reason(val plain: String) {
        CODE("a verification code"),
        CREDENTIAL("a password or key"),
        PAYMENT("payment details"),
        IDENTITY("an ID number"),
    }

    /** [lines] are (owner wrote it, text) as given; [heldBack] counts lines left out by reason; [masked] counts identifiers masked. */
    data class Result(val lines: List<Pair<Boolean, String>>, val heldBack: Map<Reason, Int>, val masked: Int) {
        val heldBackTotal: Int get() = heldBack.values.sum()

        /** True when nothing of the conversation itself would reach the model. */
        val nothingLeft: Boolean get() = lines.none { it.second != PLACEHOLDER }
    }

    const val PLACEHOLDER = "[message left out on this phone]"

    private val codeWords = Regex(
        "(?i)\\b(code|otp|pin|passcode|verification|verify|2fa|two[- ]factor|one[- ]time|security code|login code|sign[- ]in code|auth(entication)?)\\b",
    )
    private val codeToken = Regex("\\b(?:[A-Z]{1,3}-)?\\d{4,10}\\b|\\b\\d{3}[ -]\\d{3}\\b")
    private val credentialWords = Regex(
        "(?i)\\b(password|passwd|pwd|passphrase|api[ _-]?key|secret key|access token|auth token|private key|seed phrase|recovery phrase|mnemonic)\\b",
    )
    private val tokenLike = Regex(
        "-----BEGIN [A-Z ]*PRIVATE KEY-----|\\bsk-[A-Za-z0-9_-]{20,}|\\beyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}|\\b(?:sk|pk|rk)[-_](?:live|test|proj|ant)?[-_]?[A-Za-z0-9]{16,}\\b|\\bgh[pousr]_[A-Za-z0-9]{20,}\\b|\\bxox[abposr]-[A-Za-z0-9-]{10,}\\b|\\bAKIA[0-9A-Z]{16}\\b|\\bAIza[0-9A-Za-z_-]{30,}\\b",
    )
    private val cardCandidate = Regex("(?<![\\d])(?:\\d[ -]?){12,18}\\d(?![\\d])")
    private val cardSecurity = Regex("(?i)\\b(cvv|cvc|cvv2|card security code|expiry|exp\\.? date)\\b")
    private val bankWords = Regex("(?i)\\b(account (number|no\\.?)|acct\\.? ?(no\\.?|#)|routing (number|no\\.?)|sort code|iban|swift|bic)\\b")
    private val ibanCandidate = Regex("\\b[A-Z]{2}\\d{2}(?: ?[A-Z0-9]{4}){2,7}(?: ?[A-Z0-9]{1,4})?\\b")
    private val someDigits = Regex("\\d{3,}")

    /** A label for a government ID number. With digits next to it the line is left out; the label alone is ordinary talk. */
    private val idWords = Regex(
        "(?i)\\b(ssn|social security (number|no\\.?)|social insurance number|national insurance number|passport (number|no\\.?)|driver'?s? licen[cs]e (number|no\\.?)|tax id(entification)? number)\\b",
    )

    /** The shape of a US social security number, 123-45-6789, without the never-issued 000, 666, 9xx, 00 and 0000 blocks. */
    private val ssnShape = Regex("(?<!\\d)(?!000|666|9\\d\\d)\\d{3}-(?!00)\\d{2}-(?!0000)\\d{4}(?![\\d-])")
    /** A web address with a user name and password in it ("https://user:secret@host/"), which the email mask would only half hide. */
    private val urlCredentials = Regex("(?i)\\b[a-z][a-z0-9+.-]{1,15}://[^\\s/@:]+:[^\\s/@]+@[^\\s/]")

    /** "Authorization: Basic <base64>" (a pasted header). Plain "basic" in ordinary talk has no 12+ character base64 value after it. */
    private val basicAuth = Regex("(?i)\\bauthorization\\s*[:=]\\s*basic\\s+[A-Za-z0-9+/]{12,}={0,2}")

    /** A secret carried in a link's query ("?token=...", "&api_key=..."): the value must be 8+ characters. */
    private val querySecret = Regex(
        "(?i)[?&;](?:access[_-]?token|refresh[_-]?token|auth[_-]?token|id[_-]?token|token|secret|client[_-]?secret|password|passwd|pwd|api[_-]?key|apikey|signature|sig)=[^\\s&#]{8,}",
    )

    /**
     * "Bearer <token>" (an Authorization header or a pasted one). The word "bearer" alone is ordinary English ("the bearer of
     * this letter"), so it counts only when what follows looks like a token: 16+ token characters with at least one digit, or
     * 32+ token characters. A following plain word never matches.
     */
    private val bearerToken = Regex("""(?i)\bbearer\s+["']?([A-Za-z0-9\-._~+/=]{16,})""")

    private fun bearer(text: String): Boolean = bearerToken.findAll(text).any { m ->
        val t = m.groupValues[1].trimEnd('.', ',', ';')
        t.length >= 32 || (t.length >= 16 && t.any(Char::isDigit))
    }

    /** Single digits written apart ("4 8 2 9 1 3", "4-8-2-9"): joined before the code check so spacing does not hide a code. */
    private val spacedDigits = Regex("(?<!\\d)\\d(?:[ .-]\\d){3,9}(?!\\d)")

    /** Number words, for codes written out ("four eight two nine one three"). */
    private val numberWord = "(?:zero|oh|one|two|three|four|five|six|seven|eight|nine)"
    private val spelledCode = Regex("(?i)\\b$numberWord(?:[\\s,.-]+(?:and[\\s,.-]+)?$numberWord){3,}\\b")

    /**
     * A short label that usually introduces a password, followed by "is", ":" or "=" and a value. The value counts as a
     * password only when it looks like one: 6 to 64 characters with a letter and either a digit or a symbol. "login is tomorrow" and "wifi is down" do not match.
     */
    private val labelledSecret = Regex(
        """(?i)\b(pw|pass|pwd|login|log[ -]?in|sign[ -]?in|wifi|wi-fi|wlan|router)\b[\s]*(?:is|:|=)[\s]*(\S{4,64})""",
    )

    private fun labelledPassword(text: String): Boolean = labelledSecret.findAll(text).any { m ->
        val v = m.groupValues[2].trimEnd('.', ',', ';', '!', '?')
        if (v.length < 6) return@any false
        val letter = v.any(Char::isLetter)
        val digit = v.any(Char::isDigit)
        val symbol = v.any { !it.isLetterOrDigit() }
        val mixedCase = v.any(Char::isUpperCase) && v.any(Char::isLowerCase)
        letter && (digit || symbol)
    }

    private val email = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
    private val phone = Regex("(?<![\\w])\\+?\\d[\\d ().-]{5,}\\d(?![\\w])")

    /** Why [text] must stay out of a model request, or null when it may go (after masking). */
    fun check(raw: String): Reason? {
        val text = asciiDigits(raw)
        if (tokenLike.containsMatchIn(text)) return Reason.CREDENTIAL
        if (credentialWords.containsMatchIn(text)) return Reason.CREDENTIAL
        if (bearer(text)) return Reason.CREDENTIAL
        if (urlCredentials.containsMatchIn(text) || basicAuth.containsMatchIn(text) || querySecret.containsMatchIn(text)) return Reason.CREDENTIAL
        if (cardCandidate.findAll(text).any { luhn(it.value.filter(Char::isDigit)) }) return Reason.PAYMENT
        if (cardSecurity.containsMatchIn(text) && someDigits.containsMatchIn(text)) return Reason.PAYMENT
        if (bankWords.containsMatchIn(text) && someDigits.containsMatchIn(text)) return Reason.PAYMENT
        if (ibanCandidate.findAll(text).any { iban(it.value.replace(" ", "")) }) return Reason.PAYMENT
        if (idWords.containsMatchIn(text) && someDigits.containsMatchIn(text)) return Reason.IDENTITY
        if (ssnShape.containsMatchIn(text)) return Reason.IDENTITY
        if (codeWords.containsMatchIn(text)) {
            val joined = spacedDigits.replace(text) { m -> m.value.filter(Char::isDigit) }
            if (codeToken.containsMatchIn(joined)) return Reason.CODE
            if (spelledCode.containsMatchIn(text)) return Reason.CODE
        }
        if (labelledPassword(text)) return Reason.CREDENTIAL
        return null
    }

    /** [text] with email addresses and phone numbers (7 to 15 digits) replaced, and how many were replaced. */
    fun mask(raw: String): Pair<String, Int> {
        var n = 0
        val noMail = email.replace(asciiDigits(raw)) { n++; "[email]" }
        val noPhone = phone.replace(noMail) { m ->
            val digits = m.value.count(Char::isDigit)
            if (digits in 7..15) { n++; "[phone]" } else m.value
        }
        return noPhone to n
    }

    fun filter(history: List<Pair<Boolean, String>>): Result {
        val held = linkedMapOf<Reason, Int>()
        var masked = 0
        val out = history.map { (mine, text) ->
            val reason = check(text)
            if (reason != null) {
                held[reason] = (held[reason] ?: 0) + 1
                mine to PLACEHOLDER
            } else {
                val (m, k) = mask(text)
                masked += k
                mine to m
            }
        }
        return Result(out, held, masked)
    }

    /** The contact's label as the model may see it: a label that is a number or an address is masked. */
    fun label(contactLabel: String): String {
        if (check(contactLabel) != null) return "Contact"
        val (m, k) = mask(contactLabel)
        return if (k > 0) "Contact" else m
    }

    /** One plain sentence about what was left out or masked, or null when nothing was. */
    fun summary(r: Result): String? {
        val parts = ArrayList<String>()
        if (r.heldBackTotal > 0) {
            val why = r.heldBack.keys.joinToString(", ") { it.plain }
            parts += "${r.heldBackTotal} message${if (r.heldBackTotal == 1) "" else "s"} left out (looked like $why)"
        }
        if (r.masked > 0) parts += "${r.masked} phone number${if (r.masked == 1) "" else "s"} or email address${if (r.masked == 1) "" else "es"} masked"
        return if (parts.isEmpty()) null else parts.joinToString("; ") + "."
    }

    /** Digits of other scripts (full-width, Arabic-Indic, maths bold...) as ASCII, so the digit patterns still match. */
    private fun asciiDigits(s: String): String {
        if (s.all { it.code < 128 }) return s
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val d = if (cp > 127) Character.digit(cp, 10) else -1
            if (d >= 0) sb.append('0' + d) else sb.appendCodePoint(cp)
            i += Character.charCount(cp)
        }
        return sb.toString()
    }

    private fun luhn(digits: String): Boolean {
        if (digits.length !in 13..19 || digits.all { it == digits[0] }) return false
        var sum = 0
        digits.reversed().forEachIndexed { i, c ->
            var d = c - '0'
            if (i % 2 == 1) { d *= 2; if (d > 9) d -= 9 }
            sum += d
        }
        return sum % 10 == 0
    }

    private fun iban(s: String): Boolean {
        if (s.length !in 15..34) return false
        val moved = s.substring(4) + s.substring(0, 4)
        var rem = 0
        for (c in moved) {
            val v = if (c.isDigit()) (c - '0').toString() else (c - 'A' + 10).toString()
            for (d in v) rem = (rem * 10 + (d - '0')) % 97
        }
        return rem == 1
    }
}
