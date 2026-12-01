package com.victorious.sms.storage

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.victorious.sms.fleet.SmsRemoteTriggerSettings
import com.victorious.sms.twilio.TwilioCredentials
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Runs on a device/emulator: the settings stores use EncryptedSharedPreferences with a real Keystore master key.
 * Checks round-trips, safe defaults, and that secrets never sit in plaintext in the prefs XML.
 * Only fake test values are used.
 */
@RunWith(AndroidJUnit4::class)
class EncryptedSettingsInstrumentedTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()

    private fun prefsFile(name: String) = File(ctx.applicationInfo.dataDir, "shared_prefs/$name.xml")

    @Before fun clean() {
        listOf("sms_remote_trigger", "twilio_credentials").forEach { ctx.deleteSharedPreferences(it) }
    }

    @Test fun remoteTriggerIsOffByDefaultAndCodeWordIsEncrypted() {
        val s = SmsRemoteTriggerSettings(ctx)
        assertFalse("remote trigger must default to OFF", s.enabled)
        assertFalse("empty code word never matches", s.matchesCodeWord("anything"))
        val secret = "TESTCODEWORD-" + System.nanoTime()
        s.codeWord = secret
        s.setWhitelist(setOf("+15550000001"))
        val again = SmsRemoteTriggerSettings(ctx)
        assertEquals(secret, again.codeWord)
        assertTrue(again.isWhitelisted("+15550000001"))
        assertFalse(again.enabled)
        waitForFile("sms_remote_trigger")
        val raw = prefsFile("sms_remote_trigger").readText()
        assertFalse("code word stored in plaintext", raw.contains(secret))
        assertFalse("whitelist stored in plaintext", raw.contains("5550000001"))
    }

    @Test fun twilioCredentialsRoundTripAndAreEncrypted() {
        val c = TwilioCredentials(ctx)
        val secret = "fake-secret-" + System.nanoTime()
        c.apiKeySecret = secret
        c.accountSid = "ACtest00000000000000000000000000"
        val again = TwilioCredentials(ctx)
        assertEquals(secret, again.apiKeySecret)
        assertEquals("ACtest00000000000000000000000000", again.accountSid)
        waitForFile("twilio_credentials")
        val raw = prefsFile("twilio_credentials").readText()
        assertFalse(raw.contains(secret))
        assertFalse(raw.contains("ACtest"))
    }

    /** apply() writes asynchronously; wait briefly for the XML to land. */
    private fun waitForFile(name: String) {
        val f = prefsFile(name)
        repeat(50) { if (f.exists() && f.length() > 0) return; Thread.sleep(100) }
    }
}
