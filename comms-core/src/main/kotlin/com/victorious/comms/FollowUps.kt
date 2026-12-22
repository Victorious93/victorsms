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
    /** For AT_TIME reminders: a [MessageRef] (`archive:<id>`, or `sms:`/`mms:`/`matrix:` for a message outside the archive). */
    val messageRef: String? = null,
    /** For a reminder on a message outside the archive: where to open it ([ReminderPlace]). Null for saved conversations. */
    val place: String? = null,
    /** The chat's title when [place] is set (saved conversations take their title from the archive). */
    val title: String = "",
    /** Up to 60 characters of the message, on one line, when [place] is set. */
    val preview: String = "",
) {
    /** True for a reminder set from the SMS thread or a Matrix room rather than a saved conversation. */
    val outsideArchive: Boolean get() = place != null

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

    /**
     * Sets a reminder on one message that is not in the saved conversations: an SMS or MMS of the Android provider, or a Matrix event.
     * The chat's [title] and a one-line [preview] of the message (at most 60 characters) are kept with the reminder, because the
     * archive does not hold the message. The reminder is stored with conversation 0. Same time limits and open cap as
     * [addAtTime]. Only reminds: nothing is sent, drafted or replied.
     */
    fun addForLiveMessage(ref: MessageRef, place: ReminderPlace, title: String, preview: String, dueAt: Long, note: String = ""): FollowUp = db.tx {
        when (ref) {
            is MessageRef.SmsProviderMessage, is MessageRef.MmsProviderMessage ->
                require(place is ReminderPlace.SmsThread) { "A text message reminder needs its SMS thread." }
            is MessageRef.MatrixEvent ->
                require(place is ReminderPlace.MatrixRoom && place.roomId == ref.roomId) { "A Matrix message reminder needs its own room." }
            is MessageRef.ArchiveMessage -> throw IllegalArgumentException("Saved messages use addAtTime.")
        }
        val encoded = place.encode()
        require(ReminderPlace.parse(encoded) == place) { "That chat cannot be stored." }
        val now = archive.clock()
        require(dueAt >= now + MIN_LEAD_MS) { "Pick a time at least " + (MIN_LEAD_MS / 1000) + " seconds from now." }
        require(dueAt <= now + MAX_AHEAD_MS) { "Reminders are limited to one year ahead." }
        require(db.count("SELECT COUNT(*) n FROM followups WHERE state IN ('WAITING','NOTIFIED')") < MAX_OPEN) { "Too many open reminders (" + MAX_OPEN + "). Cancel some first." }
        val uid = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        db.insert(
            "INSERT INTO followups(uid,conversation,note,due_at,state,created,updated,kind,message_ref,place,title,preview) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",
            uid, OUTSIDE_ARCHIVE, note.trim().take(MAX_NOTE), dueAt, FollowState.WAITING.name, now, now, FollowKind.AT_TIME.name, ref.encode(),
            encoded, oneLine(title, MAX_TITLE), oneLine(preview, MAX_PREVIEW),
        )
        prune()
        get(uid)!!
    }

    /** Open reminders set from one SMS thread or Matrix room, soonest first. */
    fun openForPlace(place: ReminderPlace): List<FollowUp> = db.rows(
        "SELECT * FROM followups WHERE place=? AND kind='AT_TIME' AND state IN ('WAITING','NOTIFIED') ORDER BY due_at, id", place.encode(),
    ).map(::toFollowUp)

    /** Open message reminders of one conversation, soonest first. */
    fun openForMessages(conversation: Long): List<FollowUp> = db.rows(
        "SELECT * FROM followups WHERE conversation=? AND kind='AT_TIME' AND state IN ('WAITING','NOTIFIED') ORDER BY due_at, id", conversation,
    ).map(::toFollowUp)

    /** True while the message a reminder is tied to is still saved. Always true for reminders not tied to a message. */
    fun messagePresent(f: FollowUp): Boolean {
        // A message outside the archive cannot be checked here; the reminder keeps its own preview instead.
        if (f.outsideArchive) return true
        val id = f.archiveMessageId ?: return f.kind != FollowKind.AT_TIME
        return db.count("SELECT COUNT(*) n FROM messages WHERE id=? AND conversation=?", id, f.conversation) > 0
    }

    /** The first [max] characters of the tied message, on one line, or null if it is gone or the reminder has no message. */
    fun snippet(f: FollowUp, max: Int = 60): String? {
        if (f.outsideArchive) return f.preview.take(max).ifBlank { null }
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
        r["place"],
        r["title"].orEmpty(),
        r["preview"].orEmpty(),
    )

    private fun oneLine(s: String, max: Int) = s.replace(Regex("\\s+"), " ").trim().filterNot { it.isISOControl() }.take(max)

    companion object {
        const val MIN_LEAD_MS = 10_000L
        const val MAX_AHEAD_MS = 365L * 24 * 3_600_000
        const val MAX_OPEN = 100L
        const val MAX_NOTE = 200
        const val KEEP_FINISHED = 50
        const val MAX_TITLE = 80
        const val MAX_PREVIEW = 60
        /** The conversation number stored for reminders on messages outside the archive (archive ids start at 1). */
        const val OUTSIDE_ARCHIVE = 0L
    }
}
