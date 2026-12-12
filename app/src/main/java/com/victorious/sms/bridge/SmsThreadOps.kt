package com.victorious.sms.bridge

import com.victorious.sms.sms.SmsMessage
import com.victorious.sms.sms.SmsThread
import org.json.JSONArray
import org.json.JSONObject

/** Capability descriptors for live carrier SMS thread reads over the EXTERNAL_NODE bridge. */
object SmsThreadCapability {
    const val LIST = "sms.list_threads"
    const val READ = "sms.read_thread"
    val listDescriptor = CapabilityDescriptor(LIST, kind = "read", remoteAllowed = true, requiresConfirm = false)
    val readDescriptor = CapabilityDescriptor(READ, kind = "read", remoteAllowed = true, requiresConfirm = false)
    val OPS: Set<String> = setOf(LIST, READ)
}

/**
 * Wire shaping for [SmsThreadCapability.LIST] / [SmsThreadCapability.READ].
 *
 * Pure and injectable so JVM tests do not need a ContentResolver. The bridge still gates these behind
 * External control OFF-by-default and the paired app's READ grant; nothing here sends mail.
 * Bodies and numbers travel only in the reply to the approved caller — never into the audit log.
 */
object SmsThreadOps {
    const val DEFAULT_LIMIT = 50
    const val MAX_LIMIT = 100
    const val MAX_SNIPPET = 160
    const val MAX_BODY = 4_000
    const val MAX_ADDRESS = 64

    sealed class Reply {
        data class Ok(val result: JSONObject) : Reply()
        data class Err(val code: String) : Reply()
    }

    /** Do not query the provider or produce a partial reply when the blocklist cannot be loaded. */
    internal fun withPrivacyRules(
        loadBlocker: () -> (String) -> Boolean,
        query: ((String) -> Boolean) -> Reply,
    ): Reply {
        val blocked = try {
            loadBlocker()
        } catch (_: Exception) {
            return Reply.Err("internal_error")
        }
        return query(blocked)
    }

    fun limitOf(params: JSONObject): Int {
        val raw = if (params.has("limit")) params.optInt("limit", DEFAULT_LIMIT) else DEFAULT_LIMIT
        return raw.coerceIn(1, MAX_LIMIT)
    }

    /**
     * Newest-first page of threads. Optional keyset: `beforeDateMs` + `beforeThreadId` (exclusive).
     * Threads whose address is blocked are omitted entirely.
     */
    fun list(
        threads: List<SmsThread>,
        params: JSONObject,
        isBlocked: (String) -> Boolean = { false },
    ): Reply {
        val limit = limitOf(params)
        val beforeDate = if (params.has("beforeDateMs")) params.optLong("beforeDateMs") else null
        val beforeId = params.optLong("beforeThreadId", Long.MAX_VALUE)
        val filtered = threads
            .asSequence()
            .filter { it.threadId > 0 && it.address.isNotBlank() && !isBlocked(it.address) }
            .filter { t ->
                beforeDate == null || t.dateMs < beforeDate || (t.dateMs == beforeDate && t.threadId < beforeId)
            }
            .sortedWith(compareByDescending<SmsThread> { it.dateMs }.thenByDescending { it.threadId })
            .toList()
        val page = filtered.take(limit)
        val arr = JSONArray()
        page.forEach { t ->
            arr.put(
                JSONObject()
                    .put("threadId", t.threadId)
                    .put("address", clip(t.address, MAX_ADDRESS))
                    .put("snippet", clip(t.snippet, MAX_SNIPPET))
                    .put("dateMs", t.dateMs)
                    .put("unread", t.unread),
            )
        }
        return Reply.Ok(
            JSONObject()
                .put("threads", arr)
                .put("limit", limit)
                .put("hasMore", filtered.size > page.size),
        )
    }

    /**
     * One page of messages in [threadId], oldest-first within the page (newest page by default).
     * Optional keyset: `beforeDateMs` + `beforeId` (exclusive) to page older.
     * A blocked peer yields `not_found` (same as a missing thread), so the block list cannot be probed.
     */
    fun read(
        threadId: Long,
        messages: List<SmsMessage>,
        params: JSONObject,
        isBlocked: (String) -> Boolean = { false },
    ): Reply {
        if (threadId <= 0L) return Reply.Err("invalid_parameters")
        val peer = messages.firstOrNull()?.address
        if (peer != null && isBlocked(peer)) return Reply.Err("not_found")
        val limit = limitOf(params)
        val beforeDate = if (params.has("beforeDateMs")) params.optLong("beforeDateMs") else null
        val beforeId = params.optLong("beforeId", Long.MAX_VALUE)
        val eligible = messages
            .asSequence()
            .filter { it.id > 0 && !isBlocked(it.address) }
            .filter { m ->
                beforeDate == null || m.dateMs < beforeDate || (m.dateMs == beforeDate && m.id < beforeId)
            }
            .sortedWith(compareByDescending<SmsMessage> { it.dateMs }.thenByDescending { it.id })
            .toList()
        val pageNewestFirst = eligible.take(limit)
        val page = pageNewestFirst.asReversed()
        val arr = JSONArray()
        page.forEach { m ->
            arr.put(
                JSONObject()
                    .put("id", m.id)
                    .put("address", clip(m.address, MAX_ADDRESS))
                    .put("body", clip(m.body, MAX_BODY))
                    .put("dateMs", m.dateMs)
                    .put("outgoing", m.outgoing)
                    .put("unread", m.unread),
            )
        }
        return Reply.Ok(
            JSONObject()
                .put("threadId", threadId)
                .put("messages", arr)
                .put("limit", limit)
                .put("hasMore", eligible.size > pageNewestFirst.size),
        )
    }

    private fun clip(s: String, max: Int): String = if (s.length <= max) s else s.take(max)
}
