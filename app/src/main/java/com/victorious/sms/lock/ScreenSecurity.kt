package com.victorious.sms.lock

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.os.Bundle
import android.view.WindowManager

/** Pure rule for the window flag, unit-tested on the JVM. */
object ScreenSecurityRules {
    const val FLAG_SECURE = WindowManager.LayoutParams.FLAG_SECURE

    /** The window flags with FLAG_SECURE set when [on], cleared otherwise; every other flag is kept. */
    fun flags(current: Int, on: Boolean): Int = if (on) current or FLAG_SECURE else current and FLAG_SECURE.inv()
}

/**
 * Screen security (Signal's setting of the same name, roadmap 9b). Off by default. On: every VictorSMS window is marked
 * secure, so screenshots and screen recordings come out black and Recents shows a blank card. Dialogs inherit it.
 */
object ScreenSecurity {
    private const val PREFS = "screen_security"
    private const val KEY_ON = "enabled"

    fun enabled(ctx: Context): Boolean = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ON, false)

    fun setEnabled(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ON, on).apply()
        activityOf(ctx)?.let { apply(it, on) }
    }

    fun apply(activity: Activity, on: Boolean = enabled(activity)) {
        val w = activity.window ?: return
        val now = w.attributes.flags
        val want = ScreenSecurityRules.flags(now, on)
        if (want != now) w.setFlags(want and ScreenSecurityRules.FLAG_SECURE, ScreenSecurityRules.FLAG_SECURE)
    }

    private fun activityOf(ctx: Context): Activity? {
        var c: Context? = ctx
        while (c is ContextWrapper) { if (c is Activity) return c; c = c.baseContext }
        return null
    }

    /** Registered once in [com.victorious.sms.VictorApp]: covers every activity, including the dialer and approval screens. */
    val callbacks = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = apply(activity)
        override fun onActivityResumed(activity: Activity) = apply(activity)
        override fun onActivityStarted(activity: Activity) {}
        override fun onActivityPaused(activity: Activity) {}
        override fun onActivityStopped(activity: Activity) {}
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
        override fun onActivityDestroyed(activity: Activity) {}
    }
}
