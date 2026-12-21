package com.victorious.comms

import java.security.SecureRandom

enum class FollowKind {
    /** "Remind me if nobody has replied by then" (the original follow-up reminder). */
    NO_REPLY,
    /** A reminder on one message at a chosen time. It always fires, whatever arrived since. */
    AT_TIME,
}

enum class FollowState {
    /** Waiting for its time. */
    WAITING,
    /** Its time came and nothing had been received from the other side since it was set: the owner was reminded. */
    NOTIFIED,
    /** Its time came and a reply had already arrived: nothing was shown. */
    ANSWERED,
    /** The owner cancelled it or dismissed it. */
    DISMISSED,
    ;

    /** A reminder the owner may still act on (cancel or dismiss). */
    val open get() = this == WAITING || this == NOTIFIED
}

data class FollowUp(
    val uid: String, val conversation: Long, val note: String, val dueAt: Long,
    val state: FollowState, val created: Long, val updated: Long,
    val kind: FollowKind = FollowKind.NO_REPLY,
    /** For AT_TIME reminders: "archive:<archive message id>". */
    val messageRef: String? = null,
) {
    /** The archive message id this reminder is tied to, or null. */
    val archiveMessageId: Long? get() = messageRef?.takeIf { it.startsWith(MESSAGE_PREFIX) }?.removePrefix(MESSAGE_PREFIX)?.toLongOrNull()

    companion object { const val MESSAGE_PREFIX = "archive:" }
}

/**
 * "Remind me if nobody has replied by then" (roadmap item 6, follow-up reminders). It only ever reminds the owner: nothing here
 * sends, drafts or replies, and a reminder is never an automation trigger.
 *
 *  - A reply is any received (direction IN) message in that conversation stamped after the reminder was set. It is checked when the
 *    reminder comes due, so a reply that arrived in the meantime makes it ANSWERED and silent.
 *  - A reminder that comes due late (phone off, alarm delayed) is still shown: unlike a scheduled send it is harmless to be late.
 *  - One open reminder per conversation, at most [MAX_OPEN] in all; the note is the owner's own text, capped at [MAX_NOTE].
 *  - [claimDue] is one transaction with a state-guarded update, so a reminder is handed out once.
 *
 * Pure storage and state. The caller (an Android alarm and a notification) does the reminding.
 */
class FollowUps(private val archive: Archive) {
    private val db get() = archive.db

    fun add(conversation: Long, dueAt: Long, note: String = ""): FollowUp = db.tx {
        archive.conversation(conversation) ?: throw IllegalArgumentException("That conversation does not exist.")
        val now = archive.clock()
        require(dueAt >= now + MIN_LEAD_MS) { "Pick a time at least ${MIN_LEAD_MS / 1000} seconds from now." }
        require(dueAt <= now + MAX_AHEAD_MS) { "Reminders are limited to one year ahead." }
        require(db.count("SELECT COUNT(*) n FROM followups WHERE conversation=? AND kind='NO_REPLY' AND state IN ('WAITING','NOTIFIED')", conversation) == 0L) {
            "This conversation already has a reminder. Cancel or dismiss it first."
        }
        require(db.count("SELECT COUNT(*) n FROM followups WHERE state IN ('WAITING','NOTIFIED')") < MAX_OPEN) { "Too many open reminders (${MAX_OPEN}). Cancel some first." }
        val uid = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        db.insert(
            "INSERT INTO followups(uid,conversation,note,due_at,state,created,updated) VALUES(?,?,?,?,?,?,?)",
            uid, conversation, note.trim().take(MAX_NOTE), dueAt, FollowState.WAITING.name, now, now,
        )
        prune()
        get(uid)!!
    }

    fun get(uid: String): FollowUp? = db.one("SELECT * FROM followups WHERE uid=?", uid)?.let(::toFollowUp)

    /** The conversation's open no-reply reminder (waiting, or fired and not yet dismissed), if any. Message reminders are listed separately. */
    fun open(conversation: Long): FollowUp? =
        db.one("SELECT * FROM followups WHERE conversation=? AND kind='NO_REPLY' AND state IN ('WAITING','NOTIFIED') ORDER BY id DESC LIMIT 1", conversation)?.let(::toFollowUp)

    /**
     * Sets a reminder on one saved message at [dueAt]. Unlike a no-reply reminder it always fires at its time, and several may exist
     * per conversation (the overall open cap of [MAX_OPEN] covers both kinds). Only reminds: nothing is sent, drafted or replied.
     */
    fun addAtTime(conversation: Long, messageId: Long, dueAt: Long, note: String = ""): FollowUp = db.tx {
        archive.conversation(conversation) ?: throw IllegalArgumentException("That conversation does not exist.")
        val m = archive.message(messageId)
        require(m != null && m.conversation == conversation) { "That message is no longer saved in this conversation." }
        val now = archive.clock()
        require(dueAt >= now + MIN_LEAD_MS) { "Pick a time at least " + (MIN_LEAD_MS / 1000) + " seconds from now." }
        require(dueAt <= now + MAX_AHEAD_MS) { "Reminders are limited to one year ahead." }
        require(db.count("SELECT COUNT(*) n FROM followups WHERE state IN ('WAITING','NOTIFIED')") < MAX_OPEN) { "Too many open reminders (" + MAX_OPEN + "). Cancel some first." }
        val uid = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        db.insert(
            "INSERT INTO followups(uid,conversation,note,due_at,state,created,updated,kind,message_ref) VALUES(?,?,?,?,?,?,?,?,?)",
            uid, conversation, note.trim().take(MAX_NOTE), dueAt, FollowState.WAITING.name, now, now, FollowKind.AT_TIME.name, FollowUp.MESSAGE_PREFIX + messageId,
        )
        prune()
        get(uid)!!
    }

