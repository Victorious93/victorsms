package com.victorious.sms.assist

import android.content.Context

/**
 * Local-only mode (Private AI drafts P1). Opt-in, off by default. While it is on, every outbound PC AI request is refused
 * before any connection is opened: Draft reply, Shadow Mode, the summarizer, translation, the model list, search by meaning,
 * voice notes and the PC node check. The switch is kept in its own preferences file, like Screen security and App lock, and is
 * not part of config export or import, so a remote config import cannot turn it off.
 */
object LocalOnlyMode {
    private const val PREFS = "local_only_mode"
    private const val KEY_ON = "enabled"

    const val MESSAGE = "Local-only mode is on. Turn it off in Settings to contact your PC, or draft manually."

    fun enabled(ctx: Context): Boolean =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ON, false)

    fun setEnabled(ctx: Context, on: Boolean) {
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ON, on).apply()
    }

    /** Throws [LocalOnlyException] when local-only mode is on. Call right before opening a connection. */
    fun check(ctx: Context) {
        if (enabled(ctx)) throw LocalOnlyException()
    }
}

class LocalOnlyException : IllegalStateException(LocalOnlyMode.MESSAGE)
