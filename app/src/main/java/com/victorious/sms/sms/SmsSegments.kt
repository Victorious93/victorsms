package com.victorious.sms.sms

/**
 * How many SMS parts a text becomes (3GPP TS 23.038 / 23.040), for the compose screen. Pure Kotlin, unit-tested.
 * GSM 7-bit: 160 characters in one part, 153 per part when split; the extension characters (such as € and {) take two.
 * Anything outside the GSM alphabet sends the whole text as UCS-2: 70 in one part, 67 per part when split, and a
 * character outside the Basic Multilingual Plane (most emoji) takes two. Carriers may use national language tables or
 * turn long texts into MMS, so this is an estimate shown to the owner, never a limit on sending.
 */
object SmsSegments {
    data class Info(val parts: Int, val unicode: Boolean, val leftInPart: Int)

    /** Above this many parts the compose screen warns that carriers may convert or refuse the text. */
    const val WARN_PARTS = 10

    private const val BASIC = "@£\$¥èéùìòÇ\nØø\rÅåΔ_ΦΓΛΩΠΨΣΘΞ\u001BÆæßÉ !\"#¤%&'()*+,-./0123456789:;<=>?" +
        "¡ABCDEFGHIJKLMNOPQRSTUVWXYZÄÖÑÜ§¿abcdefghijklmnopqrstuvwxyzäöñüà"
    private const val EXTENDED = "\u000C^{}\\[~]|€"

    fun info(text: String): Info {
        if (text.isEmpty()) return Info(0, false, 160)
        var septets = 0
        var gsm = true
        for (c in text) {
            when {
                c in BASIC -> septets += 1
                c in EXTENDED -> septets += 2
                else -> { gsm = false; break }
            }
        }
        return if (gsm) split(septets, single = 160, multi = 153, unicode = false)
        else split(text.length, single = 70, multi = 67, unicode = true)   // UTF-16 code units, as UCS-2 counts them
    }

    private fun split(units: Int, single: Int, multi: Int, unicode: Boolean): Info =
        if (units <= single) Info(1, unicode, single - units)
        else {
            val parts = (units + multi - 1) / multi
            Info(parts, unicode, parts * multi - units)
        }

    /** The line shown under the text box, or null when a one-part text has plenty of room. */
    fun label(text: String, billedPerPart: Boolean): String? {
        val i = info(text)
        if (i.parts == 0 || (i.parts == 1 && i.leftInPart > 20)) return null
        val base = if (i.parts == 1) "${i.leftInPart} characters left in this SMS"
            else "Sends as ${i.parts} SMS parts · ${i.leftInPart} left in the last"
        val why = if (i.unicode && i.parts > 1) " (special characters or emoji make parts shorter)" else ""
        val cost = if (billedPerPart && i.parts > 1) " · Twilio bills each part" else ""
        val warn = if (i.parts > WARN_PARTS) ". Some carriers turn texts this long into MMS or refuse them." else ""
        return base + why + cost + warn
    }
}
