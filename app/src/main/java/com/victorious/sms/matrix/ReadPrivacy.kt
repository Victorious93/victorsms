package com.victorious.sms.matrix

import android.content.Context

/**
 * Whether other people in Matrix chats may see when you read and type. Off by default: rooms are still marked read
 * for your own devices with a private receipt (`m.read.private`), and no typing notices are sent. On: public read
 * receipts and typing notices, as most messengers do. Stored on this phone only.
 */
object ReadPrivacy {
    private const val PREFS = "matrix_privacy"
    private const val KEY = "share_read_and_typing"

    /** Which receipt to send when a chat is read. Kept free of SDK types so it is unit-tested on the JVM. */
    enum class Receipt { PUBLIC, PRIVATE }

    fun receiptFor(shares: Boolean): Receipt = if (shares) Receipt.PUBLIC else Receipt.PRIVATE

    fun shares(context: Context): Boolean = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)
    fun setShares(context: Context, value: Boolean) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, value).apply()

    /** "Alex is typing…" from the ids the server reports, without you and with names where known; null when nobody types. */
    fun typingLine(typingIds: List<String>, me: String, names: Map<String, String> = emptyMap()): String? {
        val others = typingIds.filter { it != me }.distinct()
        if (others.isEmpty()) return null
        fun name(id: String) = names[id]?.takeIf { it.isNotBlank() } ?: id.removePrefix("@").substringBefore(':')
        return when (others.size) {
            1 -> "${name(others[0])} is typing…"
            2 -> "${name(others[0])} and ${name(others[1])} are typing…"
            else -> "${others.size} people are typing…"
        }
    }

    /** A typing notice is sent at most this often while you keep typing (the server shows it for about 30 seconds). */
    const val TYPING_REFRESH_MS = 4_000L

    fun shouldSendTyping(shares: Boolean, draft: String, lastSentMs: Long, nowMs: Long): Boolean =
        shares && draft.isNotBlank() && nowMs - lastSentMs >= TYPING_REFRESH_MS
}
