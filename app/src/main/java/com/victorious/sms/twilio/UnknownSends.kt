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
        const val WARNING = "Warning: an earlier try to send this exact message has no known outcome. " +
            "Check the alias messages first, or it may arrive twice."
        private val lock = Any()
    }
}
