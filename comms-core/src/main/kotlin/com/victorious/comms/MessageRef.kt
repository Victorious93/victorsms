package com.victorious.comms

/**
 * What a reminder's `message_ref` points at (roadmap 7b), so the stored text has one strict reading. Saved conversations use the
 * archive form; the SMS thread and Matrix room screens use the others (see [FollowUps.addForLiveMessage]).
 *
 *  - `archive:<id>`: a saved archive message (the existing form, read the same way as [FollowUp.archiveMessageId]).
 *  - `sms:<id>`: a row id of the Android SMS provider (`content://sms`).
 *  - `mms:<id>`: a row id of the Android MMS provider (`content://mms`). Kept apart from `sms:` because the two tables number
 *    their rows separately, so the same number can name two different messages.
 *  - `matrix:<room id>|<event id>`: a Matrix room (`!...`) and event (`$...`). A `|` cannot occur in either id.
 *
 * [parse] returns null for anything else (blank, unknown prefix, zero or negative id, non-digits, spaces or control characters,
 * a missing half, too long). It never throws and never guesses. Pure text handling: no storage, no sending.
 */
sealed class MessageRef {
    abstract fun encode(): String

    data class ArchiveMessage(val id: Long) : MessageRef() { override fun encode() = "archive:$id" }
    data class SmsProviderMessage(val id: Long) : MessageRef() { override fun encode() = "sms:$id" }
    data class MmsProviderMessage(val id: Long) : MessageRef() { override fun encode() = "mms:$id" }
    data class MatrixEvent(val roomId: String, val eventId: String) : MessageRef() { override fun encode() = "matrix:$roomId|$eventId" }

    companion object {
        /** The longest stored reference accepted. */
        const val MAX_LENGTH = 512

        fun parse(text: String?): MessageRef? {
            if (text == null || text.length > MAX_LENGTH) return null
            return when {
                text.startsWith("archive:") -> positiveId(text.removePrefix("archive:"))?.let(::ArchiveMessage)
                text.startsWith("sms:") -> positiveId(text.removePrefix("sms:"))?.let(::SmsProviderMessage)
                text.startsWith("mms:") -> positiveId(text.removePrefix("mms:"))?.let(::MmsProviderMessage)
                text.startsWith("matrix:") -> matrix(text.removePrefix("matrix:"))
                else -> null
            }
        }

        private fun positiveId(s: String): Long? =
            if (s.isNotEmpty() && s.length <= 18 && s.all { it in '0'..'9' }) s.toLong().takeIf { it > 0 } else null

        private fun matrix(s: String): MatrixEvent? {
            val parts = s.split('|')
            if (parts.size != 2) return null
            val (room, event) = parts
            if (!room.startsWith("!") || !event.startsWith("$")) return null
            if (room.length < 2 || event.length < 2) return null
            if (!plain(room) || !plain(event)) return null
            return MatrixEvent(room, event)
        }

        /** No whitespace or control characters (Matrix ids contain neither). */
        private fun plain(s: String) = s.none { it.isWhitespace() || it.isISOControl() }
    }
}
