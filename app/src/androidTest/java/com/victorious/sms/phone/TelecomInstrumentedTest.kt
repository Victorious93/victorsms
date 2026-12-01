package com.victorious.sms.phone

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.telecom.PhoneAccount
import android.telecom.TelecomManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Runs on a device/emulator: the SIP ConnectionService is declared correctly and its PhoneAccount registers with Telecom. */
@RunWith(AndroidJUnit4::class)
class TelecomInstrumentedTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Test fun sipConnectionServiceIsProtectedByTelecomPermission() {
        val info = ctx.packageManager.getServiceInfo(ComponentName(ctx, SipConnectionService::class.java), 0)
        assertEquals(android.Manifest.permission.BIND_TELECOM_CONNECTION_SERVICE, info.permission)
    }

    @Test fun sipPhoneAccountRegisters() {
        val pm = ctx.packageManager
        assumeTrue("device has no Telecom", pm.hasSystemFeature(PackageManager.FEATURE_TELECOM) || pm.hasSystemFeature(PackageManager.FEATURE_TELEPHONY))
        SipConnectionService.register(ctx)
        val telecom = ctx.getSystemService(TelecomManager::class.java)
        // getPhoneAccount needs READ_PHONE_NUMBERS; borrow it from the shell for this read only (the app is not granted it).
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        ui.adoptShellPermissionIdentity(android.Manifest.permission.READ_PHONE_NUMBERS, android.Manifest.permission.READ_PHONE_STATE)
        val acct = try { telecom.getPhoneAccount(SipConnectionService.handle(ctx)) } finally { ui.dropShellPermissionIdentity() }
        assertNotNull("PhoneAccount not registered", acct)
        assertTrue(acct!!.hasCapabilities(PhoneAccount.CAPABILITY_CALL_PROVIDER))
        assertTrue(acct.supportsUriScheme(PhoneAccount.SCHEME_SIP))
    }
}
