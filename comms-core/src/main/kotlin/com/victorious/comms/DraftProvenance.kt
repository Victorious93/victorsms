package com.victorious.comms

/**
 * Who wrote a text the owner sends from the composer. An AI draft that the owner sends unchanged is
 * [Author.BOT_APPROVED]; one they changed is [Author.BOT_EDITED]; anything else is the owner's own ([Author.OWNER]).
 * The owner's Send press is the approval in every case: nothing here sends.
 */
object DraftProvenance {
    /** [aiDraft] is the draft text Draft reply put in the composer, or null when the composer holds no AI draft. */
    fun author(aiDraft: String?, sent: String): Author =
        when {
            aiDraft == null -> Author.OWNER
            sent.trim() == aiDraft.trim() -> Author.BOT_APPROVED
            else -> Author.BOT_EDITED
        }

    /** The words shown before a sent text's delivery status, or null for the owner's own text. */
    fun label(author: Author): String? =
        when (author) {
            Author.OWNER -> null
            Author.BOT_APPROVED -> "AI draft you sent as written"
            Author.BOT_EDITED -> "AI draft you edited"
            Author.BOT_AUTO -> "Sent automatically"
        }
}
