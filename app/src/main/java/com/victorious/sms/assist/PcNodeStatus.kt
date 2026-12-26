package com.victorious.sms.assist

import com.victorious.sms.bridge.DraftHandoff
import com.victorious.sms.bridge.IncomingDraft
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/** Capability states shown on the PC node card. */
enum class CapabilityState { READY, NOT_READY, OFF, UNKNOWN }

/** Parsed victorlinux_node_v1 answer (or the older /status answer mapped onto the same fields). */
data class PcNodeInfo(
    val contract: String,
    val nodeName: String?,
    val llmReady: Boolean,
    val approvedModels: List<String>,
    val ttsReady: Boolean?,
    val consentedVoices: Int?,
    val embeddingsReady: Boolean,
    val embeddingsEnabled: Boolean,
    val embeddingsModel: String?,
    val gpuBackend: String?,
    val gpuAvailable: Boolean?,
    val legacy: Boolean,
)

sealed class PcProbeResult {
    data class Ok(val info: PcNodeInfo) : PcProbeResult()
    data class Failed(val reason: String) : PcProbeResult()
}

/** One checked address. [label] is a number plus the host, never a token or path. */
data class PcProbeRow(val label: String, val result: PcProbeResult)

/** Read-only summary of desktop drafts waiting for the owner's decision. Counts and times only: never bodies, subjects or numbers. */
data class DraftQueueSummary(val pending: Int, val earliestExpiryMs: Long?) {
    fun text(nowMs: Long): String = when {
        pending == 0 -> "No drafts waiting for your review"
        else -> {
            val n = if (pending == 1) "1 draft" else pending.toString() + " drafts"
            val e = earliestExpiryMs
            if (e == null) n + " waiting for your review"
            else {
                val mins = ((e - nowMs) / 60_000L).coerceAtLeast(0)
                n + " waiting for your review; the first expires in " + (if (mins >= 60) (mins / 60).toString() + " h" else mins.toString() + " min")
            }
        }
    }

    companion object {
        fun of(pending: List<IncomingDraft>): DraftQueueSummary =
            DraftQueueSummary(pending.size, pending.minOfOrNull { it.expiresAtMs })

        fun current(nowMs: Long = System.currentTimeMillis()): DraftQueueSummary = of(DraftHandoff.pending(nowMs))
    }
}

object PcNodeStatus {
    const val CONTRACT = "victorlinux_node_v1"
    const val MAX_CANDIDATES = 5
    private const val MODEL_OK = "^[A-Za-z0-9][A-Za-z0-9._:/\\-]{0,199}$"

    private fun modelName(v: Any?): String? =
        (v as? String)?.takeIf { Regex(MODEL_OK).matches(it) }

    /** Parses a /node body. Returns null when it is not a victorlinux_node_v1 answer. */
    fun parseNode(body: String): PcNodeInfo? = runCatching {
        val j = JSONObject(body)
        if (j.optString("contract") != CONTRACT) return null
        val s = j.optJSONObject("services") ?: return null
        val llm = s.optJSONObject("llm") ?: JSONObject()
        val tts = s.optJSONObject("tts")
        val emb = s.optJSONObject("embeddings") ?: JSONObject()
        val approved = ArrayList<String>()
        llm.optJSONArray("approved_models")?.let { a -> for (i in 0 until minOf(a.length(), 50)) modelName(a.opt(i))?.let(approved::add) }
        val gpu = j.optJSONObject("gpu")
        PcNodeInfo(
            contract = CONTRACT,
            nodeName = j.optJSONObject("node")?.optString("name")?.takeIf { Regex("^[A-Za-z0-9._-]{1,64}$").matches(it) },
            llmReady = llm.optBoolean("ready", false),
            approvedModels = approved,
            ttsReady = tts?.let { it.optBoolean("ready", false) },
            consentedVoices = tts?.takeIf { it.has("consented_voices") }?.optInt("consented_voices", 0)?.coerceAtLeast(0),
            embeddingsReady = emb.optBoolean("ready", false),
            embeddingsEnabled = emb.optBoolean("enabled", false),
            embeddingsModel = modelName(emb.opt("model")),
            gpuBackend = gpu?.optString("backend")?.takeIf { it in setOf("rocm", "cuda", "cpu") },
            gpuAvailable = gpu?.takeIf { it.opt("available") is Boolean }?.optBoolean("available"),
            legacy = false,
        )
    }.getOrNull()

