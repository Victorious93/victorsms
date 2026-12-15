package com.victorious.sms.assist

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** PC endpoints over the Victorious Mesh. All empty (off) by default. */
class PcSettings(context: Context) {
    private val p = context.getSharedPreferences("pc_endpoints", Context.MODE_PRIVATE)
    /** Ollama-compatible base URL, e.g. http://100.64.0.2:11434 */
    var llmUrl: String get() = p.getString("llmUrl", "").orEmpty(); set(v) = p.edit().putString("llmUrl", v.trim().trimEnd('/')).apply()
    var llmModel: String get() = p.getString("llmModel", "llama3.1").orEmpty(); set(v) = p.edit().putString("llmModel", v.trim()).apply()
    /** TTS / voice-clone endpoint, e.g. a Chatterbox wrapper: POST {"text","voice"} -> audio bytes */
    var ttsUrl: String get() = p.getString("ttsUrl", "").orEmpty(); set(v) = p.edit().putString("ttsUrl", v.trim()).apply()

    private val secret by lazy {
        EncryptedSharedPreferences.create(
            context, "pc_endpoints_secret",
            MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }
    /** Bearer token printed once by pc/setup.sh. Encrypted at rest, never logged. Empty = no header. */
    var token: String get() = secret.getString("token", "").orEmpty(); set(v) = secret.edit().putString("token", v.trim()).apply()
}

/** Adds `Authorization: Bearer` when a PC token is set. */
internal fun HttpURLConnection.pcAuth(s: PcSettings) {
    val t = s.token
    if (t.isNotEmpty()) setRequestProperty("Authorization", "Bearer $t")
}

data class ChatMsg(val role: String, val content: String)

/** Ollama-compatible chat: POST {base}/api/chat {model, messages, stream:false} -> message.content. */
object PcLlm {
    fun chat(s: PcSettings, messages: List<ChatMsg>): String {
        require(s.llmUrl.startsWith("http")) { "Set the PC LLM URL in Settings → Assistant & persona" }
        val body = JSONObject().put("model", s.llmModel).put("stream", false)
            .put("messages", JSONArray().apply { messages.forEach { put(JSONObject().put("role", it.role).put("content", it.content)) } })
        val c = URL(s.llmUrl + "/api/chat").openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 5_000; c.readTimeout = 120_000
        c.setRequestProperty("Content-Type", "application/json"); c.pcAuth(s)
        try {
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            if (c.responseCode != 200) throw IllegalStateException("LLM endpoint returned HTTP ${c.responseCode}")
            val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            return j.optJSONObject("message")?.optString("content").orEmpty().trim()
        } finally { c.disconnect() }
    }
}

/** TTS: POST {ttsUrl} {"text","voice","format":"mp3"} -> audio (mp3 preferred; wav also accepted). Saved encrypted in files/voice_notes/. */
object PcTts {
    fun synthesize(context: Context, s: PcSettings, voice: ConsentedVoice, text: String): File {
        require(s.ttsUrl.startsWith("http")) { "Set the PC voice URL in Settings → Assistant & persona" }
        val c = URL(s.ttsUrl).openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 5_000; c.readTimeout = 180_000
        c.setRequestProperty("Content-Type", "application/json"); c.pcAuth(s)
        try {
            c.outputStream.use { it.write(JSONObject().put("text", text).put("voice", voice.pcVoiceId).put("format", "mp3").toString().toByteArray()) }
            if (c.responseCode != 200) throw IllegalStateException("Voice endpoint returned HTTP ${c.responseCode}")
            val audio = java.io.ByteArrayOutputStream()
            c.inputStream.use { inp ->
                val buf = ByteArray(8192)
                while (true) {
                    val n = inp.read(buf)
                    if (n < 0) break
                    audio.write(buf, 0, n)
                    check(audio.size() <= VoiceNotes.MAX_BYTES) { "The voice note is larger than expected." }
                }
            }
            // Stored encrypted (see VoiceNotes); play or share through VoiceNotes.playable.
            val bytes = audio.toByteArray()
            // The header decides the type; the stated content type is only a fallback.
            val ext = AudioBridge.sniff(bytes)?.ext ?: if (c.contentType?.contains("mpeg") == true) "mp3" else "wav"
            return VoiceNotes.save(context, "note_" + System.currentTimeMillis() + "." + ext, bytes)
        } finally { c.disconnect() }
    }
}
