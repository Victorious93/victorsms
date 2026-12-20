package com.victorious.comms

import java.util.Locale

/**
 * Optional "meaning" layer over [ArchiveSearch]. Full-text search always runs first; a semantic index may only ADD related words
 * to a query. It never reads or writes message bodies by itself, and none of the implementations here uses the network.
 */
interface SemanticIndex {
    val name: String

    /** False means [ArchiveSearch] behaves exactly like plain full-text search. */
    val available: Boolean

    /** Folded words that can stand in for [term] (not including the term itself). */
    fun related(term: String): List<String>

    /**
     * Nearest messages by meaning, for a future embedding provider. [ArchiveSearch] does not call this yet: it is the seam the
     * PC offload will use once the contract exists. Null means "not supported".
     */
    fun nearest(query: String, limit: Int): List<ScoredMessage>? = null
}

data class ScoredMessage(val messageId: Long, val score: Double)

/** The default: no semantic help at all. */
object NoSemanticIndex : SemanticIndex {
    override val name = "off"
    override val available = false
    override fun related(term: String): List<String> = emptyList()
}

/**
 * A small, fixed, English-only synonym table with a very light stemmer. Deterministic, on-device, no model and no network.
 * It trades precision for recall (a search for "cancel" also finds "postponed"), which is why search is off-by-default for it
 * and the results screen says which extra words were used.
 */
class SynonymIndex(groups: List<List<String>> = DEFAULT_GROUPS) : SemanticIndex {
    override val name = "synonyms"
    override val available = true

    private val byStem: Map<String, Int>
    private val members: List<List<String>>

    init {
        members = groups.map { g -> g.map { it.lowercase(Locale.ROOT) }.distinct() }
        val m = HashMap<String, Int>()
        members.forEachIndexed { i, g -> g.forEach { w -> m.putIfAbsent(stem(w), i) } }
        byStem = m
    }

    override fun related(term: String): List<String> {
        val t = term.lowercase(Locale.ROOT)
        val g = byStem[stem(t)] ?: return emptyList()
        return members[g].filter { it != t }
    }

    companion object {
        /** Drops a plural or tense ending from longer words so "cancelling" and "canceled" meet in the middle. */
        internal fun stem(w: String): String {
            // Applied until nothing more can be dropped, so "meetings" (-s, then -ing) meets "meeting" and "meet" in the middle.
            var cur = w
            while (cur.length >= 5) {
                val next = stemOnce(cur)
                if (next == cur) break
                cur = next
            }
            return cur
        }

        private fun stemOnce(w: String): String {
            for (suffix in listOf("ing", "ed", "es", "s")) if (w.endsWith(suffix) && w.length - suffix.length >= 4) return w.dropLast(suffix.length)
            return w
        }

        val DEFAULT_GROUPS: List<List<String>> = listOf(
            listOf("cancel", "canceled", "cancelled", "cancellation", "postpone", "postponed", "reschedule", "rescheduled"),
            listOf("meeting", "appointment", "meet", "session"),
            listOf("pay", "paid", "payment", "invoice", "bill", "fee", "owe", "owed"),
            listOf("money", "cash", "dollars", "funds"),
            listOf("address", "location", "directions", "venue"),
            listOf("late", "delay", "delayed"),
            listOf("thanks", "thank", "thx", "appreciate", "grateful"),
            listOf("yes", "yeah", "yep", "sure", "okay"),
            listOf("dinner", "lunch", "breakfast", "meal", "food"),
            listOf("phone", "number", "cell", "mobile"),
            listOf("birthday", "bday", "party"),
            listOf("photo", "picture", "pic", "image", "selfie"),
            listOf("urgent", "asap", "important", "emergency"),
            listOf("price", "cost", "quote", "estimate"),
            listOf("job", "work", "shift", "hiring"),
            listOf("car", "vehicle", "truck"),
            listOf("home", "house", "apartment"),
            listOf("doctor", "dentist", "clinic", "hospital"),
        )
    }
}

/** What a PC embedding endpoint will need once the VictorLinux contract exists. Nothing implements this in the app yet. */
interface EmbeddingTransport {
    /** One vector per text, in the same order. Throws [EmbeddingException] when the PC cannot answer. */
    fun embed(texts: List<String>): List<FloatArray>
    /** Name of the embedding model the PC used, for the in-memory cache. */
    val model: String get() = "pc"
}

/** Settings for the future PC offload. Disabled unless the owner turns it on AND a transport exists; neither does today. */
data class PcEmbeddingConfig(val enabled: Boolean = false, val endpoint: String? = null) {
    companion object { val DISABLED = PcEmbeddingConfig() }
}

/**
 * STUB for embedding search offloaded to the owner's PC over the mesh. The PC-side contract with VictorLinux does not exist, so
 * this class is never available, never calls its transport, never opens a socket, and returns nothing. It exists to fix the
 * shape of the seam and to test that "off" really is off.
 */
@Suppress("UNUSED_PARAMETER")
class PcEmbeddingIndex(val config: PcEmbeddingConfig = PcEmbeddingConfig.DISABLED, transport: EmbeddingTransport? = null) : SemanticIndex {
    override val name = "pc-embedding (stub)"
    override val available = false
    override fun related(term: String): List<String> = emptyList()
    override fun nearest(query: String, limit: Int): List<ScoredMessage>? = null
}
