package com.victorious.sms.sms

/**
 * iPhone reactions sent over SMS (roadmap 10d, like Google Messages). When an iPhone user reacts to a text from an Android
 * phone, Messages on the iPhone sends a plain text such as `Liked “see you at 3”` or, since iOS 18, `Reacted 😂 to “see you
 * at 3”`. With the opt-in switch on, the SMS thread shows such a text as an emoji under the text it quotes instead of a
 * separate bubble. Texts that do not match a message in the thread stay ordinary texts, and nothing in the phone's SMS
 * store changes. The wording is [Likely] Apple's (widely reported); it is not read from Apple's code. Pure Kotlin, JVM-tested.
 */
object IphoneReactions {
    const val PREFS = "iphone_reactions"
    const val KEY_ON = "show_as_reactions"

    fun enabled(ctx: android.content.Context): Boolean =
        ctx.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).getBoolean(KEY_ON, false)

    fun setEnabled(ctx: android.content.Context, on: Boolean) {
        ctx.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit().putBoolean(KEY_ON, on).apply()
    }

    /** A text read as a reaction: [emoji] added (or removed when [removed]) on the message whose text is [quote]. */
    data class Parsed(val emoji: String, val quote: String, val removed: Boolean, val cut: Boolean)

    /** One text of the thread, oldest first. [incoming] is false for texts sent from this phone. */
    data class Msg(val id: Long, val body: String, val dateMs: Long, val incoming: Boolean)

    /** Texts to hide (they became reactions) and the emoji to show under each target message, in the order they came. */
    data class Result(val hidden: Set<Long>, val reactions: Map<Long, List<String>>)

    private val tapbacks = listOf(
        "Liked" to "👍", "Loved" to "❤️", "Disliked" to "👎", "Laughed at" to "😂", "Emphasized" to "‼️", "Questioned" to "❓",
    )
    private val removals = listOf(
        "Removed a like from" to "👍", "Removed a heart from" to "❤️", "Removed a dislike from" to "👎",
        "Removed a laugh from" to "😂", "Removed an exclamation from" to "‼️", "Removed a question mark from" to "❓",
    )
    private const val MAX_EMOJI_CHARS = 16

    /** Reads [body] as a reaction, or null when it is an ordinary text. */
    fun parse(body: String): Parsed? {
        val text = body.trim()
        for ((verb, emoji) in removals) quoted(text, "$verb ")?.let { (q, cut) -> return Parsed(emoji, q, removed = true, cut = cut) }
        for ((verb, emoji) in tapbacks) quoted(text, "$verb ")?.let { (q, cut) -> return Parsed(emoji, q, removed = false, cut = cut) }
        // iOS 18: "Reacted 😂 to “…”" and "Removed 😂 from “…”".
        emojiForm(text, "Reacted ", " to ")?.let { (e, q, cut) -> return Parsed(e, q, removed = false, cut = cut) }
        emojiForm(text, "Removed ", " from ")?.let { (e, q, cut) -> return Parsed(e, q, removed = true, cut = cut) }
        return null
    }

    private fun emojiForm(text: String, start: String, joiner: String): Triple<String, String, Boolean>? {
        if (!text.startsWith(start)) return null
        val at = text.indexOf(joiner, start.length)
        if (at <= start.length) return null
        val emoji = text.substring(start.length, at)
        if (emoji.length > MAX_EMOJI_CHARS || emoji.any { it.isLetterOrDigit() || it.isWhitespace() }) return null
        val (q, cut) = quoted(text.substring(at), joiner) ?: return null
        return Triple(emoji, q, cut)
    }

    /** The quoted text after [prefix], between curly or straight double quotes; [cut] when it ends with an ellipsis. */
    private fun quoted(text: String, prefix: String): Pair<String, Boolean>? {
        if (!text.startsWith(prefix)) return null
        val rest = text.substring(prefix.length)
        if (rest.length < 2) return null
        val open = rest.first()
        val close = rest.last()
        val ok = (open == '“' && close == '”') || (open == '"' && close == '"')
        if (!ok) return null
        var q = rest.substring(1, rest.length - 1)
        if (q.isBlank()) return null
        var cut = false
        if (q.endsWith("…")) { q = q.dropLast(1); cut = true } else if (q.endsWith("...")) { q = q.dropLast(3); cut = true }
        return q.trim() to cut
    }

    private fun norm(s: String) = s.trim().replace(Regex("\\s+"), " ")

    /**
     * Turns incoming reaction texts in [messages] (oldest first) into reactions on the newest earlier message whose text is
     * the quote (or starts with it, when the iPhone cut it). Texts sent from this phone and reactions with no match stay as
     * they are. A removal takes away the latest matching emoji on its target; a removal with no target is hidden only if it
     * matched a target. A message that is itself a reaction is never a target.
     */
    fun apply(messages: List<Msg>): Result {
        val hidden = LinkedHashSet<Long>()
        val reactions = LinkedHashMap<Long, MutableList<String>>()
        val parsed = messages.associate { m -> m.id to (if (m.incoming) parse(m.body) else null) }
        messages.forEachIndexed { i, m ->
            val p = parsed[m.id] ?: return@forEachIndexed
            val quote = norm(p.quote)
            if (quote.isEmpty()) return@forEachIndexed
            val target = (i - 1 downTo 0).asSequence().map { messages[it] }.firstOrNull { t ->
                t.id !in hidden && parsed[t.id] == null && t.dateMs <= m.dateMs && norm(t.body).let { b -> b == quote || (p.cut && b.startsWith(quote)) }
            } ?: return@forEachIndexed
            val list = reactions.getOrPut(target.id) { mutableListOf() }
            if (p.removed) {
                val at = list.lastIndexOf(p.emoji)
                if (at >= 0) list.removeAt(at)
                if (list.isEmpty()) reactions.remove(target.id)
            } else list += p.emoji
            hidden += m.id
        }
        return Result(hidden, reactions)
    }
}
