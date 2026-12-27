package com.victorious.sms.assist

import com.victorious.sms.bridge.CallerIdentity
import com.victorious.sms.bridge.IncomingDraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** PC node status parsing (victorlinux_node_v1), address handling, and the read-only draft queue summary. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PcNodeStatusTest {
    private val node = """
        {"contract":"victorlinux_node_v1","protocol":{"major":1,"minor":0},"node":{"role":"victorlinux-pc","name":"victorlinux-pc"},
         "services":{"llm":{"reachable":true,"ready":true,"default_model":"qwen2.5:14b","default_model_present":true,"approved_models":["qwen2.5:14b","llama3.1:8b"],"approved_count":2},
         "tts":{"installed":true,"loaded":false,"device":null,"ready":true,"consented_voices":2},
         "embeddings":{"enabled":true,"model":"nomic-embed-text","model_installed":true,"ready":true}},
         "gpu":{"checked":true,"available":true,"backend":"rocm"}}
    """.trimIndent()

    @Test fun parsesTheNodeContract() {
        val n = PcNodeStatus.parseNode(node)!!
        assertEquals("victorlinux-pc", n.nodeName)
        assertTrue(n.llmReady)
        assertEquals(listOf("qwen2.5:14b", "llama3.1:8b"), n.approvedModels)
        assertEquals(true, n.ttsReady)
        assertEquals(2, n.consentedVoices)
        assertTrue(n.embeddingsReady)
        assertEquals("nomic-embed-text", n.embeddingsModel)
        assertEquals("rocm", n.gpuBackend)
        assertFalse(n.legacy)
    }

    @Test fun rejectsOtherContractsAndGarbage() {
        assertNull(PcNodeStatus.parseNode("""{"ok":true}"""))
        assertNull(PcNodeStatus.parseNode("""{"contract":"other_v1","services":{}}"""))
        assertNull(PcNodeStatus.parseNode("not json"))
        assertNull(PcNodeStatus.parseNode(""))
    }

    @Test fun missingServicesAreReportedNotReadyNotCrash() {
        val n = PcNodeStatus.parseNode("""{"contract":"victorlinux_node_v1","services":{}}""")!!
        assertFalse(n.llmReady)
        assertNull(n.ttsReady)
        assertNull(n.consentedVoices)
        assertFalse(n.embeddingsEnabled)
    }

    @Test fun dropsUnsafeModelNamesAndNodeNames() {
        val n = PcNodeStatus.parseNode(
            """{"contract":"victorlinux_node_v1","node":{"name":"<script> x"},"services":{"llm":{"approved_models":["ok:1","/home/alex/secret",""]},"embeddings":{"model":"a b"}}}""",
        )!!
        assertNull(n.nodeName)
        assertEquals(listOf("ok:1"), n.approvedModels)
        assertNull(n.embeddingsModel)
    }

    @Test fun mapsTheOlderStatusAnswer() {
        val n = PcNodeStatus.parseLegacyStatus(
            """{"ok":true,"llm":{"reachable":true,"model":"qwen2.5:14b","model_present":true},"tts":{"loaded":false},"voices":["a","b","c"],"embeddings":{"enabled":false,"model":null}}""",
        )!!
        assertTrue(n.legacy)
        assertTrue(n.llmReady)
        assertNull(n.ttsReady)
        assertEquals(3, n.consentedVoices)
        assertFalse(n.embeddingsEnabled)
        assertNull(PcNodeStatus.parseLegacyStatus("""{"nope":1}"""))
    }

    @Test fun acceptsOnlyPlainHttpAddresses() {
        assertEquals("http://100.64.0.2:8765", PcNodeStatus.normalizeUrl(" http://100.64.0.2:8765/ "))
        assertEquals("https://pc.mesh", PcNodeStatus.normalizeUrl("https://pc.mesh"))
        assertNull(PcNodeStatus.normalizeUrl("ftp://pc"))
        assertNull(PcNodeStatus.normalizeUrl("file:///etc/passwd"))
        assertNull(PcNodeStatus.normalizeUrl("http://user:pw@pc:1"))
        assertNull(PcNodeStatus.normalizeUrl("http://pc:1/?x=1"))
        assertNull(PcNodeStatus.normalizeUrl("pc:8765"))
        assertNull(PcNodeStatus.normalizeUrl(""))
    }

    @Test fun targetsPutTheConfiguredPcFirstAndAreDeduplicatedAndCapped() {
        val t = PcNodeStatus.targets("http://a:1/", "http://b:1\nhttp://a:1, http://c:1;ftp://d\nhttp://e:1\nhttp://f:1\nhttp://g:1\nhttp://h:1")
        assertEquals("http://a:1", t.first())
        assertEquals(t.size, t.toSet().size)
        assertTrue(t.size <= PcNodeStatus.MAX_CANDIDATES + 1)
        assertFalse(t.any { it.startsWith("ftp") })
        assertEquals(listOf("http://b:1"), PcNodeStatus.targets("", "http://b:1"))
    }

    private fun draft(id: String, exp: Long) = IncomingDraft(
        id, CallerIdentity("ai.droidcommand.app", "AA"), "sms", listOf("+15551234567"), emptyList(), emptyList(),
        "Secret subject", "Secret body text", null, emptyList(), "hash", "victorlinux", exp,
    )

    @Test fun draftQueueSummaryIsCountsAndTimesOnly() {
        val now = 1_000_000L
        val q = DraftQueueSummary.of(listOf(draft("d1", now + 3 * 3600_000L), draft("d2", now + 30 * 60_000L)))
        assertEquals(2, q.pending)
        assertEquals(now + 30 * 60_000L, q.earliestExpiryMs)
        val text = q.text(now)
        assertTrue(text.startsWith("2 drafts waiting"))
        assertTrue(text.contains("30 min"))
        for (secret in listOf("Secret", "5551234567", "d1", "d2", "droidcommand")) assertFalse(text.contains(secret))
        assertFalse(q.toString().contains("Secret"))
    }

    @Test fun emptyDraftQueue() {
        val q = DraftQueueSummary.of(emptyList())
        assertEquals(0, q.pending)
        assertNull(q.earliestExpiryMs)
        assertEquals("No drafts waiting for your review", q.text(0))
    }

    @Test fun singleDraftUsesSingularWording() {
        assertTrue(DraftQueueSummary(1, 7_200_000L).text(0).startsWith("1 draft waiting"))
        assertTrue(DraftQueueSummary(1, 7_200_000L).text(0).contains("2 h"))
    }
}
