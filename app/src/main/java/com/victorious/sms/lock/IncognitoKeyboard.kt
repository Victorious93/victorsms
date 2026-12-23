package com.victorious.sms.lock

import android.content.Context
import android.view.inputmethod.EditorInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.PlatformTextInputMethodRequest

/** Pure rule for the keyboard flag, unit-tested on the JVM. */
object IncognitoKeyboardRules {
    const val FLAG = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING

    /** The text box's IME options with the "don't learn" flag added when [on]; untouched otherwise. */
    fun imeOptions(current: Int, on: Boolean): Int = if (on) current or FLAG else current
}

/**
 * Incognito keyboard (Signal's setting of the same name, roadmap 9c). Off by default. On: every VictorSMS text box asks
 * the keyboard not to learn from or remember what is typed. Keyboards decide whether to honour the request; VictorSMS
 * cannot check. Reply boxes inside notifications are drawn by the system and are not covered.
 */
object IncognitoKeyboard {
    private const val PREFS = "incognito_keyboard"
    private const val KEY_ON = "enabled"
    @Volatile private var state: MutableState<Boolean>? = null

    @Synchronized
    private fun stateFor(ctx: Context): MutableState<Boolean> =
        state ?: mutableStateOf(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ON, false)).also { state = it }

    fun enabled(ctx: Context): Boolean = stateFor(ctx).value

    fun setEnabled(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ON, on).apply()
        stateFor(ctx).value = on
    }

    /** Wraps VictorSMS's theme, so every Compose screen's text boxes get the flag while the setting is on. */
    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    fun Scope(content: @Composable () -> Unit) {
        val on by stateFor(LocalContext.current.applicationContext)
        if (!on) { content(); return }
        InterceptPlatformTextInput(
            interceptor = { request, nextHandler ->
                val wrapped = PlatformTextInputMethodRequest { outAttributes ->
                    request.createInputConnection(outAttributes).also {
                        outAttributes.imeOptions = IncognitoKeyboardRules.imeOptions(outAttributes.imeOptions, on = true)
                    }
                }
                nextHandler.startInputMethod(wrapped)
            },
            content = content,
        )
    }
}
