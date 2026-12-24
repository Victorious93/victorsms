package com.victorious.sms.ui.screens

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * "Mark as unread" from the Inbox (roadmap 10b, like Google Messages, Signal and Beeper). The mark keeps a chat shown as
 * unread until it is opened or marked read. It never changes the phone's SMS store or an email server; for Matrix rooms the
 * room's own unread flag is set as well (`Room.setUnreadFlag`), which other Matrix apps of the account may show. Kept on
 * this phone only (SharedPreferences: inbox keys and the time of the mark, no names or text). The rules are pure Kotlin so
 * they are unit-tested on the JVM.
 */
object MarkedUnread {
    const val MAX = 500
    private const val PREFS = "marked_unread"
    private const val PREFIX = "unread:"

    private val _revisions = MutableStateFlow(0)
    /** Bumped after every change, so the Inbox reloads. */
    val revisions: StateFlow<Int> = _revisions

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Inbox key to the time it was marked unread. */
    fun all(ctx: Context): Map<String, Long> = prefs(ctx).all.mapNotNull { (k, v) ->
        if (k.startsWith(PREFIX) && v is Long) k.removePrefix(PREFIX) to v else null
    }.toMap()

    fun mark(ctx: Context, key: String, nowMs: Long = System.currentTimeMillis()) {
        require(key.isNotBlank() && !key.startsWith("bot:")) { "This chat cannot be marked unread." }
        val edit = prefs(ctx).edit().putLong(PREFIX + key, nowMs)
        overflow(all(ctx) + (key to nowMs)).forEach { edit.remove(PREFIX + it) }
        edit.apply()
        _revisions.value++
    }

    /** Drops the mark, for example when the chat is opened. Does nothing (and bumps nothing) when there is none. */
    fun clear(ctx: Context, key: String) {
        val p = prefs(ctx)
        if (!p.contains(PREFIX + key)) return
        p.edit().remove(PREFIX + key).apply()
        _revisions.value++
    }

    /** A chat shows as unread when its own source says so or when it carries a mark. */
    fun shownUnread(sourceUnread: Boolean, marks: Map<String, Long>, key: String): Boolean = sourceUnread || key in marks

    enum class Action(val label: String) { MARK_READ("Mark as read"), MARK_UNREAD("Mark as unread") }

    /**
     * What the long-press offers. A marked chat can always be marked read (the mark goes). A chat its source calls unread can
     * be marked read only where VictorSMS can clear that state ([canClearSource]: SMS threads and Matrix rooms); otherwise
     * nothing is offered, since the dot would stay. A read chat can be marked unread.
     */
    fun action(sourceUnread: Boolean, marked: Boolean, canClearSource: Boolean): Action? = when {
        marked -> Action.MARK_READ
        sourceUnread -> if (canClearSource) Action.MARK_READ else null
        else -> Action.MARK_UNREAD
    }

    /** Keys to forget so at most [MAX] stay: the oldest marks go first. */
    fun overflow(marks: Map<String, Long>): List<String> =
        if (marks.size <= MAX) emptyList()
        else marks.entries.sortedWith(compareBy({ it.value }, { it.key })).take(marks.size - MAX).map { it.key }
}
