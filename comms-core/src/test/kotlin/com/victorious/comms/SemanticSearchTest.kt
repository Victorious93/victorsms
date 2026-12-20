
package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Search by meaning on the PC: vector checks, ranking, merging with keyword results, and falling back. Synthetic messages only. */
class SemanticSearchTest {
    private fun v(vararg x: Float) = FloatArray(x.size) { x[it] }
    private val e1 = v(1f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)
    private val e2 = v(0f, 1f, 0f, 0f, 0f, 0f, 0f, 0f)
    private val near1 = v(0.9f, 0.1f, 0f, 0f, 0f, 0f, 0f, 0f)
    private val t0 = 1_800_000_000_000L

    @Test fun vectorChecksRejectBadVectors() {
        assertTrue(Vectors.valid(e1))
        assertFalse(Vectors.valid(null))
        assertFalse("too short", Vectors.valid(v(1f, 0f)))
        assertFalse("all zeros", Vectors.valid(FloatArray(8)))
        assertFalse("NaN", Vectors.valid(v(Float.NaN, 1f, 0f, 0f, 0f, 0f, 0f, 0f)))
        assertFalse("infinity", Vectors.valid(v(Float.POSITIVE_INFINITY, 1f, 0f, 0f, 0f, 0f, 0f, 0f)))
        assertFalse("too long", Vectors.valid(FloatArray(Vectors.MAX_DIM + 1) { 1f }))
    }

    @Test fun cosineIsOneForTheSameDirectionZeroForOrthogonalAndNullWhenItCannotCompare() {
        assertEquals(1.0, Vectors.cosine(e1, e1)!!, 1e-6)
        assertEquals(0.0, Vectors.cosine(e1, e2)!!, 1e-6)
        assertEquals(-1.0, Vectors.cosine(e1, v(-1f, 0f, 0f, 0f, 0f, 0f, 0f, 0f))!!, 1e-6)
        assertTrue(Vectors.cosine(e1, near1)!! > 0.9)
        assertNull(Vectors.cosine(e1, v(1f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)))
        assertNull(Vectors.cosine(e1, FloatArray(8)))
    }

    /** Maps text to a vector by a keyword, and counts calls and batch sizes. */
    private class FakeTransport(var fail: Boolean = false, var wrongCount: Boolean = false) : EmbeddingTransport {
        var calls = 0
        val batches = ArrayList<Int>()
        override val model = "fake-model"
        override fun embed(texts: List<String>): List<FloatArray> {
            calls++
            batches.add(texts.size)
            if (fail) throw EmbeddingException("Your PC could not be reached for search by meaning.")
            val out = texts.map { t ->
                val s = t.lowercase()
                when {
                    "dinner" in s || "meal" in s || "supper" in s -> floatArrayOf(1f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)
                    "car" in s -> floatArrayOf(0f, 1f, 0f, 0f, 0f, 0f, 0f, 0f)
                    else -> floatArrayOf(0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f)
                }
            }
            return if (wrongCount) out.drop(1) else out
        }
    }

    private val corpus = listOf(
        SemanticCandidate(1, "Are we still on for dinner friday"),
        SemanticCandidate(2, "The car needs an oil change"),
        SemanticCandidate(3, "Supper at seven works"),
        SemanticCandidate(4, "Random other topic"),
    )

    @Test fun rankingPutsMessagesWithASimilarMeaningFirstAndDropsUnrelatedOnes() {
        val r = SemanticRanker(FakeTransport(), VectorCache()).rank("dinner plans", corpus, 10) as SemanticOutcome.Ranked
        assertEquals(listOf(3L, 1L), r.hits.map { it.messageId })
        assertEquals(4, r.indexed)
        assertEquals("fake-model", r.model)
    }

    @Test fun theLimitIsRespected() {
        val r = SemanticRanker(FakeTransport(), VectorCache()).rank("dinner", corpus, 1) as SemanticOutcome.Ranked
        assertEquals(1, r.hits.size)
    }

    @Test fun vectorsAreCachedSoTheSameMessagesAreNotSentTwice() {
        val t = FakeTransport()
        val cache = VectorCache()
        val ranker = SemanticRanker(t, cache)
        ranker.rank("dinner", corpus, 10)
        val afterFirst = t.calls
        ranker.rank("supper", corpus, 10)
        assertEquals("only the new query is embedded the second time", afterFirst + 1, t.calls)
        assertEquals(4, cache.size())
        cache.useModel("another-model")
        assertEquals("a different model empties the cache", 0, cache.size())
    }

