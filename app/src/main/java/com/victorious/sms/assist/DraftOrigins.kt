package com.victorious.sms.assist

import android.content.Context
import com.victorious.comms.Author
import com.victorious.sms.atrest.AtRest
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Remembers which texts sent through a Twilio alias or a Matrix room came from an AI draft, so those threads can label
 * them like the SMS thread does (#206). Neither route has a send journal of its own.
 *
 * - Only a keyed hash of the route and the message key is stored, plus the author and a time: no text, number, room or
 *   event id. The file is encrypted with the app's file key ([AtRest.protectedFiles]) and excluded from backups.
 * - Alias: the key is the Twilio message SID returned by the send. Matrix: the key is the event id once the server has it.
 * - If the file cannot be written or read (key unavailable), nothing is labelled; sending is never affected.
 * - Keeps at most [MAX] entries, oldest dropped first. Never sends anything.
 */
object DraftOrigins {
    private const val PURPOSE = "draft-origins"
    private const val FILE = "draft_origins.json"
    const val MAX = 500

    data class Entry(val hash: String, val author: Author, val at: Long)

    private fun file(ctx: Context) = File(ctx.applicationContext.filesDir, FILE)

    internal fun hash(route: String, key: String): String =
        MessageDigest.getInstance("SHA-256").digest((route + "\u0000" + key).toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    fun aliasKey(sid: String) = hash("alias", sid)
    /** Matrix sends return no event id, so a Matrix record is keyed by room and text and matched by time (see [matrixLabels]). */
    fun matrixKey(roomId: String, body: String) = hash("matrix", roomId + "\u0000" + body.trim())

    @Synchronized
    internal fun read(ctx: Context): List<Entry> = runCatching {
        val text = AtRest.protectedFiles(ctx).readText(file(ctx), PURPOSE) ?: return emptyList()
        val a = JSONArray(text)
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val author = runCatching { Author.valueOf(o.optString("a")) }.getOrNull() ?: return@mapNotNull null
            Entry(o.optString("h"), author, o.optLong("t"))
        }
    }.getOrDefault(emptyList())

    /** Records [author] for [key]; the owner's own texts are not recorded (they are the default). Never throws. */
    @Synchronized
    fun record(ctx: Context, key: String, author: Author, now: Long = System.currentTimeMillis()): Boolean {
        if (author != Author.BOT_APPROVED && author != Author.BOT_EDITED) return false
        return runCatching {
            val kept = (read(ctx).filter { it.hash != key } + Entry(key, author, now)).takeLast(MAX)
            val a = JSONArray()
            kept.forEach { a.put(JSONObject().put("h", it.hash).put("a", it.author.name).put("t", it.at)) }
            AtRest.protectedFiles(ctx).writeText(file(ctx), PURPOSE, a.toString())
            true
        }.getOrDefault(false)
    }

    /** The recorded AI-draft authors, by stored hash. Empty when nothing is recorded or the file cannot be read. */
    fun authors(ctx: Context): Map<String, Author> = read(ctx).associate { it.hash to it.author }
}

/**
 * Labels for the owner's own Matrix messages: pairs each recorded AI-draft send with the earliest own message in the room
 * that has the same text and a time at or after the record (less [SKEW_MS]); each message takes at most one record.
 * Returns message key to author. Messages still sending (no event id yet) are not labelled.
 */
fun matrixLabels(
    roomId: String,
    messages: List<com.victorious.sms.matrix.UiMessage>,
    entries: List<DraftOrigins.Entry>,
): Map<String, Author> {
    val out = HashMap<String, Author>()
    val mine = messages.filter { it.mine && it.eventId != null && !it.deleted }.sortedBy { it.timestampMs }
    val used = HashSet<String>()
    for (e in entries.sortedBy { it.at }) {
        val m = mine.firstOrNull { it.key !in used && it.timestampMs >= e.at - SKEW_MS && DraftOrigins.matrixKey(roomId, it.body) == e.hash } ?: continue
        used.add(m.key)
        out[m.key] = e.author
    }
    return out
}

private const val SKEW_MS = 2_000L
