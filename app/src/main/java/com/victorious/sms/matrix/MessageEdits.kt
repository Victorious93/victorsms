package com.victorious.sms.matrix

/**
 * Rules for editing and deleting the owner's own Matrix messages (roadmap 8a). Kept free of SDK types so they are
 * unit-tested on the JVM. Both acts only ever run from the owner's tap; deleting also asks once on screen first.
 */
object MessageEdits {
    /** Text the screen shows in place of a deleted message. */
    const val DELETED = "Message deleted"

    /** Only the owner's own text messages that the server says are editable, and not deleted ones. */
    fun canEdit(mine: Boolean, sdkEditable: Boolean, isText: Boolean, deleted: Boolean): Boolean =
        mine && sdkEditable && isText && !deleted

    /** Only the owner's own messages that are not already deleted. One still sending can be withdrawn too. */
    fun canDelete(mine: Boolean, hasItemId: Boolean, deleted: Boolean): Boolean = mine && hasItemId && !deleted

    /**
     * The text to send as the new version, or null when there is nothing to send: a blank box, or the same text as now
     * (ignoring spaces at the ends).
     */
    fun newText(original: String, typed: String): String? {
        val t = typed.trim()
        return if (t.isEmpty() || t == original.trim()) null else t
    }
}
