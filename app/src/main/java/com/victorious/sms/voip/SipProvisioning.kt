package com.victorious.sms.voip

/**
 * Pure provisioning helpers for the voip edition's setup screen (unit-tested; shared sources so CI tests them).
 * Input is what `victor-voip add-device` prints, either pasted or read from its QR code. Nothing here logs, and no
 * error message ever contains the password, the pin or the raw input.
 */
object SipProvisioning {
    /** A QR code or paste larger than this is refused before parsing. */
    const val MAX_INPUT_CHARS = 4096

    /** What the owner confirms before anything is saved. Contains no password. */
    data class Review(val server: String, val account: String, val displayName: String, val pinGroups: String, val pinShort: String)

    /**
     * Pulls the JSON object out of a paste or QR payload: tolerates surrounding whitespace, a Markdown code fence,
     * or a `victor-voip:` prefix. Returns null if there is no single JSON object.
     */
    fun extractJson(raw: String): String? {
        if (raw.length > MAX_INPUT_CHARS) return null
        var t = raw.trim()
        if (t.startsWith("victor-voip:", ignoreCase = true)) t = t.substringAfter(':').trim()
        if (t.startsWith("```")) t = t.removePrefix("```").removePrefix("json").removeSuffix("```").trim()
        val start = t.indexOf('{'); val end = t.lastIndexOf('}')
        if (start != 0 || end != t.length - 1) return null
        return t
    }

    /** Parse + validate. The failure message is a fixed, safe string from [SipConfig.parse] or this function. */
    fun parse(raw: String): Result<SipConfig> {
        val json = extractJson(raw) ?: return Result.failure(IllegalArgumentException(
            if (raw.length > MAX_INPUT_CHARS) "input is too large" else "not a victor-voip provisioning code"))
        return SipConfig.parse(json).recoverCatching { e ->
            // org.json messages can quote the input; keep only our own require() messages.
            val safe = (e as? IllegalArgumentException)?.message?.takeIf { it in SAFE_MESSAGES } ?: "the provisioning code is incomplete or malformed"
            throw IllegalArgumentException(safe)
        }
    }

    private val SAFE_MESSAGES = setOf("only TLS is supported", "SRTP must be required", "bad domain", "bad port", "bad username", "password too weak", "bad certificate pin")

    /** Uppercase colon-separated fingerprint, the format `openssl x509 -fingerprint -sha256` prints. */
    fun groupPin(pin: String): String = CertPin.normalizePin(pin)?.uppercase()?.chunked(2)?.joinToString(":") ?: "invalid"

    fun review(c: SipConfig): Review {
        val grouped = groupPin(c.serverCertSha256)
        return Review(
            server = "${c.domain}:${c.port} (TLS, SRTP required)",
            account = c.username,
            displayName = c.displayName,
            pinGroups = grouped,
            pinShort = grouped.split(":").let { if (it.size >= 8) it.take(4).joinToString(":") + " … " + it.takeLast(4).joinToString(":") else grouped },
        )
    }

    /** Owner-facing text for a [CertPin.check] result. Never includes the pin or certificate bytes. */
    fun describe(v: CertPin.Verdict): String = when (v) {
        is CertPin.Verdict.Pinned -> "Connected: the server's certificate matches the pin."
        is CertPin.Verdict.Refused -> "Refused: ${v.reason}."
    }
}
