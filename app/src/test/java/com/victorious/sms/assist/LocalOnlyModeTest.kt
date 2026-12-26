package com.victorious.sms.assist

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetSocketAddress

/** Local-only mode: while on, no PC AI request opens a connection. A local recording stand-in counts every request. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LocalOnlyModeTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private var server: HttpServer? = null
    private val hits = java.util.Collections.synchronizedList(ArrayList<String>())

    @Before fun setup() {
        installTestAndroidKeyStore()
        LocalOnlyMode.setEnabled(ctx, false)
    }

    @After fun stop() { server?.stop(0); LocalOnlyMode.setEnabled(ctx, false) }

    private fun startPc(): String {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/") { ex ->
            hits.add(ex.requestURI.path)
            ex.requestBody.readBytes()
            val path = ex.requestURI.path
            val out = when {
                path.startsWith("/embed/status") -> "{\"enabled\":true,\"model_installed\":true}".toByteArray()
                path.startsWith("/embed") -> "{\"model\":\"m\",\"embeddings\":[[0.1,0.2,0.3,0.4,0.5,0.6,0.7,0.8]]}".toByteArray()
                path.startsWith("/node") -> "{}".toByteArray()
                path == "/v1/draft-models" -> "{\"models\":[\"m\"]}".toByteArray()
                else -> "{\"message\":{\"content\":\"See you at 7.\"}}".toByteArray()
            }
            ex.sendResponseHeaders(200, out.size.toLong()); ex.responseBody.use { it.write(out) }
        }
        s.start(); server = s
        val base = "http://127.0.0.1:" + s.address.port
        PcSettings(ctx).llmUrl = base
        PcSettings(ctx).ttsUrl = base + "/tts"
        return base
    }

    private val history = listOf(false to "Are we still on for 7?", true to "yes")
    private val voice = ConsentedVoice("v1", "Mine", VoiceOwnership.OWN, "", "", 0L)

    private fun draftOnce() = runCatching { Drafter.send(ctx, Drafter.prepare(ctx, "Ana", history)) }

    @Test fun offByDefault() {
        assertFalse(LocalOnlyMode.enabled(ctx))
    }

    @Test fun whenOnEveryPcAiRequestIsBlockedBeforeAnyConnection() {
        startPc()
        LocalOnlyMode.setEnabled(ctx, true)
        val s = PcSettings(ctx)
        val draft = draftOnce()
        assertTrue(draft.exceptionOrNull() is LocalOnlyException)
        assertEquals(LocalOnlyMode.MESSAGE, draft.exceptionOrNull()!!.message)
        // Retry: still blocked.
        assertTrue(draftOnce().exceptionOrNull() is LocalOnlyException)
        // Shadow Mode and the summarizer call PcLlm.chat directly.
        assertTrue(runCatching { PcLlm.chat(s, listOf(ChatMsg("user", "hello"))) }.exceptionOrNull() is LocalOnlyException)
        assertTrue(runCatching { PcLlm.models(s, s.llmUrl) }.exceptionOrNull() is LocalOnlyException)
        val tr = runCatching { Translator.translate(ctx, "hello", "Spanish") }
        assertTrue(tr.isFailure)
        val voiceResult = runCatching { PcTts.synthesize(ctx, s, voice, "hello") }
        assertTrue(voiceResult.exceptionOrNull() is LocalOnlyException)
        val client = PcEmbeddingClient(ctx)
        val st = runCatching { client.status() }
        assertTrue(st.isFailure)
        assertEquals(LocalOnlyMode.MESSAGE, st.exceptionOrNull()!!.message)
        val em = runCatching { client.embed(listOf("hello")) }
        assertTrue(em.isFailure)
        assertEquals(LocalOnlyMode.MESSAGE, em.exceptionOrNull()!!.message)
        val probe = PcNodeProbe(s).probe(s.llmUrl, true)
        assertTrue(probe is PcProbeResult.Failed)
        assertEquals(LocalOnlyMode.MESSAGE, (probe as PcProbeResult.Failed).reason)
        assertEquals(emptyList<String>(), hits.toList())
    }

    @Test fun turningItOnBetweenPreviewAndSendToPcBlocksTheSend() {
        startPc()
        val p = Drafter.prepare(ctx, "Ana", history)
        assertTrue(hits.isEmpty())
        LocalOnlyMode.setEnabled(ctx, true)
        val r = runCatching { Drafter.send(ctx, p) }
        assertTrue(r.exceptionOrNull() is LocalOnlyException)
        assertTrue(hits.isEmpty())
        // Turning it off again lets the same reviewed request go, once.
        LocalOnlyMode.setEnabled(ctx, false)
        assertEquals("See you at 7.", Drafter.send(ctx, p).text)
        assertEquals(1, hits.size)
    }

    @Test fun whenOffRequestsReachThePcAsBefore() {
        startPc()
        val s = PcSettings(ctx)
        assertEquals("See you at 7.", draftOnce().getOrThrow().text)
        PcLlm.chat(s, listOf(ChatMsg("user", "hello")))
        Translator.translate(ctx, "hello", "Spanish")
        PcEmbeddingClient(ctx).embed(listOf("hello"))
        PcEmbeddingClient(ctx).status()
        PcNodeProbe(s).probe(s.llmUrl, true)
        assertTrue(hits.toString(), hits.size >= 6)
    }

    @Test fun theSwitchIsNotPartOfConfigExportOrImport() {
        LocalOnlyMode.setEnabled(ctx, true)
        val keys = com.victorious.sms.bridge.ConfigSchema.types.keys
        assertTrue(keys.none { it.contains("local", ignoreCase = true) })
        val filtered = com.victorious.sms.bridge.ConfigSchema.filter(mapOf("localOnly" to false, "privacy.localOnly" to false, "assistant.llmUrl" to "http://127.0.0.1:1"))
        assertFalse(filtered.containsKey("localOnly"))
        assertFalse(filtered.containsKey("privacy.localOnly"))
        assertTrue(LocalOnlyMode.enabled(ctx))
    }
}
