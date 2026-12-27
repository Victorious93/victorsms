
package com.victorious.comms

import kotlin.math.sqrt

/**
 * Victorious Framework: search by meaning, offloaded to the owner's PC. Pure Kotlin, no network here: the app supplies an
 * [EmbeddingTransport] that calls the PC. Everything is opt-in and owner-triggered; nothing runs in the background.
 *
 * Vectors are kept in memory only (a bounded cache that lives as long as the search screen) and are never written to disk.
 */
object Vectors {
    const val MAX_DIM = 4096
    const val MIN_DIM = 8

    /** A vector is usable when it has a sane size, only finite numbers, and is not all zeros. */
    fun valid(v: FloatArray?): Boolean {
        if (v == null || v.size < MIN_DIM || v.size > MAX_DIM) return false
        var sum = 0.0
        for (x in v) {
            if (!x.isFinite()) return false
            sum += x.toDouble() * x.toDouble()
        }
        return sum > 0.0 && sum.isFinite()
    }

    /** Cosine similarity in -1..1, or null when the vectors cannot be compared (invalid, or different sizes). */
    fun cosine(a: FloatArray, b: FloatArray): Double? {
        if (a.size != b.size || !valid(a) || !valid(b)) return null
        var dot = 0.0; var na = 0.0; var nb = 0.0
        for (i in a.indices) {
            val x = a[i].toDouble(); val y = b[i].toDouble()
            dot += x * y; na += x * x; nb += y * y
        }
        val d = dot / (sqrt(na) * sqrt(nb))
        return if (d.isFinite()) d.coerceIn(-1.0, 1.0) else null
    }
}

/** Limits shared by the PC shim contract and the app. */
object EmbeddingLimits {
    const val MAX_BATCH = 32
    const val MAX_TEXT_CHARS = 2_000
    const val MAX_QUERY_CHARS = 200
}

/** A bounded in-memory cache of message vectors for one model. Oldest entries go first. Not thread safe by itself; callers synchronize. */
class VectorCache(private val maxEntries: Int = 4_000) {
    private val map = object : LinkedHashMap<Long, FloatArray>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, FloatArray>?): Boolean = size > maxEntries
    }
    var model: String? = null
        private set

    /** A different model means different vectors: the cache is emptied. */
    fun useModel(name: String) { if (model != name) { map.clear(); model = name } }
    operator fun get(id: Long): FloatArray? = map[id]
    fun put(id: Long, v: FloatArray) { if (Vectors.valid(v)) map[id] = v }
    fun size() = map.size
    fun clear() = map.clear()
}

/** One message the meaning search may rank. */
data class SemanticCandidate(val messageId: Long, val body: String)

sealed interface SemanticOutcome {
    /** Ranked by meaning, best first. [indexed] is how many messages were compared; [partial] means the archive was larger than the scan limit. */
    data class Ranked(val hits: List<ScoredMessage>, val indexed: Int, val partial: Boolean, val model: String) : SemanticOutcome
    /** The PC could not be used. [reason] is a plain sentence; the caller keeps the keyword results. */
    data class Unavailable(val reason: String) : SemanticOutcome
}

/**
 * Ranks archive messages by meaning. The caller gives the messages to compare (already limited to what the owner may see and to the
 * filters on screen). Only missing vectors are asked from the PC, in batches of at most [EmbeddingLimits.MAX_BATCH].
 */
class SemanticRanker(
    private val transport: EmbeddingTransport,
    private val cache: VectorCache,
    private val minSimilarity: Double = 0.35,
) {
    @Synchronized
    fun rank(query: String, candidates: List<SemanticCandidate>, limit: Int, partial: Boolean = false): SemanticOutcome {
        val q = query.trim().take(EmbeddingLimits.MAX_QUERY_CHARS)
        if (q.isEmpty()) return SemanticOutcome.Unavailable("Type something to search for.")
        PcPromptFilter.searchBlock(q)?.let { return SemanticOutcome.Unavailable(it) }
        val safeCandidates = candidates.filter { !PcPromptFilter.secretMessage(it.body) }
        return try {
            rankSafe(q, safeCandidates, limit, partial)
        } catch (e: EmbeddingException) {
            SemanticOutcome.Unavailable(e.message ?: "Your PC could not make the search.")
        } catch (e: Exception) {
            SemanticOutcome.Unavailable("Your PC could not be reached for search by meaning.")
        }
    }

    private fun rankSafe(q: String, candidates: List<SemanticCandidate>, limit: Int, partial: Boolean): SemanticOutcome {
        return try {
            val queryVector = embedBatch(listOf(q)).single()
            if (!Vectors.valid(queryVector)) return SemanticOutcome.Unavailable("Your PC returned an unusable result for the search words.")
            val missing = candidates.filter { cache[it.messageId] == null }
            for (chunk in missing.chunked(EmbeddingLimits.MAX_BATCH)) {
                val vectors = embedBatch(chunk.map { it.body.take(EmbeddingLimits.MAX_TEXT_CHARS) })
                chunk.forEachIndexed { i, c -> cache.put(c.messageId, vectors[i]) }
            }
            val scored = ArrayList<ScoredMessage>()
            var compared = 0
            for (c in candidates) {
                val v = cache[c.messageId] ?: continue
                val s = Vectors.cosine(queryVector, v) ?: continue
                compared++
                if (s >= minSimilarity) scored.add(ScoredMessage(c.messageId, s))
            }
            scored.sortWith(compareByDescending<ScoredMessage> { it.score }.thenByDescending { it.messageId })
            SemanticOutcome.Ranked(scored.take(limit.coerceAtLeast(1)), compared, partial, transport.model)
        } catch (e: EmbeddingException) {
            SemanticOutcome.Unavailable(e.message ?: "Your PC could not make the search.")
        } catch (e: Exception) {
            SemanticOutcome.Unavailable("Your PC could not be reached for search by meaning.")
        }
    }

    private fun embedBatch(texts: List<String>): List<FloatArray> {
        val out = transport.embed(texts)
        if (out.size != texts.size) throw EmbeddingException("Your PC returned the wrong number of results.")
        return out
    }
}

class EmbeddingException(message: String) : Exception(message)

/** Merges keyword results and meaning results by rank (reciprocal rank fusion), so a message found by both rises. */
object HybridMerge {
    private const val K = 60.0

    fun merge(keyword: List<SearchHit>, meaning: List<ScoredMessage>, limit: Int): List<Pair<Long, Double>> {
        val score = LinkedHashMap<Long, Double>()
        keyword.forEachIndexed { i, h -> score[h.messageId] = (score[h.messageId] ?: 0.0) + 1.0 / (K + i + 1) }
        meaning.forEachIndexed { i, s -> score[s.messageId] = (score[s.messageId] ?: 0.0) + 1.0 / (K + i + 1) }
        return score.entries.map { it.key to it.value }
            .sortedWith(compareByDescending<Pair<Long, Double>> { it.second }.thenByDescending { it.first })
            .take(limit.coerceAtLeast(1))
    }
}
