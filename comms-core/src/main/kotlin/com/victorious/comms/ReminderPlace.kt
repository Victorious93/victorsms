package com.victorious.comms

/**
 * Where to open a reminder that was set on a message outside the saved conversations (roadmap 7b): an SMS thread or a Matrix room.
 * Stored in `followups.place` and read back with [parse], which returns null for anything it does not fully understand. Pure text
 * handling: no storage, no sending (Victorious Framework).
 *
 *  - `smsthread:<thread id>|<address>`: the Android SMS thread and the address shown as its title.
 *  - `matrixroom:<account>|<room id>`: the Matrix account (`@user:server`) and room (`!...`).
 */
sealed class ReminderPlace {
    abstract fun encode(): String

    data class SmsThread(val threadId: Long, val address: String) : ReminderPlace() {
        override fun encode() = "smsthread:$threadId|$address"
    }

    data class MatrixRoom(val accountId: String, val roomId: String) : ReminderPlace() {
        override fun encode() = "matrixroom:$accountId|$roomId"
    }

    companion object {
        const val MAX_LENGTH = 512
        private const val MAX_ADDRESS = 120

        fun parse(text: String?): ReminderPlace? {
            if (text == null || text.length > MAX_LENGTH) return null
            return when {
                text.startsWith("smsthread:") -> sms(text.removePrefix("smsthread:"))
                text.startsWith("matrixroom:") -> matrix(text.removePrefix("matrixroom:"))
                else -> null
            }
        }

        private fun halves(s: String): Pair<String, String>? {
            val parts = s.split('|')
            return if (parts.size == 2) parts[0] to parts[1] else null
        }

        private fun sms(s: String): SmsThread? {
            val (tid, address) = halves(s) ?: return null
            if (tid.isEmpty() || tid.length > 18 || !tid.all { it in '0'..'9' }) return null
            val id = tid.toLong().takeIf { it > 0 } ?: return null
            // Phone numbers may hold spaces; nothing may hold control characters, and the address may not be blank or padded.
            if (address.isBlank() || address.length > MAX_ADDRESS || address != address.trim() || address.any { it.isISOControl() }) return null
            return SmsThread(id, address)
        }

        private fun matrix(s: String): MatrixRoom? {
            val (account, room) = halves(s) ?: return null
            if (!account.startsWith("@") || !room.startsWith("!") || account.length < 2 || room.length < 2) return null
            if (account.any { it.isWhitespace() || it.isISOControl() } || room.any { it.isWhitespace() || it.isISOControl() }) return null
            return MatrixRoom(account, room)
        }
    }
}