    /** Open message reminders of one conversation, soonest first. */
    fun openForMessages(conversation: Long): List<FollowUp> = db.rows(
        "SELECT * FROM followups WHERE conversation=? AND kind='AT_TIME' AND state IN ('WAITING','NOTIFIED') ORDER BY due_at, id", conversation,
    ).map(::toFollowUp)

    /** True while the message a reminder is tied to is still saved. Always true for reminders not tied to a message. */
    fun messagePresent(f: FollowUp): Boolean {
        val id = f.archiveMessageId ?: return f.kind != FollowKind.AT_TIME
        return db.count("SELECT COUNT(*) n FROM messages WHERE id=? AND conversation=?", id, f.conversation) > 0
    }

    /** The first [max] characters of the tied message, on one line, or null if it is gone or the reminder has no message. */
    fun snippet(f: FollowUp, max: Int = 60): String? {
        val id = f.archiveMessageId ?: return null
        val m = archive.message(id)?.takeIf { it.conversation == f.conversation } ?: return null
        return m.body.replace(Regex("\\s+"), " ").trim().take(max)
    }

    /** Open reminders, soonest first, then the most recent finished ones. */
    fun list(limit: Int = 100): List<FollowUp> = db.rows(
        """SELECT * FROM followups ORDER BY CASE WHEN state IN ('WAITING','NOTIFIED') THEN 0 ELSE 1 END,
            CASE WHEN state IN ('WAITING','NOTIFIED') THEN due_at END, updated DESC, id DESC LIMIT ?""", limit,
    ).map(::toFollowUp)

    /** When the next alarm should fire, or null if nothing is waiting. Includes overdue ones (they resolve on the next claim). */
    fun nextDue(): Long? = db.one("SELECT MIN(due_at) t FROM followups WHERE state='WAITING'")?.get("t")?.toLongOrNull()

    /** True if something was received in the conversation after the reminder was set. */
    fun hasReply(f: FollowUp): Boolean =
        db.count("SELECT COUNT(*) n FROM messages WHERE conversation=? AND direction=? AND ts>?", f.conversation, Direction.IN.db, f.created) > 0

    /**
     * Reminders whose time has come and that nobody has answered. Each returned one is already NOTIFIED. Those that were answered
     * become ANSWERED and are not returned. A conversation deleted meanwhile drops its reminders (see [Archive.deleteConversation]).
     */
    fun claimDue(limit: Int = 20): List<FollowUp> = db.tx {
        val now = archive.clock()
        val out = ArrayList<FollowUp>()
        for (r in db.rows("SELECT * FROM followups WHERE state='WAITING' AND due_at <= ? ORDER BY due_at, id LIMIT ?", now, limit)) {
            val f = toFollowUp(r)
            val to = if (f.kind == FollowKind.NO_REPLY && hasReply(f)) FollowState.ANSWERED else FollowState.NOTIFIED
            if (db.update("UPDATE followups SET state=?, updated=? WHERE uid=? AND state='WAITING'", to.name, now, f.uid) == 1 && to == FollowState.NOTIFIED) {
                out.add(f.copy(state = to, updated = now))
            }
        }
        out
    }

    /** Cancel a waiting reminder or dismiss one that fired. False if it was already finished. */
    fun dismiss(uid: String): Boolean =
        db.update("UPDATE followups SET state='DISMISSED', updated=? WHERE uid=? AND state IN ('WAITING','NOTIFIED')", archive.clock(), uid) == 1

    private fun prune() {
        db.update("DELETE FROM followups WHERE state IN ('ANSWERED','DISMISSED') AND id NOT IN (SELECT id FROM followups WHERE state IN ('ANSWERED','DISMISSED') ORDER BY id DESC LIMIT ?)", KEEP_FINISHED)
    }

    private fun toFollowUp(r: Row) = FollowUp(
        r.str("uid"), r.long("conversation"), r.str("note"), r.long("due_at"),
        FollowState.valueOf(r.str("state")), r.long("created"), r.long("updated"),
        r["kind"]?.let { k -> runCatching { FollowKind.valueOf(k) }.getOrNull() } ?: FollowKind.NO_REPLY,
        r["message_ref"],
    )

    companion object {
        const val MIN_LEAD_MS = 10_000L
        const val MAX_AHEAD_MS = 365L * 24 * 3_600_000
        const val MAX_OPEN = 100L
        const val MAX_NOTE = 200
        const val KEEP_FINISHED = 50
    }
}