    /** Maps the older /status body (shim before /node) onto the same fields. TTS readiness is unknown until used. */
    fun parseLegacyStatus(body: String): PcNodeInfo? = runCatching {
        val j = JSONObject(body)
        val llm = j.optJSONObject("llm") ?: return null
        val emb = j.optJSONObject("embeddings")
        val voices = j.optJSONArray("voices")
        PcNodeInfo(
            contract = "legacy_status",
            nodeName = null,
            llmReady = llm.optBoolean("reachable", false) && llm.optBoolean("model_present", false),
            approvedModels = emptyList(),
            ttsReady = null,
            consentedVoices = voices?.length(),
            embeddingsReady = emb?.optBoolean("enabled", false) ?: false,
            embeddingsEnabled = emb?.optBoolean("enabled", false) ?: false,
            embeddingsModel = modelName(emb?.opt("model")),
            gpuBackend = null, gpuAvailable = null, legacy = true,
        )
    }.getOrNull()

    /** Normalizes an owner-entered address: http/https only, no user info, query or fragment. Null when unusable. */
    fun normalizeUrl(raw: String): String? {
        val t = raw.trim().trimEnd('/')
        if (t.isEmpty() || t.length > 200) return null
        val u = runCatching { URI(t) }.getOrNull() ?: return null
        val scheme = u.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return null
        if (u.host.isNullOrBlank() || u.userInfo != null || u.query != null || u.fragment != null) return null
        return t
    }

    /** The configured PC first, then owner-entered candidates, de-duplicated and capped. */
    fun targets(configured: String, candidates: String): List<String> {
        val out = LinkedHashSet<String>()
        normalizeUrl(configured)?.let(out::add)
        candidates.split('\n', ',', ';').forEach { normalizeUrl(it)?.let(out::add) }
        return out.take(MAX_CANDIDATES + 1)
    }

    fun hostLabel(url: String): String = runCatching { URI(url).let { it.host + (if (it.port > 0) ":" + it.port else "") } }.getOrDefault("?")
}

/**
 * Owner-triggered, read-only probe of PC addresses the owner typed in. Only runs when called (a button tap).
 * It contacts exactly those addresses, never scans ports or the network, sends the saved PC token only to the
 * configured PC URL, and never falls back to a cloud service. Never logs tokens, URLs or bodies.
 */
class PcNodeProbe(private val settings: PcSettings) {
    private fun get(base: String, path: String, withToken: Boolean): Pair<Int, String> {
        LocalOnlyMode.check(settings.appContext)
        val c = URL(base + path).openConnection() as HttpURLConnection
        c.instanceFollowRedirects = false
        c.connectTimeout = 4_000
        c.readTimeout = 8_000
        if (withToken) c.pcAuth(settings)
        try {
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else null
            val out = ByteArrayOutputStream()
            stream?.use { inp ->
                val buf = ByteArray(4096)
                while (true) {
                    val n = inp.read(buf)
                    if (n < 0) break
                    if (out.size() + n > 64 * 1024) throw IllegalStateException("too large")
                    out.write(buf, 0, n)
                }
            }
            return code to out.toString("UTF-8")
        } finally { c.disconnect() }
    }

    fun probe(base: String, isConfigured: Boolean): PcProbeResult = try {
        val (code, body) = get(base, "/node", isConfigured)
        when {
            code == 200 -> PcNodeStatus.parseNode(body)?.let { PcProbeResult.Ok(it) }
                ?: PcProbeResult.Failed("That address answered, but not as a VictorSMS PC node.")
            code == 404 || code == 405 -> legacy(base, isConfigured)
            code == 401 || code == 403 -> if (isConfigured) PcProbeResult.Failed("Your PC refused the access token. Check the PC token above.")
                else PcProbeResult.Failed("A VictorSMS PC answered but needs its token. Only the configured PC URL is sent the token.")
            else -> PcProbeResult.Failed("The PC answered with an error (HTTP " + code + ").")
        }
    } catch (e: LocalOnlyException) {
        PcProbeResult.Failed(LocalOnlyMode.MESSAGE)
    } catch (e: Exception) {
        PcProbeResult.Failed(networkReason(e))
    }

    private fun legacy(base: String, isConfigured: Boolean): PcProbeResult {
        if (!isConfigured) return PcProbeResult.Failed("Older PC service without /node. Set it as the PC LLM URL to check it with the token.")
        val (code, body) = get(base, "/status", true)
        return when (code) {
            200 -> PcNodeStatus.parseLegacyStatus(body)?.let { PcProbeResult.Ok(it) }
                ?: PcProbeResult.Failed("Your PC's status answer could not be read.")
            401, 403 -> PcProbeResult.Failed("Your PC refused the access token. Check the PC token above.")
            else -> PcProbeResult.Failed("Your PC answered with an error (HTTP " + code + ").")
        }
    }

    private fun networkReason(e: Exception): String = when (e) {
        is java.net.SocketTimeoutException -> "No answer in time. Is the PC on, and on the mesh?"
        is java.net.UnknownHostException -> "That address could not be found."
        is java.net.ConnectException -> "Could not connect. Is the VictorSMS PC service running?"
        is javax.net.ssl.SSLException -> "Secure connection failed."
        else -> "Could not reach the PC (" + e.javaClass.simpleName + ")."
    }
}
