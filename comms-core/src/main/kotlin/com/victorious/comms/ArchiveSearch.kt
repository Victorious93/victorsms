package com.victorious.comms

import java.text.Normalizer
import java.util.Locale
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/**
 * Ranked full-text search over the whole archive (imported chats and saved live conversations), on the FTS4 index the archive
 * already keeps (`message_fts`, unicode61: case and accent folding, plus a prefix index since schema v6).
 *
 * Privacy: this class never logs, never writes a query or a body anywhere, and keeps no history. A [SearchHit] carries a short
 * snippet, not the whole body. It is not wired to any external control surface: apps that read the archive keep using the
 * assistant-access search, which only sees conversations the owner shared.
 */
data class SearchFilter(
    /** Provider labels as stored (sms, telegram, whatsapp, textnow ...). Empty = any. */
    val providers: Set<String> = emptySet(),
    /** Who wrote it: the owner, or a persona/bot draft (see [Author]). Empty = any. */
    val authors: Set<Author> = emptySet(),
    /** `import` or `live`. */
    val origin: String? = null,
    val direction: Direction? = null,
    /** Part of a contact's name, number or the conversation title. Matched on the server side of the screen only; never exported. */
    val contact: String? = null,
    /** Inclusive start, exclusive end, in epoch milliseconds. */
    val fromTs: Long? = null,
    val toTs: Long? = null,
    val conversation: Long? = null,
)

enum class MatchMode { ALL, ANY }

/** A half-open range of characters inside [Snippet.text]. */
data class Span(val start: Int, val end: Int)

/** Plain text plus the ranges to highlight. No markup of any kind: a message containing HTML stays literal text. */
data class Snippet(val text: String, val highlights: List<Span>)

data class SearchHit(
    val messageId: Long, val conversation: Long, val conversationTitle: String, val provider: String,
    val direction: Direction, val sender: String, val ts: Long, val origin: String, val author: String,
    val score: Double, val snippet: Snippet,
)

data class SearchPage(
    val hits: List<SearchHit>,
    /** True if more candidates matched than were scored; the newest were kept. */
    val candidatesCapped: Boolean,
    /** Extra words the semantic index added (empty when it is off). */
    val relatedTerms: List<String>,
)

internal object SearchText {
    private val MARKS = Regex("\\p{Mn}+")

    /** Lower-case and strip accents, the way the index does. */
    fun fold(s: String): String = MARKS.replace(Normalizer.normalize(s, Normalizer.Form.NFD), "").lowercase(Locale.ROOT)

    class Token(val start: Int, val end: Int, val folded: String)

    /** Runs of letters and digits, with their original character offsets. */
    fun tokens(s: String): List<Token> {
        val out = ArrayList<Token>()
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val n = Character.charCount(cp)
            if (Character.isLetterOrDigit(cp)) {
                var j = i + n
                while (j < s.length) {
                    val c2 = s.codePointAt(j)
                    if (!Character.isLetterOrDigit(c2)) break
                    j += Character.charCount(c2)
                }
                out.add(Token(i, j, fold(s.substring(i, j))))
                i = j
            } else i += n
        }
        return out
    }
}

/** One word of the query, with the words that may stand in for it. The last typed word also matches as a prefix. */
internal class QueryTerm(val word: String, val prefix: Boolean, val alternatives: List<String>) {
    fun exact(t: String) = t == word
    fun matches(t: String) = t == word || (prefix && t.startsWith(word)) || t in alternatives
    fun variants(): List<String> = listOf(if (prefix) "$word*" else word) + alternatives
}

object Snippets {
    /** A window of at most about [maxChars] characters around the first match, with whitespace collapsed and no markup. */
    fun build(body: String, matches: (String) -> Boolean, maxChars: Int = 140): Snippet {
        val toks = SearchText.tokens(body)
        val hits = toks.filter { matches(it.folded) }
        val first = hits.firstOrNull()
        val len = body.length
        var start = 0
        if (first != null && first.start > maxChars / 3) {
            start = first.start - maxChars / 3
            val limit = max(0, start - 12)
            while (start > limit && start > 0 && Character.isLetterOrDigit(body[start - 1])) start--
        }
        if (start > 0 && start < len && Character.isLowSurrogate(body[start])) start--
        var end = min(len, start + maxChars)
        if (end < len) {
            val floor = max(start + 1, first?.end ?: 0)
            while (end > floor && Character.isLetterOrDigit(body[end - 1]) && Character.isLetterOrDigit(body[end])) end--
            if (end < len && end > start && Character.isLowSurrogate(body[end])) end--
        }
        if (first != null && first.end > end) end = min(len, first.end)
        val out = StringBuilder()
        val pos = IntArray(len + 1)
        for (idx in start until end) {
            pos[idx] = out.length
            val c = body[idx]
            val ch = if (c.isWhitespace() || Character.isISOControl(c)) ' ' else c
            if (ch == ' ' && (out.isEmpty() || out.last() == ' ')) continue
            out.append(ch)
        }
        pos[end] = out.length
        val lead = if (start > 0) "…" else ""
        var text = out.toString().trimEnd()
        val shift = lead.length
        val spans = hits.filter { it.start >= start && it.end <= end }
            .map { Span(pos[it.start] + shift, min(pos[it.end], text.length) + shift) }
            .filter { it.end > it.start }
        text = lead + text + if (end < len) "…" else ""
        return Snippet(text, spans)
    }
}

