package com.victorious.sms.bridge

import android.content.Context
import org.json.JSONObject
import java.util.Locale

/**
 * One line of the remote-action audit log. It names who asked ([source]), what they asked for ([op]) and what
 * happened ([outcome]). It never holds a phone number, a message body or any other content of the request.
 * [count] is more than 1 when identical consecutive events were merged; [atMs] is then the latest of them.
 */
data class AuditEntry(
    val key: String,
    val atMs: Long,
    val source: String,
    val op: String,
    val outcome: String,
    val count: Int = 1,
)

/**
 * Bounded, durable log of remote actions (a fleet app or a paired phone asking this phone to send a text or
 * place a call, and what the owner decided). Built on [PendingStore] so the same encrypted store and the
 * in-memory test double both work.
 *
 * Bounds: at most [maxEntries] lines, oldest dropped first. Identical consecutive events are merged into one
 * line with a count, so a peer repeating the same request cannot push real history out of the log.
 */
class AuditLog(private val store: PendingStore, private val maxEntries: Int = MAX_ENTRIES) {
    private val entries = ArrayList<AuditEntry>()
    private var nextSeq = 0L

    init {
        require(maxEntries >= 1)
        val raw = store.loadAll()
        val good = raw.mapNotNull { (key, json) -> decode(key, json) }.sortedBy { it.key }
        val goodKeys = good.mapTo(HashSet()) { it.key }
        raw.keys.filter { it !in goodKeys }.forEach { store.remove(it) }
        entries.addAll(good)
        nextSeq = (good.lastOrNull()?.key?.toLongOrNull() ?: -1L) + 1L
        trim()
    }

    @Synchronized
    fun record(atMs: Long, source: String, op: String, outcome: String) {
        val s = clean(source)
        val o = clean(op)
        val r = clean(outcome)
        val last = entries.lastOrNull()
        if (last != null && last.source == s && last.op == o && last.outcome == r) {
            val merged = last.copy(atMs = atMs, count = if (last.count < Int.MAX_VALUE) last.count + 1 else last.count)
            entries[entries.lastIndex] = merged
            store.put(merged.key, encode(merged))
            return
        }
        val entry = AuditEntry(keyFor(nextSeq++), atMs, s, o, r)
        entries.add(entry)
        store.put(entry.key, encode(entry))
        trim()
    }

    /** Newest first. */
    @Synchronized
    fun recent(limit: Int = maxEntries): List<AuditEntry> = entries.takeLast(limit.coerceAtLeast(0)).reversed()

    @Synchronized
    fun clear() {
        entries.forEach { store.remove(it.key) }
        entries.clear()
    }

    private fun trim() {
        while (entries.size > maxEntries) store.remove(entries.removeAt(0).key)
    }

    companion object {
        const val MAX_ENTRIES = 200
        const val MAX_FIELD = 64

        private fun keyFor(seq: Long) = String.format(Locale.ROOT, "%012d", seq)

        /** Single line, no control characters, bounded length. Peers choose some of these strings, so they are never trusted. */
        internal fun clean(value: String): String = buildString {
            for (ch in value) {
                if (length >= MAX_FIELD) break
                append(if (ch.isISOControl()) ' ' else ch)
            }
        }

        internal fun encode(e: AuditEntry): String = JSONObject()
            .put("atMs", e.atMs).put("source", e.source).put("op", e.op)
            .put("outcome", e.outcome).put("count", e.count).toString()

        internal fun decode(key: String, json: String): AuditEntry? {
            if (key.toLongOrNull() == null) return null
            return runCatching {
                val o = JSONObject(json)
                AuditEntry(
                    key, o.getLong("atMs"), clean(o.getString("source")), clean(o.getString("op")),
                    clean(o.getString("outcome")), o.optInt("count", 1).coerceAtLeast(1),
                )
            }.getOrNull()
        }
    }
}

/** The outcome words written to the audit log, in one place so every flow names the same thing the same way. */
object AuditOutcomes {
    /** The owner pressed Send on a desktop draft. DECLINED here means the app's permission was withdrawn first. */
    fun draftApproval(state: DraftState): String = when (state) {
        DraftState.SUBMITTED -> "approved_submitted"
        DraftState.DECLINED -> "blocked_by_policy"
        else -> "approved_" + state.name.lowercase()
    }

