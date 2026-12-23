package com.victorious.sms.sms

/**
 * Opt-in details on incoming-text alerts (roadmap 8c). Off by default: the alert then says only "New SMS", as before.
 * On: the alert names the sender, shows the text, and offers Reply, which sends only what the owner typed into the
 * notification after unlocking (rule 1). Pure Kotlin so the wording rules are unit-tested on the JVM.
 */
object SmsAlertDetails {
    const val PREFS = "sms_alert_details"
    const val KEY_SHOW = "show_sender_and_text"
    /** Longest preview the alert shows; the full text is in the conversation. */
    const val MAX_PREVIEW = 300

    fun enabled(ctx: android.content.Context): Boolean =
        ctx.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).getBoolean(KEY_SHOW, false)

    fun setEnabled(ctx: android.content.Context, on: Boolean) {
        ctx.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit().putBoolean(KEY_SHOW, on).apply()
    }

    /** One preview: control characters dropped, runs of blank space folded, cut at [MAX_PREVIEW] with an ellipsis. */
    fun preview(body: String, mms: Boolean): String {
        if (mms) return "Picture message"
        val folded = body.filter { it == '\n' || it == '\t' || !it.isISOControl() }.replace(Regex("[ \\t]+"), " ").replace(Regex("\\n{3,}"), "\n\n").trim()
        if (folded.isEmpty()) return "Empty message"
        return if (folded.length <= MAX_PREVIEW) folded else folded.take(MAX_PREVIEW - 1).trimEnd() + "…"
    }

    /** The reply to send, or null for nothing: blank text is never sent. */
    fun replyText(typed: CharSequence?): String? = typed?.toString()?.trim()?.takeIf { it.isNotEmpty() }
}
