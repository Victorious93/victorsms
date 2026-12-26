
package com.victorious.sms.assist

import android.content.Context
import com.victorious.comms.EmbeddingException
import com.victorious.comms.EmbeddingLimits
import com.victorious.comms.EmbeddingTransport
import com.victorious.comms.Vectors
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Calls the /embed endpoint of the owner's PC shim (the same PC LLM URL and token that drafting uses). Blocking; call off the main thread.
 * Nothing is sent unless the owner turned on "Search by meaning on PC" and starts a search. There is no online fallback.
 * Never logs the texts, the vectors or the token.
 */
class PcEmbeddingClient(context: Context) : EmbeddingTransport {
    private val settings = PcSettings(context.applicationContext)
    override var model: String = "pc"
        private set

    private fun base(): String {
        val b = settings.llmUrl
        if (!b.startsWith("http")) throw EmbeddingException("No PC is set up. Set the PC LLM URL in Settings, Assistant & persona.")
        return b
    }

    private fun open(path: String, post: Boolean): HttpURLConnection {
        LocalOnlyMode.check(settings.appContext)
        val c = URL(base() + path).openConnection() as HttpURLConnection
        c.instanceFollowRedirects = false
        c.connectTimeout = 5_000
        c.readTimeout = if (post) 120_000 else 10_000
        if (post) { c.requestMethod = "POST"; c.doOutput = true; c.setRequestProperty("Content-Type", "application/json") }
        c.pcAuth(settings)
        return c
    }

    private fun read(c: HttpURLConnection, max: Int): String {
        val out = ByteArrayOutputStream()
        c.inputStream.use { inp ->
            val buf = ByteArray(8192)
            while (true) {
                val n = inp.read(buf)
                if (n < 0) break
                if (out.size() + n > max) throw EmbeddingException("Your PC sent more data than expected.")
                out.write(buf, 0, n)
            }
        }
        return out.toString("UTF-8")
    }

    /** Whether the PC has search by meaning set up. Throws [EmbeddingException] with a plain reason when it cannot be checked. */
    fun status(): Pair<Boolean, Boolean> {
        val c = open("/embed/status", false)
        try {
            when (c.responseCode) {
                200 -> Unit
                401, 403 -> throw EmbeddingException("Your PC refused the access token. Check the PC token in Settings.")
                404 -> throw EmbeddingException("Your PC's VictorSMS service does not have search by meaning yet. Update it.")
                else -> throw EmbeddingException("Your PC answered with an error (HTTP " + c.responseCode + ").")
            }
            val j = JSONObject(read(c, 64 * 1024))
            return j.optBoolean("enabled", false) to j.optBoolean("model_installed", false)
        } catch (e: LocalOnlyException) {
            throw EmbeddingException(LocalOnlyMode.MESSAGE)
        } catch (e: EmbeddingException) {
            throw e
        } catch (e: Exception) {
            throw EmbeddingException(networkReason(e))
        } finally { c.disconnect() }
    }

    override fun embed(texts: List<String>): List<FloatArray> {
        require(texts.isNotEmpty() && texts.size <= EmbeddingLimits.MAX_BATCH)
        val body = JSONObject().put("texts", JSONArray(texts.map { it.take(EmbeddingLimits.MAX_TEXT_CHARS).ifBlank { " " } }))
        val c = open("/embed", true)
        try {
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            when (val code = c.responseCode) {
                200 -> Unit
                401, 403 -> throw EmbeddingException("Your PC refused the access token. Check the PC token in Settings.")
                404 -> throw EmbeddingException("Your PC's VictorSMS service does not have search by meaning yet. Update it.")
                409 -> throw EmbeddingException("The embedding model is not installed on your PC.")
                503 -> throw EmbeddingException("Search by meaning is not set up on your PC (VSMS_EMBED_MODEL is not set).")
                else -> throw EmbeddingException("Your PC could not make the search (HTTP " + code + ").")
            }
            val j = JSONObject(read(c, 8 * 1024 * 1024))
            val arr = j.optJSONArray("embeddings") ?: throw EmbeddingException("Your PC returned an unreadable answer.")
            if (arr.length() != texts.size) throw EmbeddingException("Your PC returned the wrong number of results.")
            val out = ArrayList<FloatArray>(arr.length())
            for (i in 0 until arr.length()) {
                val row = arr.getJSONArray(i)
                val v = FloatArray(row.length()) { k -> row.getDouble(k).toFloat() }
                if (!Vectors.valid(v)) throw EmbeddingException("Your PC returned unusable vectors.")
                out.add(v)
            }
            if (out.map { it.size }.distinct().size > 1) throw EmbeddingException("Your PC returned vectors of different sizes.")
            j.optString("model").takeIf { it.isNotBlank() }?.let { model = it }
            return out
        } catch (e: LocalOnlyException) {
            throw EmbeddingException(LocalOnlyMode.MESSAGE)
        } catch (e: EmbeddingException) {
            throw e
        } catch (e: Exception) {
            throw EmbeddingException(networkReason(e))
        } finally { c.disconnect() }
    }

    private fun networkReason(e: Exception): String = when (e) {
        is java.net.SocketTimeoutException -> "Your PC did not answer in time. Check that it is on and reachable over the mesh."
        is java.net.ConnectException, is java.net.UnknownHostException, is java.net.NoRouteToHostException ->
            "Could not reach your PC. Check that it is on, the mesh is connected and the PC LLM URL is right."
        else -> "Could not use your PC for search by meaning."
    }
}
