
package com.victorious.mail

/**
 * Names of incoming attachments that were left out because they were over the size limit (see MAX_ATTACHMENT_BYTES).
 * The names come from the sender, so they are cleaned before they are stored or shown.
 */
object OmittedAttachments {
    const val MAX_NAMES = 20
    const val MAX_NAME_CHARS = 120
    const val UNNAMED = "attachment"

    /** One name: control and invisible formatting characters removed, whitespace collapsed, trimmed, at most MAX_NAME_CHARS characters. */
    fun cleanName(raw: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < raw.length) {
            val cp = raw.codePointAt(i)
            i += Character.charCount(cp)
            val type = Character.getType(cp)
            if (type == Character.CONTROL.toInt() || type == Character.FORMAT.toInt() || type == Character.SURROGATE.toInt() ||
                type == Character.PRIVATE_USE.toInt() || type == Character.LINE_SEPARATOR.toInt() || type == Character.PARAGRAPH_SEPARATOR.toInt()
            ) {
                if (Character.isWhitespace(cp) || cp == 9) sb.append(' ')
                continue
            }
            sb.appendCodePoint(cp)
        }
        val s = sb.toString().replace(Regex("\\s+"), " ").trim()
        if (s.isEmpty()) return UNNAMED
        if (s.length <= MAX_NAME_CHARS) return s
        var cut = s.substring(0, MAX_NAME_CHARS - 1)
        if (cut.last().isHighSurrogate()) cut = cut.dropLast(1)
        return cut + "…"
    }

    /** Cleans every name and keeps at most MAX_NAMES of them. */
    fun clean(names: List<String>): List<String> = names.take(MAX_NAMES).map { cleanName(it) }

    /** Notice for the mail reader. Empty when nothing was left out. */
    fun readerNotice(names: List<String>): List<String> {
        val n = clean(names)
        if (n.isEmpty()) return emptyList()
        val head = if (n.size == 1) "1 attachment was not downloaded" else n.size.toString() + " attachments were not downloaded"
        return listOf(head + ": over the 25 MiB incoming attachment limit. Still on the mail server, not on this phone.") + n.map { "• " + it } + moreLine(names.size)
    }

    /** Warning for the forward composer. Null unless this is a forward of a message that had omitted attachments. */
    fun forwardWarning(mode: String, names: List<String>): String? {
        if (mode != "forward" || names.isEmpty()) return null
        val n = clean(names)
        val what = if (n.size == 1) "1 attachment" else n.size.toString() + " attachments"
        val extra = moreLine(names.size).firstOrNull()?.let { " " + it }.orEmpty()
        return "Not included in this forward: " + what + " over the 25 MiB incoming attachment limit (" + n.joinToString(", ") + ")." + extra +
            " They were never downloaded to this phone and stay on the mail server."
    }

    private fun moreLine(total: Int): List<String> = if (total > MAX_NAMES) listOf("… and " + (total - MAX_NAMES) + " more") else emptyList()
}
