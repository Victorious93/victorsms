package com.victorious.sms.ui.screens

import android.content.Context
import com.victorious.sms.atrest.AtRest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.io.File

/** One unsent text left in a chat's text box (roadmap 10c). */
data class ChatDraft(val text: String, val savedMs: Long)

/**
 * Pure rules for saved drafts (roadmap 10c, like Signal and Google Messages), unit-tested on the JVM. A blank draft removes the
 * entry; long drafts are cut to [MAX_CHARS]; at most [MAX] chats keep one, the oldest dropped first.
 */
object ChatDraftRules {
    const val MAX = 200
    const val MAX_CHARS = 5_000
    const val PREVIEW_CHARS = 60

    fun put(drafts: Map<String, ChatDraft>, key: String, text: String, nowMs: Long): Map<String, ChatDraft> {
        if (key.isBlank() || key.startsWith("bot:")) return drafts
        if (text.isBlank()) return drafts - key
        val next = drafts + (key to ChatDraft(text.take(MAX_CHARS), nowMs))
        if (next.size <= MAX) return next
        val drop = next.entries.sortedWith(compareBy({ it.value.savedMs }, { it.key })).take(next.size - MAX).map { it.key }.toSet()
        return next - drop
    }

    /** One line for the Inbox: whitespace folded, at most [PREVIEW_CHARS] characters with an ellipsis when cut. */
    fun preview(text: String): String {
        val line = text.trim().replace(Regex("\\s+"), " ")
        return if (line.length <= PREVIEW_CHARS) line else line.take(PREVIEW_CHARS - 1).trimEnd() + "…"
    }
}

/**
 * Saved drafts on this phone. The file is encrypted with the at-rest file key (`ProtectedFiles`, purpose `chat-drafts`) and
 * is never sent anywhere; with no key the draft is kept in memory only for this run. Keyed by the unified inbox key. A
 * draft restored into a text box counts as not typed by the owner (the SMS screen's fail-closed rule for restored drafts).
 */
object ChatDrafts {
    private const val FILE = "chat_drafts.json"
    private var cache: Map<String, ChatDraft>? = null
    private val _revisions = MutableStateFlow(0)
    /** Bumped after every change, so the Inbox reloads its "Draft:" lines. */
    val revisions: StateFlow<Int> = _revisions

    private fun file(ctx: Context) = File(ctx.applicationContext.filesDir, FILE)

    /** All saved drafts. Call off the main thread. An unreadable file gives none rather than failing the screen. */
    @Synchronized
    fun all(ctx: Context): Map<String, ChatDraft> = cache ?: runCatching {
        val text = AtRest.protectedFiles(ctx).readText(file(ctx), AtRest.Purpose.CHAT_DRAFTS) ?: return@runCatching emptyMap()
        val o = JSONObject(text)
        o.keys().asSequence().mapNotNull { k ->
            val e = o.optJSONObject(k) ?: return@mapNotNull null
            val body = e.optString("text")
            if (body.isBlank()) null else k to ChatDraft(body.take(ChatDraftRules.MAX_CHARS), e.optLong("at"))
        }.toMap()
    }.getOrDefault(emptyMap()).also { cache = it }

    fun get(ctx: Context, key: String): String? = all(ctx)[key]?.text

    /** Saves [text] for [key], or removes the draft when it is blank. Call off the main thread. Never throws. */
    @Synchronized
    fun save(ctx: Context, key: String, text: String, nowMs: Long = System.currentTimeMillis()) {
        val before = all(ctx)
        if (before[key]?.text == text || (text.isBlank() && key !in before)) return
        val next = ChatDraftRules.put(before, key, text, nowMs)
        cache = next
        runCatching {
            val f = file(ctx)
            if (next.isEmpty()) f.delete()
            else {
                val o = JSONObject()
                next.forEach { (k, d) -> o.put(k, JSONObject().put("text", d.text).put("at", d.savedMs)) }
                AtRest.protectedFiles(ctx).writeText(f, AtRest.Purpose.CHAT_DRAFTS, o.toString())
            }
        }
        _revisions.value++
    }
}