class ArchiveSearch(private val archive: Archive, private val semantic: SemanticIndex = NoSemanticIndex) {
    private val db get() = archive.db

    /** Provider labels that have at least one saved conversation, for the filter chips. */
    fun sources(): List<String> = db.rows("SELECT DISTINCT provider FROM conversations ORDER BY provider").map { it.str("provider") }

    fun search(
        query: String, filter: SearchFilter = SearchFilter(), limit: Int = 30, mode: MatchMode = MatchMode.ALL, prefixLast: Boolean = true,
    ): SearchPage {
        val terms = parseTerms(query, prefixLast)
        if (terms.isEmpty()) return SearchPage(emptyList(), false, emptyList())
        val grouped = terms.any { it.alternatives.isNotEmpty() }
        val match = ftsQuery(terms, if (grouped) MatchMode.ANY else mode)
        val where = StringBuilder("message_fts MATCH ?")
        val args = ArrayList<Any?>().apply { add(match) }
        applyFilter(filter, where, args)
        val candidateLimit = if (grouped) CANDIDATES_GROUPED else CANDIDATES
        args.add(candidateLimit)
        val rows = db.rows(
            """SELECT m.id, m.conversation, m.direction, m.body, m.ts, m.origin, m.author, COALESCE(p.display,'') AS sender_name,
                c.title AS title, c.provider AS provider
               FROM message_fts JOIN messages m ON m.id = message_fts.rowid JOIN conversations c ON c.id = m.conversation
               LEFT JOIN participants p ON p.id = m.sender
               WHERE $where ORDER BY m.ts DESC, m.id DESC LIMIT ?""",
            *args.toTypedArray(),
        )
        val docs = rows.map { r -> r to SearchText.tokens(r.str("body")).map { it.folded } }
        val total = max(1L, db.count("SELECT COUNT(*) n FROM messages")).toDouble()
        val idf = terms.map { t ->
            val df = db.count("SELECT COUNT(*) n FROM message_fts WHERE message_fts MATCH ?", ftsQuery(listOf(t), MatchMode.ANY)).toDouble()
            ln(1.0 + (total - df + 0.5) / (df + 0.5))
        }
        val avgLen = max(1.0, docs.map { it.second.size }.average().takeIf { !it.isNaN() } ?: 1.0)
        val hits = ArrayList<SearchHit>()
        for ((r, toks) in docs) {
            var score = 0.0
            var present = 0
            terms.forEachIndexed { i, t ->
                var tf = 0.0
                for (tok in toks) tf += when {
                    t.exact(tok) -> 1.0
                    t.prefix && tok.startsWith(t.word) -> 0.6
                    tok in t.alternatives -> 0.5
                    else -> 0.0
                }
                if (tf > 0) present++
                score += idf[i] * (tf * (K1 + 1)) / (tf + K1 * (1 - B + B * toks.size / avgLen))
            }
            if (mode == MatchMode.ALL && present < terms.size) continue
            if (present == 0) continue
            if (terms.size > 1 && inOrder(toks, terms)) score *= PHRASE_BONUS
            val snippet = Snippets.build(r.str("body"), { tok -> terms.any { it.matches(tok) } })
            hits.add(
                SearchHit(
                    r.long("id"), r.long("conversation"), r.str("title"), r.str("provider"), Direction.fromDb(r.str("direction")),
                    r.str("sender_name"), r.long("ts"), r.str("origin"), r.str("author"), score, snippet,
                ),
            )
        }
        hits.sortWith(compareByDescending<SearchHit> { it.score }.thenByDescending { it.ts }.thenByDescending { it.messageId })
        return SearchPage(hits.take(max(1, limit)), rows.size >= candidateLimit, terms.flatMap { it.alternatives }.distinct())
    }

    /**
     * The newest messages that pass [filter], for search by meaning. Returns at most [limit] and says whether more existed.
     * Bodies are handed to the caller only; nothing is logged or stored.
     */
    fun candidates(filter: SearchFilter = SearchFilter(), limit: Int = SEMANTIC_SCAN): Pair<List<SemanticCandidate>, Boolean> {
        val where = StringBuilder("1 = 1")
        val args = ArrayList<Any?>()
        applyFilter(filter, where, args)
        args.add(limit + 1)
        val rows = db.rows(
            """SELECT m.id, m.body FROM messages m JOIN conversations c ON c.id = m.conversation
               WHERE ${where} ORDER BY m.ts DESC, m.id DESC LIMIT ?""",
            *args.toTypedArray(),
        )
        val more = rows.size > limit
        return rows.take(limit).map { SemanticCandidate(it.long("id"), it.str("body")) }.filter { it.body.isNotBlank() } to more
    }

