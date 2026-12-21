package com.victorious.comms

data class Snooze(val key: String, val untilMs: Long, val createdMs: Long)

/**
 * Chat snooze (roadmap 7a): takes a chat out of the Inbox and keeps it quiet until a chosen time. A snooze is keyed by the
 * unified inbox key (for example "sms:<threadId>" or "mx:<account>:<room>"). A new message does not end a snooze.
 * Pure storage; the caller filters the inbox and silences notifications. Nothing here sends anything.
 */
class Snoozes(private val archive: Archive) {
    private val db get() = archive.db

    /** Snoozes [key] until [untilMs], replacing an earlier snooze of the same chat. */
    fun snooze(key: String, untilMs: Long): Snooze = db.tx {
        require(key.isNotBlank() && key.length <= MAX_KEY && !key.startsWith("bot:")) { "This chat cannot be snoozed." }
        val now = archive.clock()
        require(untilMs >= now + MIN_LEAD_MS) { "Pick a time at least " + (MIN_LEAD_MS / 1000) + " seconds from now." }
        require(untilMs <= now + MAX_AHEAD_MS) { "Snoozes are limited to one year ahead." }
        expire()
        val exists = db.count("SELECT COUNT(*) n FROM snoozes WHERE inbox_key=?", key) > 0
        require(exists || db.count("SELECT COUNT(*) n FROM snoozes") < MAX_ROWS) { "Too many snoozed chats (" + MAX_ROWS + "). Unsnooze some first." }
        db.update("DELETE FROM snoozes WHERE inbox_key=?", key)
        db.insert("INSERT INTO snoozes(inbox_key,until_ms,created_ms) VALUES(?,?,?)", key, untilMs, now)
        Snooze(key, untilMs, now)
    }

    /** Ends a snooze early. False if the chat was not snoozed. */
    fun unsnooze(key: String): Boolean = db.update("DELETE FROM snoozes WHERE inbox_key=?", key) > 0

    /** Removes snoozes whose time has passed. Returns how many were removed. */
    fun expire(): Int = db.update("DELETE FROM snoozes WHERE until_ms<=?", archive.clock())

    /** Snoozes still in force, soonest end first. Does not delete anything. */
    fun active(): List<Snooze> = db.rows("SELECT * FROM snoozes WHERE until_ms>? ORDER BY until_ms, inbox_key", archive.clock())
        .map { Snooze(it.str("inbox_key"), it.long("until_ms"), it.long("created_ms")) }

    fun activeKeys(): Set<String> = active().map { it.key }.toSet()

    fun isSnoozed(key: String): Boolean = db.count("SELECT COUNT(*) n FROM snoozes WHERE inbox_key=? AND until_ms>?", key, archive.clock()) > 0

    /** When the next snooze ends, or null if none is in force. */
    fun nextWake(): Long? = db.one("SELECT MIN(until_ms) t FROM snoozes WHERE until_ms>?", archive.clock())?.get("t")?.toLongOrNull()

    companion object {
        const val MIN_LEAD_MS = 10_000L
        const val MAX_AHEAD_MS = 365L * 24 * 3_600_000
        const val MAX_ROWS = 200L
        const val MAX_KEY = 512
    }
}
