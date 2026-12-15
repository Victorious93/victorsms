package com.victorious.sms.ui

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.victorious.sms.ui.screens.Onboarding
import com.victorious.sms.ui.screens.WelcomeScreen
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** First-run welcome (Robolectric, not a device): leads with the second number and spam blocking; Matrix is optional. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class WelcomeScreenTest {
    @get:Rule val rule = createComposeRule()
    private val ctx = ApplicationProvider.getApplicationContext<Context>()

    @After fun clean() { ctx.getSharedPreferences("onboarding", Context.MODE_PRIVATE).edit().clear().commit() }

    @Test fun eachStepOpensItsScreenAndFinishingIsRemembered() {
        val opened = mutableListOf<String>()
        var done = false
        rule.setContent {
            WelcomeScreen(
                onSpamBlocking = { opened += "blocking" }, onSecondNumber = { opened += "twilio" },
                onEmail = { opened += "mail" }, onMatrix = { opened += "matrix" }, onHelp = { opened += "help" },
                onDone = { done = true },
            )
        }
        rule.onNodeWithText("A second number you own").assertExists()
        rule.onNodeWithText("Block spam calls and texts").assertExists()
        rule.onNodeWithText("Set up blocking").performScrollTo().performClick()
        rule.onNodeWithText("Set up a second number").performScrollTo().performClick()
        rule.onNodeWithText("Add email").performScrollTo().performClick()
        rule.onNodeWithText("Sign in to Matrix").performScrollTo().performClick()
        assertEquals(listOf("blocking", "twilio", "mail", "matrix"), opened)

        assertFalse(Onboarding.done(ctx))
        rule.onNodeWithText("Go to my inbox").performScrollTo().performClick()
        assertTrue(done)
        assertTrue(Onboarding.done(ctx))
    }
}
