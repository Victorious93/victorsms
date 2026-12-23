package com.victorious.sms.lock

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.core.content.ContextCompat

/**
 * App lock with the phone's own screen lock: fingerprint, face, PIN, pattern or password, whatever the phone uses
 * (roadmap 9a). VictorSMS never sees or stores any of them; the system checks and only says yes or no. State is kept
 * in memory, so a fresh start of the app is always locked while the setting is on.
 */
object AppLock {
    private const val PREFS = "app_lock"
    private const val KEY_ON = "enabled"
    private const val KEY_MINUTES = "timeout_minutes"

    @Volatile private var unlocked = false
    @Volatile private var backgroundedAt: Long? = null
    /** True while the system's unlock screen is up; it hides VictorSMS, which must not count as leaving. */
    @Volatile var prompting = false
        private set

    fun enabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_ON, false)
    fun timeoutMinutes(ctx: Context): Int = AppLockRules.timeoutOrDefault(prefs(ctx).getInt(KEY_MINUTES, AppLockRules.DEFAULT_TIMEOUT_MINUTES))

    /** Turning the lock on counts as unlocked for this session: the owner is using the app right now. */
    fun setEnabled(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_ON, on).apply()
        if (on) { unlocked = true; backgroundedAt = null }
    }

    fun setTimeoutMinutes(ctx: Context, minutes: Int) {
        prefs(ctx).edit().putInt(KEY_MINUTES, AppLockRules.timeoutOrDefault(minutes)).apply()
    }

    /** The phone has a screen lock to check against. Without one the setting cannot be turned on. */
    fun available(ctx: Context): Boolean = ctx.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    fun needsUnlock(ctx: Context): Boolean {
        val on = enabled(ctx) && available(ctx)
        val lock = AppLockRules.shouldLock(on, unlocked, backgroundedAt, SystemClock.elapsedRealtime(), timeoutMinutes(ctx))
        if (lock) unlocked = false
        return lock
    }

    /** Called when the main screen goes out of sight. */
    fun onHidden() { if (!prompting && unlocked) backgroundedAt = SystemClock.elapsedRealtime() }

    /** Called when the main screen is back and was not locked. */
    fun onShown() { if (unlocked) backgroundedAt = null }

    private fun markUnlocked() { unlocked = true; backgroundedAt = null; prompting = false }

    /**
     * Shows the system's unlock. On Android 10 and later this is the system prompt (biometric, or PIN/pattern/password);
     * on 8 and 9 it is the phone's "confirm your screen lock" screen, started through [legacyLauncher].
     */
    fun prompt(activity: Activity, legacyLauncher: (Intent) -> Unit, onResult: (Boolean) -> Unit) {
        if (prompting) return
        prompting = true
        val title = "Unlock VictorSMS"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val builder = BiometricPrompt.Builder(activity).setTitle(title).setSubtitle("Use your phone's screen lock")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                builder.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            } else {
                @Suppress("DEPRECATION") builder.setDeviceCredentialAllowed(true)
            }
            val callback = object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { markUnlocked(); onResult(true) }
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) { prompting = false; onResult(false) }
            }
            runCatching { builder.build().authenticate(CancellationSignal(), ContextCompat.getMainExecutor(activity), callback) }
                .onFailure { prompting = false; onResult(false) }
        } else {
            val km = activity.getSystemService(KeyguardManager::class.java)
            @Suppress("DEPRECATION")
            val intent = km?.createConfirmDeviceCredentialIntent(title, "Use your phone's screen lock")
            if (intent == null) { prompting = false; onResult(false); return }
            runCatching { legacyLauncher(intent) }.onFailure { prompting = false; onResult(false) }
        }
    }

    /** Result of the Android 8/9 confirm screen. */
    fun onLegacyResult(ok: Boolean) { if (ok) markUnlocked() else prompting = false }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
