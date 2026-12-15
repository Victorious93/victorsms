package com.victorious.sms.twilio

import java.security.MessageDigest

/**
 * Remembers alias messages whose outcome is not known, so the confirm dialog can warn before the same one
 * is sent again. An entry is written **before** the request, so a killed app also leaves it, and removed
 * once Twilio answers or nothing was sent. Only a hash and a time are stored: no number, text or link.
 * It never blocks or retries a send.
 */
class UnknownSends(
    private val load: () -> Set<String>,
    private val save: (Set<String>) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** True if this exact message was handed to Twilio in the last 7 days and no answer is on record. */
    fun contains(from: String, to: String, body: String, mediaUrl: String?): Boolean =
        key(from, to, body, mediaUrl).let { key -> synchronized(lock) { current().containsKey(key) } }

    /** Runs [send], which makes at most one request, keeping the record in step with what happened. */
    fun <T> track(from: String, to: String, body: String, mediaUrl: String?, send: () -> T): T {
        val key = key(from, to, body, mediaUrl)
        val earlier = synchronized(lock) {
            val entries = current()
            val before = entries[key]
            entries[key] = now()
            write(entries)
            before
        }
        val result = try {
            send()
        } catch (e: TwilioUnknownOutcome) {
            throw e
        } catch (e: Exception) {
            // This attempt sent nothing. An earlier unanswered one is still unanswered.
            put(key, earlier)
            throw e
        }
        put(key, null)
        return result
    }

    /** How many alias messages currently have no known outcome (the last 7 days). */
    fun count(): Int = synchronized(lock) { current().size }

    /**
     * Clears every unknown entry that matches a message Twilio lists as sent from the alias at or after the entry's
     * time (less [CLOCK_SKEW_MS]): Twilio created it, so the send did reach Twilio. [sent] holds (from, to, body, timeMs).
     * Messages with media cannot be matched here, because Twilio does not return the original media link.
     * Returns how many entries were cleared. Nothing is sent or retried.
     */
    fun resolve(sent: List<SentMessage>): Int = synchronized(lock) {
        val entries = current()
        if (entries.isEmpty()) return@synchronized 0
        var cleared = 0
        for (m in sent) {
            val k = key(m.from, m.to, m.body, null)
            val at = entries[k] ?: continue
            if (m.timeMs >= at - CLOCK_SKEW_MS) { entries.remove(k); cleared++ }
        }
        if (cleared > 0) write(entries)
        cleared
    }

    /** The owner checked the alias messages and dismissed the list. */
    fun clear() = synchronized(lock) { write(emptyMap()) }

    private fun put(key: String, time: Long?) = synchronized(lock) {
        val entries = current()
        if (time == null) entries.remove(key) else entries[key] = time
        write(entries)
    }

    private fun current(): MutableMap<String, Long> {
        val oldest = now() - KEEP_MS
        return load().mapNotNull { entry ->
            val time = entry.substringAfter(':', "").toLongOrNull()
            if (time == null || time < oldest) null else entry.substringBefore(':') to time
        }.toMap().toMutableMap()
    }

    private fun write(entries: Map<String, Long>) =
        save(entries.entries.sortedByDescending { it.value }.take(MAX_ENTRIES).map { "${it.key}:${it.value}" }.toSet())

    private fun key(from: String, to: String, body: String, mediaUrl: String?): String {
        val text = listOf(PhoneNumbers.normalize(from), PhoneNumbers.normalize(to), body, mediaUrl.orEmpty())
            .joinToString("") { "${it.length}:$it" }
        return MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val KEEP_MS = 7L * 24 * 60 * 60 * 1000
        const val MAX_ENTRIES = 100
        /** Twilio's clock and the phone's may differ; a match a little before the entry still counts. */
        const val CLOCK_SKEW_MS = 10L * 60 * 1000
        const val WARNING = "Warning: an earlier try to send this exact message has no known outcome. " +
            "Check the alias messages first, or it may arrive twice."
        private val lock = Any()
    }
}

/** One message Twilio lists as sent from an alias, as [UnknownSends.resolve] needs it. Kept in memory only. */
data class SentMessage(val from: String, val to: String, val body: String, val timeMs: Long)
