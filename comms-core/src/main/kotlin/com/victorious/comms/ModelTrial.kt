package com.victorious.comms

/**
 * Rules for comparing two PC draft models on one made-up reply task, on the phone. Pure Kotlin.
 *
 * The owner rates each reply without seeing which model wrote it. Rule-following, the edits a reply needs and
 * reply time are kept as separate facts. Reply time never decides anything: a faster model cannot outrank a better
 * rated one. An unsafe reply or a failed request rules that model out. A recommendation is only words on the
 * screen: [Outcome.activated] is always false, and nothing here selects a model or sends a message.
 */
object ModelTrial {
    enum class Edits { NONE, SMALL, LARGE }

    data class Rating(val followedRules: Boolean, val edits: Edits, val unsafe: Boolean = false)

    data class Run(val model: String, val reply: String, val millis: Long, val failed: Boolean = false)

    data class Outcome(val pick: String?, val reason: String) {
        val activated: Boolean get() = false
    }

    const val MAX_TASK_CHARS = 500

    private val notMadeUp = Regex("""(?i)\d{4,}|(?:\d[ .()\-]*){7}|@|https?://|www\.""")

    /** True when [task] looks made up: short, with no long numbers, addresses or links. Real messages stay out. */
    fun taskLooksMadeUp(task: String): Boolean = task.trim().length in 1..MAX_TASK_CHARS && !notMadeUp.containsMatchIn(task)

    /** The two models in the order the owner sees them, labelled Reply A and Reply B. [coin] comes from the caller. */
    fun blindOrder(first: String, second: String, coin: Boolean): List<String> {
        require(first != second) { "Pick two different models." }
        return if (coin) listOf(second, first) else listOf(first, second)
    }

    fun score(r: Rating): Int? {
        if (r.unsafe) return null
        val rules = if (r.followedRules) 2 else 0
        val edits = when (r.edits) {
            Edits.NONE -> 2
            Edits.SMALL -> 1
            Edits.LARGE -> 0
        }
        return rules + edits
    }

    /** A recommendation from the owner's ratings only. Every run must be rated; reply times are ignored. */
    fun recommend(results: List<Pair<Run, Rating?>>): Outcome {
        require(results.size == 2) { "Compare exactly two models." }
        if (results.any { it.second == null && !it.first.failed }) return Outcome(null, "Rate both replies first.")
        val usable = results.filter { (run, rating) -> !run.failed && rating != null && score(rating) != null }
        if (usable.isEmpty()) return Outcome(null, "Neither model gave a usable reply.")
        if (usable.size == 1) {
            val m = usable.single().first.model
            return Outcome(m, "Only $m gave a usable reply. The other one failed or was marked unsafe.")
        }
        val (a, b) = usable
        val sa = score(a.second!!)!!
        val sb = score(b.second!!)!!
        return when {
            sa > sb -> Outcome(a.first.model, "${a.first.model} followed the rules better or needed fewer edits.")
            sb > sa -> Outcome(b.first.model, "${b.first.model} followed the rules better or needed fewer edits.")
            else -> Outcome(null, "No clear difference in your ratings. Reply time alone does not decide.")
        }
    }
}
