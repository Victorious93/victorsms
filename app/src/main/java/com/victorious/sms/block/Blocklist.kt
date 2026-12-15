package com.victorious.sms.block

import com.victorious.sms.atrest.AtRest
import com.victorious.sms.atrest.ProtectedFileUnreadableException
import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class BlockAction { BLOCK, SILENCE, ALLOW }

/** A spam pattern: number prefix/wildcard (e.g. "+1900*") or an SMS keyword. */
data class SpamPattern(val pattern: String, val isKeyword: Boolean, val action: BlockAction = BlockAction.BLOCK)

/**
 * Local-only blocklist and spam patterns (encrypted). Decision order for a number:
 * explicit ALLOW > explicit BLOCK/SILENCE > number pattern > (SMS) keyword pattern > allow.
 */
class Blocklist(context: Context) {
    private val prefs = EncryptedSharedPreferences.create(
        context, "blocklist",
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    fun numbers(): Map<String, BlockAction> = prefs.all.filterKeys { it.startsWith("n:") }
        .mapNotNull { (k, v) -> runCatching { k.removePrefix("n:") to BlockAction.valueOf(v as String) }.getOrNull() }.toMap()

    fun set(number: String, action: BlockAction) = prefs.edit().putString("n:" + normalize(number), action.name).apply()
    fun remove(number: String) = prefs.edit().remove("n:" + normalize(number)).apply()

    fun patterns(): List<SpamPattern> = runCatching {
        val a = JSONArray(prefs.getString("patterns", "[]"))
        (0 until a.length()).map { a.getJSONObject(it) }
            .map { SpamPattern(it.getString("p"), it.optBoolean("k"), BlockAction.valueOf(it.optString("a", "BLOCK"))) }
    }.getOrDefault(emptyList())

    fun setPatterns(list: List<SpamPattern>) = prefs.edit().putString("patterns", JSONArray().apply {
        list.forEach { put(JSONObject().put("p", it.pattern).put("k", it.isKeyword).put("a", it.action.name)) }
    }.toString()).apply()

    fun decideNumber(number: String): BlockAction {
        val n = normalize(number)
        numbers()[n]?.let { return it }
        patterns().filter { !it.isKeyword }.firstOrNull { matchNumber(it.pattern, n) }?.let { return it.action }
        return BlockAction.ALLOW
    }

    fun decideSms(number: String, body: String): BlockAction {
        val byNumber = decideNumber(number)
        if (byNumber != BlockAction.ALLOW || numbers()[normalize(number)] == BlockAction.ALLOW) return byNumber
        val lower = body.lowercase()
        return patterns().filter { it.isKeyword && it.pattern.isNotBlank() }
            .firstOrNull { lower.contains(it.pattern.lowercase()) }?.action ?: BlockAction.ALLOW
    }

    /** Read one consistent snapshot; remote reads must not treat unavailable rules as ALLOW. */
    fun remoteNumberBlocker(): (String) -> Boolean = strictNumberBlocker(prefs.all)

    companion object {
        internal fun strictNumberBlocker(entries: Map<String, *>): (String) -> Boolean {
            val numbers = entries.filterKeys { it.startsWith("n:") }
                .map { (key, value) -> key.removePrefix("n:") to BlockAction.valueOf(value as String) }
                .toMap()
            val rawPatterns = if ("patterns" in entries) entries["patterns"] as String else "[]"
            val encoded = JSONArray(rawPatterns)
            val numberPatterns = (0 until encoded.length()).map { i ->
                val rule = encoded.getJSONObject(i)
                val pattern = rule.get("p") as String
                val keyword = if (rule.has("k")) rule.get("k") as Boolean else false
                val action = if (rule.has("a")) BlockAction.valueOf(rule.get("a") as String) else BlockAction.BLOCK
                SpamPattern(pattern, keyword, action)
            }.filterNot { it.isKeyword }
            return { address ->
                val normalized = normalize(address)
                val action = numbers[normalized]
                    ?: numberPatterns.firstOrNull { matchNumber(it.pattern, normalized) }?.action
                action == BlockAction.BLOCK
            }
        }

        fun normalize(n: String) = n.filter { it.isDigit() || it == '+' }
        /** "*" matches any digits, e.g. "+1900*". Without "*" the match is exact. */
        fun matchNumber(pattern: String, number: String): Boolean {
            val clean = pattern.filter { it.isDigit() || it == '+' || it == '*' }
            if (clean.isEmpty() || clean == "*") return false
            val regex = Regex("^" + clean.split("*").joinToString("[0-9]*") { Regex.escape(it) } + "$")
            return regex.matches(number)
        }
    }
}

data class SpamMessage(val address: String, val body: String, val dateMs: Long)

/**
 * Spam folder: filtered SMS are kept in an app-private file, AES-GCM encrypted (see AtRest), not in the system inbox. If the
 * Keystore does not answer, new spam is held in memory (at most [MAX_PENDING]) and written at the next successful write; an
 * encrypted file that can no longer be decrypted is moved aside, never overwritten.
 */
class SpamFolder(context: Context) {
    private val app = context.applicationContext
    private val file = File(app.filesDir, "spam_sms.json")
    private val pf = AtRest.protectedFiles(app)

    /** Newest first. Only what is held in memory if the stored list cannot be read right now. */
    @Synchronized fun all(): List<SpamMessage> = pending.toList() + (readStored() ?: emptyList())

    @Synchronized fun add(m: SpamMessage) { commit(listOf(m) + all()) }
    @Synchronized fun remove(m: SpamMessage) { pending.remove(m); readStored()?.let { stored -> write(stored - m) } }
    @Synchronized fun clear() { pending.clear(); write(emptyList()) }

    /** The stored list, or null when an encrypted file exists but cannot be read now (it is then left untouched). */
    private fun readStored(): List<SpamMessage>? = try {
        val text = pf.readText(file, AtRest.Purpose.SPAM)
        if (text == null) emptyList() else {
            val a = JSONArray(text)
            (0 until a.length()).map { a.getJSONObject(it) }.map { SpamMessage(it.getString("a"), it.getString("b"), it.getLong("d")) }
        }
    } catch (e: ProtectedFileUnreadableException) { null } catch (e: org.json.JSONException) { emptyList() }

    private fun commit(list: List<SpamMessage>) {
        val keep = list.take(MAX)
        if (write(keep)) pending.clear() else { pending.clear(); pending.addAll(keep.take(MAX_PENDING)) }
    }

    /** False when nothing could be written; never writes plain text. A file nobody can decrypt any more is moved aside first. */
    private fun write(list: List<SpamMessage>): Boolean = try {
        if (file.isFile && readStored() == null && AtRest.files(app) != null) {
            // The files key was replaced, so the old list can never be read again; keep it rather than overwrite it.
            file.renameTo(File(file.parentFile, "spam_sms.json.unreadable-" + System.currentTimeMillis()))
        }
        pf.writeText(file, AtRest.Purpose.SPAM, JSONArray().apply {
            list.forEach { put(JSONObject().put("a", it.address).put("b", it.body).put("d", it.dateMs)) }
        }.toString())
        true
    } catch (e: java.io.IOException) { false }

    companion object {
        private const val MAX = 500
        private const val MAX_PENDING = 100
        private val pending = ArrayList<SpamMessage>()

        /** Tests only. */
        @Synchronized internal fun resetForTests() { pending.clear() }
    }
}
