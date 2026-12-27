package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SemanticSecretFilterTest {
    private class Recording : EmbeddingTransport {
        val sent = ArrayList<String>()
        override val model = "fake"
        override fun embed(texts: List<String>): List<FloatArray> {
            sent.addAll(texts)
            return texts.map { floatArrayOf(1f, 0f, 0f, 0f, 0f, 0f, 0f, 0f) }
        }
    }

    @Test fun aSecretLookingSearchIsNotSent() {
        val t = Recording()
        val r = SemanticRanker(t, VectorCache()).rank("Your verification code is 482913", listOf(SemanticCandidate(1, "dinner")), 10)
        assertTrue(r is SemanticOutcome.Unavailable)
        assertEquals(PcPromptFilter.SEARCH_BLOCKED, (r as SemanticOutcome.Unavailable).reason)
        assertTrue(t.sent.isEmpty())
    }

    @Test fun secretSavedMessagesAreNotSentForMeaningSearch() {
        val t = Recording()
        val corpus = listOf(
            SemanticCandidate(1, "dinner friday"),
            SemanticCandidate(2, "wifi is Bluebird42"),
            SemanticCandidate(3, "password is sunflower42"),
        )
        val r = SemanticRanker(t, VectorCache()).rank("dinner", corpus, 10)
        assertTrue(r is SemanticOutcome.Ranked)
        assertTrue(t.sent.contains("dinner"))
        assertTrue(t.sent.contains("dinner friday"))
        assertFalse(t.sent.any { it.contains("Bluebird42") || it.contains("sunflower42") })
    }

    @Test fun ordinarySearchStillGoes() {
        val t = Recording()
        SemanticRanker(t, VectorCache()).rank("dinner plans", listOf(SemanticCandidate(1, "supper at seven")), 10)
        assertEquals(listOf("dinner plans", "supper at seven"), t.sent)
    }
}