    @Test fun largeArchivesAreSentInBoundedBatches() {
        val t = FakeTransport()
        val many = (1..70).map { SemanticCandidate(it.toLong(), "message " + it) }
        SemanticRanker(t, VectorCache()).rank("query", many, 10)
        assertTrue(t.batches.all { it <= EmbeddingLimits.MAX_BATCH })
        assertEquals(70 + 1, t.batches.sum())
    }

    @Test fun theCacheIsBounded() {
        val cache = VectorCache(maxEntries = 3)
        for (i in 1..5) cache.put(i.toLong(), e1)
        assertEquals(3, cache.size())
        assertNull(cache[1])
    }

    @Test fun aPcThatFailsGivesAPlainReasonInsteadOfThrowing() {
        val r = SemanticRanker(FakeTransport(fail = true), VectorCache()).rank("dinner", corpus, 10)
        assertTrue(r is SemanticOutcome.Unavailable)
        assertTrue((r as SemanticOutcome.Unavailable).reason.contains("PC"))
    }

    @Test fun aWrongNumberOfVectorsIsRefused() {
        val r = SemanticRanker(FakeTransport(wrongCount = true), VectorCache()).rank("dinner", corpus, 10)
        assertTrue(r is SemanticOutcome.Unavailable)
    }

    @Test fun anEmptyQueryIsRefusedWithoutCallingThePc() {
        val t = FakeTransport()
        assertTrue(SemanticRanker(t, VectorCache()).rank("   ", corpus, 10) is SemanticOutcome.Unavailable)
        assertEquals(0, t.calls)
    }

    private fun hit(id: Long) = SearchHit(id, 1, "t", "sms", Direction.IN, "s", t0, "live", "owner", 1.0, Snippet("", emptyList()))

    @Test fun mergingKeepsBothListsAndLiftsMessagesFoundByBoth() {
        val merged = HybridMerge.merge(listOf(hit(1), hit(2), hit(3)), listOf(ScoredMessage(3, 0.9), ScoredMessage(4, 0.8)), 10)
        assertEquals(setOf(1L, 2L, 3L, 4L), merged.map { it.first }.toSet())
        assertEquals("found by both keyword and meaning", 3L, merged.first().first)
        assertEquals(2, HybridMerge.merge(listOf(hit(1), hit(2), hit(3)), emptyList(), 2).size)
        assertEquals(listOf(1L, 2L, 3L), HybridMerge.merge(listOf(hit(1), hit(2), hit(3)), emptyList(), 10).map { it.first })
        assertEquals(listOf(9L), HybridMerge.merge(emptyList(), listOf(ScoredMessage(9, 0.5)), 10).map { it.first })
    }

    @Test fun candidatesAndHitsByIdsRespectTheFilterAndTheLimit() {
        val (a, _) = newArchive()
        val c1 = a.createConversation("sms", "", "alex", "Alex", false)
        val c2 = a.createConversation("telegram", "", "sam", "Sam", false)
        a.recordLive(c1, Direction.IN, "peer", "Peer", "dinner on friday", t0, null)
        a.recordLive(c1, Direction.IN, "peer", "Peer", "car trouble", t0 + 1, null)
        a.recordLive(c2, Direction.IN, "peer", "Peer", "supper plans", t0 + 2, null)
        val s = ArchiveSearch(a)
        val (all, more) = s.candidates(limit = 10)
        assertEquals(3, all.size)
        assertFalse(more)
        assertEquals("newest first", "supper plans", all.first().body)
        val (smsOnly, _) = s.candidates(SearchFilter(providers = setOf("sms")), 10)
        assertEquals(2, smsOnly.size)
        val (limited, capped) = s.candidates(limit = 2)
        assertEquals(2, limited.size)
        assertTrue(capped)
        val hits = s.hitsByIds(listOf(all[2].messageId, all[0].messageId), "dinner")
        assertEquals(listOf(all[2].messageId, all[0].messageId), hits.map { it.messageId })
        assertEquals("Alex", hits[0].conversationTitle)
        assertTrue(s.hitsByIds(emptyList(), "x").isEmpty())
    }
}
