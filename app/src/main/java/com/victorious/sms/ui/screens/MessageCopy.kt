package com.victorious.sms.ui.screens

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle

/**
 * Copy one text to the clipboard (roadmap 10f, like Signal and Google Messages). [prepare] is pure and JVM-tested.
 * The copy is owner-tapped, goes only to the phone's clipboard and is marked sensitive on Android 13 and later so the
 * keyboard and the copy preview do not show it.
 */
object MessageCopy {
    /** Longest text copied. A single SMS or MMS text is far below this. */
    const val MAX_CHARS = 20_000

    /** The text to copy, trimmed and capped, or null when there is nothing but blanks. */
    fun prepare(text: String?): String? {
        val t = text?.trim().orEmpty()
        if (t.isEmpty()) return null
        return if (t.length > MAX_CHARS) t.substring(0, MAX_CHARS) else t
    }

    /** Copies [text] and returns true; false when there was nothing to copy or the clipboard was not available. */
    fun copy(context: Context, text: String?): Boolean {
        val t = prepare(text) ?: return false
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
        val clip = ClipData.newPlainText("Message", t)
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        }
        return runCatching { cm.setPrimaryClip(clip) }.isSuccess
    }
}