    /** Hits for specific message ids (used for results found by meaning only), with the same fields as keyword hits. */
    fun hitsByIds(ids: List<Long>, query: String): List<SearchHit> {
        if (ids.isEmpty()) return emptyList()
        val words = SearchText.tokens(query.take(MAX_QUERY_CHARS)).map { it.folded }.toSet()
        val rows = db.rows(
            """SELECT m.id, m.conversation, m.direction, m.body, m.ts, m.origin, m.author, COALESCE(p.display,'') AS sender_name,
                c.title AS title, c.provider AS provider
               FROM messages m JOIN conversations c ON c.id = m.conversation LEFT JOIN participants p ON p.id = m.sender
               WHERE m.id IN (${ids.joinToString(",") { "?" }})""",
            *ids.toTypedArray(),
        )
        val byId = rows.associateBy { it.long("id") }
        return ids.mapNotNull { id ->
            val r = byId[id] ?: return@mapNotNull null
            SearchHit(
                id, r.long("conversation"), r.str("title"), r.str("provider"), Direction.fromDb(r.str("direction")),
                r.str("sender_name"), r.long("ts"), r.str("origin"), r.str("author"), 0.0,
                Snippets.build(r.str("body"), { tok -> tok in words }),
            )
        }
    }

    private fun parseTerms(query: String, prefixLast: Boolean): List<QueryTerm> {
        val words = SearchText.tokens(query.take(MAX_QUERY_CHARS)).map { it.folded }.filter { it.codePointCount(0, it.length) >= 2 && it.length <= MAX_TERM_CHARS }
            .distinct().take(MAX_TERMS)
        return words.mapIndexed { i, w ->
            val alts = if (semantic.available) semantic.related(w).map(SearchText::fold).filter { it != w && it.isNotBlank() }.distinct().take(MAX_RELATED) else emptyList()
            QueryTerm(w, prefixLast && i == words.lastIndex, alts)
        }
    }

    /** Quoted tokens only: letters and digits, so no query text can become an FTS operator. */
    private fun ftsQuery(terms: List<QueryTerm>, mode: MatchMode): String =
        if (mode == MatchMode.ALL) terms.joinToString(" ") { "\"" + it.word + (if (it.prefix) "*" else "") + "\"" }
        else terms.flatMap { it.variants() }.joinToString(" OR ") { "\"" + it + "\"" }

    private fun inOrder(toks: List<String>, terms: List<QueryTerm>): Boolean {
        for (s in 0..toks.size - terms.size) if (terms.indices.all { terms[it].matches(toks[s + it]) }) return true
        return false
    }

    private fun applyFilter(f: SearchFilter, where: StringBuilder, args: MutableList<Any?>) {
        if (f.providers.isNotEmpty()) {
            where.append(" AND lower(c.provider) IN (").append(f.providers.joinToString(",") { "?" }).append(")")
            f.providers.forEach { args.add(it.lowercase(Locale.ROOT)) }
        }
        if (f.authors.isNotEmpty()) {
            where.append(" AND m.author IN (").append(f.authors.joinToString(",") { "?" }).append(")")
            f.authors.forEach { args.add(it.db) }
        }
        f.origin?.let { where.append(" AND m.origin = ?"); args.add(it) }
        f.direction?.let { where.append(" AND m.direction = ?"); args.add(it.db) }
        f.conversation?.let { where.append(" AND m.conversation = ?"); args.add(it) }
        f.fromTs?.let { where.append(" AND m.ts >= ?"); args.add(it) }
        f.toTs?.let { where.append(" AND m.ts < ?"); args.add(it) }
        f.contact?.trim()?.take(MAX_QUERY_CHARS)?.takeIf { it.isNotEmpty() }?.let { c ->
            val like = "%" + c.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
            where.append(
                """ AND (c.title LIKE ? ESCAPE '\' OR EXISTS(SELECT 1 FROM participants q WHERE q.conversation = m.conversation AND q.is_self = 0
                    AND (q.display LIKE ? ESCAPE '\' OR q.phone LIKE ? ESCAPE '\')))""",
            )
            args.add(like); args.add(like); args.add(like)
        }
    }

    companion object {
        const val MAX_QUERY_CHARS = 200
        const val MAX_TERMS = 8
        const val MAX_TERM_CHARS = 64
        const val MAX_RELATED = 6
        const val SEMANTIC_SCAN = 1_500
        const val CANDIDATES = 400
        const val CANDIDATES_GROUPED = 800
        private const val K1 = 1.2
        private const val B = 0.75
        private const val PHRASE_BONUS = 1.25
    }
}
