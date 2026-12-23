package com.victorious.sms.lock

/**
 * When VictorSMS asks for the phone's own unlock (Signal's Screen lock, roadmap 9a). Pure Kotlin, unit-tested on the JVM.
 * Off by default. On: the app is locked when it starts and again after it has been out of sight for the chosen time.
 */
object AppLockRules {
    /** Choices offered in Settings, in minutes. There is no "immediately": picking a file or opening it in another app would lock it. */
    val TIMEOUT_MINUTES = listOf(1, 5, 30, 60)
    const val DEFAULT_TIMEOUT_MINUTES = 1

    fun timeoutOrDefault(minutes: Int): Int = if (minutes in TIMEOUT_MINUTES) minutes else DEFAULT_TIMEOUT_MINUTES

    /**
     * Whether to show the lock. [unlocked] is false until the owner unlocks after the app process starts; [backgroundedAt]
     * is when the app last went out of sight (a monotonic clock), null while it is on screen. A clock that went backwards
     * (a reboot keeps no process, but be safe) locks too.
     */
    fun shouldLock(enabled: Boolean, unlocked: Boolean, backgroundedAt: Long?, now: Long, timeoutMinutes: Int): Boolean {
        if (!enabled) return false
        if (!unlocked) return true
        if (backgroundedAt == null) return false
        if (now < backgroundedAt) return true
        return now - backgroundedAt >= timeoutOrDefault(timeoutMinutes) * 60_000L
    }

    /** "1 minute", "5 minutes", "1 hour". */
    fun label(minutes: Int): String = when {
        minutes == 60 -> "1 hour"
        minutes == 1 -> "1 minute"
        else -> "$minutes minutes"
    }
}
