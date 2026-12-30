package com.victorious.sms.assist

/** Only fixed phrases cross into a draft. Labels and source ids stay local for review. */
internal data class ThreadStyle(
    val profile: String,
    val sources: List<String>,
    val guidance: String,
)

internal fun threadStyles(thread: Long, rows: List<Lesson>): List<ThreadStyle> {
    if (thread <= 0) return emptyList()
    return rows.filter { it.thread == thread }.groupBy { it.profile }.mapNotNull { (profile, group) ->
        if (group.any { it.split != "train" }) return@mapNotNull null
        val samples = group.filter { teachable(it.reply) }.takeLast(20)
        if (samples.size < 2) return@mapNotNull null
        val replies = samples.map { it.reply.trim() }
        val lengths = replies.map { it.split(Regex("\\s+")).size }.sorted()
        val hints = mutableListOf<String>()
        if (lengths[lengths.size / 2] <= 8) hints.add("Prefer brief replies.")
        fun common(matches: (String) -> Boolean) = replies.count(matches) * 4 >= replies.size * 3
        if (common { s -> s.any { it.isLowerCase() } && s.none { it.isUpperCase() } }) {
            hints.add("Prefer lowercase for casual wording.")
        }
        if (common { it.last().isLetterOrDigit() }) hints.add("Usually skip the final period.")
        if (common { it.endsWith('!') }) hints.add("Use exclamation marks when appropriate.")
        if (hints.isEmpty()) return@mapNotNull null
        ThreadStyle(profile, samples.map { it.id }, hints.joinToString(" "))
    }
}

internal fun Drafter.Prepared.withThreadStyle(style: ThreadStyle?, available: List<ThreadStyle>): Drafter.Prepared {
    if (style == null) return this
    check(style in available) { "Lessons changed. Review this draft again." }
    check(messages.first().role == "system")
    val system = ChatMsg("system", messages.first().content + "\nStyle for this reply: " + style.guidance)
    return copy(messages = listOf(system) + messages.drop(1))
}
