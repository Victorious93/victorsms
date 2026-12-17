package com.victorious.sms.matrix

/** One reaction under a Matrix message: the emoji (or text) key, how many people used it, and whether the owner did. */
data class ReactionChip(val key: String, val count: Int, val mine: Boolean)

/** The message a reply answers, as a one-line quote above the reply. */
data class ReplyQuote(val sender: String, val text: String)

/**
 * Pure helpers for reactions and replies in Matrix chats. The SDK does the sending (`Timeline.toggleReaction`,
 * `Timeline.sendReply`); this file only shapes what the screen shows, so it is tested on the JVM.
 */
object Reactions {
    /** Offered when the owner taps a message. Any reaction already on the message can also be tapped to add or remove theirs. */
    val QUICK = listOf("👍", "❤️", "😂", "😮", "😢", "🙏")

    /** Longest quote shown above a reply or in the "Replying to" line. */
    const val QUOTE_CHARS = 80

    /**
     * Turns the SDK's reactions (key to sender ids) into chips: empty keys and keys with no senders dropped, the
     * same sender counted once, most used first, ties kept in the order the SDK gave.
     */
    fun chips(reactions: List<Pair<String, List<String>>>, me: String): List<ReactionChip> =
        reactions.mapIndexedNotNull { i, (key, senders) ->
            val distinct = senders.toSet()
            if (key.isBlank() || distinct.isEmpty()) null else Triple(i, key, distinct)
        }
            .sortedWith(compareByDescending<Triple<Int, String, Set<String>>> { it.third.size }.thenBy { it.first })
            .map { (_, key, senders) -> ReactionChip(key, senders.size, me in senders) }

    /**
     * Removes the quoted "> <@user> ..." lines that older clients and many bridges put at the top of a reply's body,
     * because the app shows the quote itself. A body that is only quote lines is left as it is.
     */
    fun stripReplyFallback(body: String): String {
        if (!body.startsWith(">")) return body
        val lines = body.lines()
        val firstOwn = lines.indexOfFirst { !it.startsWith(">") }
        if (firstOwn < 0) return body
        val rest = lines.drop(firstOwn).dropWhile { it.isBlank() }
        return if (rest.isEmpty()) body else rest.joinToString("\n")
    }

    /** One line, whitespace folded, cut to [QUOTE_CHARS] with an ellipsis. */
    fun quote(text: String): String {
        val one = text.replace(Regex("\\s+"), " ").trim()
        return if (one.length <= QUOTE_CHARS) one else one.take(QUOTE_CHARS - 1).trimEnd() + "…"
    }
}