    /** The state a config import reached when the owner decided, or null when nothing was decided (so nothing is logged). */
    fun importDecision(state: ImportState?): String? = when (state) {
        ImportState.APPLIED -> "approved"
        ImportState.DENIED -> "denied"
        ImportState.EXPIRED -> "expired"
        ImportState.PENDING, null -> null
    }

    /** A request the authorizer turned away before it reached any handler: "refused_<code>". */
    fun refused(code: String): String = "refused_" + code.ifBlank { "unknown" }

    /** A read-style reply: "ok", or "rejected_<code>". */
    fun reply(ok: Boolean, error: String?): String = if (ok) "ok" else "rejected_" + (error?.takeIf { it.isNotBlank() } ?: "unknown")
}

/**
 * Budget for audit lines about callers the authorizer refused. Those callers are unpaired or unapproved apps, so
 * what they send is untrusted and unbounded; without a budget they could fill the log and push out real history.
 * At most [maxPerWindow] refusals are logged per [windowMs]; the rest are not logged individually.
 */
class RefusalBudget(private val maxPerWindow: Int = 10, private val windowMs: Long = 10 * 60_000L) {
    private var windowStartMs = 0L
    private var used = 0
    private var open = false

    init { require(maxPerWindow >= 1 && windowMs >= 1) }

    /** True when this refusal may be logged. A clock that moves backwards starts a fresh window. */
    @Synchronized
    fun admit(nowMs: Long): Boolean {
        if (!open || nowMs < windowStartMs || nowMs - windowStartMs >= windowMs) {
            open = true
            windowStartMs = nowMs
            used = 0
        }
        if (used >= maxPerWindow) return false
        used++
        return true
    }
}

/**
 * Process-wide audit log for remote actions. Recording never throws and never blocks the action it describes:
 * if the log is unavailable the action still proceeds. Before [ensureLoaded] (and in plain unit tests) it is a no-op.
 */
object AuditTrail {
    const val STORE_NAME = "audit_log"
    @Volatile private var log: AuditLog? = null

    fun ensureLoaded(context: Context) {
        if (log != null) return
        synchronized(this) {
            if (log != null) return
            val store = runCatching<PendingStore> { EncryptedPendingStore(context.applicationContext, STORE_NAME) }
                .getOrElse { MemoryPendingStore() }
            log = AuditLog(store)
        }
    }

    /** Tests and startup only: swaps the log and starts the refusal budget fresh. */
    internal fun attach(replacement: AuditLog?) { log = replacement; refusals = RefusalBudget() }

    fun record(source: String, op: String, outcome: String, nowMs: Long = System.currentTimeMillis()) {
        runCatching { log?.record(nowMs, source, op, outcome) }
    }

    @Volatile private var refusals = RefusalBudget()

    /** Past the budget, refusals collapse into one counted "suppressed" line instead of being dropped without trace. */
    fun recordRefused(source: String, op: String, code: String, nowMs: Long = System.currentTimeMillis()) {
        // An unpaired app chooses the op string, so only an op this node actually offers is kept; anything else is "unknown".
        if (refusals.admit(nowMs)) record(source, knownOp(op), AuditOutcomes.refused(code), nowMs)
        else record(SUPPRESSED_SOURCE, "bridge.refused", "suppressed_over_budget", nowMs)
    }

    const val SUPPRESSED_SOURCE = "(many callers)"

    /** Ops this node offers, plus the fixed audit op names. A refused request naming anything else is logged as "unknown". */
    internal val KNOWN_OPS: Set<String> by lazy {
        (BridgeReads.descriptors().map { it.name } + BridgeReads.STATUS + BridgeReads.CAPABILITIES +
            setOf("bridge.refused", "relay.call.place", "relay.sms.send", "relay.sms.send.status", "relay.call.status")).toSet()
    }

    internal fun knownOp(op: String): String = if (op in KNOWN_OPS) op else "unknown"

    fun recent(context: Context, limit: Int = AuditLog.MAX_ENTRIES): List<AuditEntry> {
        ensureLoaded(context)
        return log?.recent(limit).orEmpty()
    }

    fun clear(context: Context) {
        ensureLoaded(context)
        log?.clear()
    }
}
