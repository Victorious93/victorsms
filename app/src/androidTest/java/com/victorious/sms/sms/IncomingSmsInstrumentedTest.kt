package com.victorious.sms.sms

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** Runs on a device/emulator: notification targets that are not ours, or malformed, never resolve to a message. */
@RunWith(AndroidJUnit4::class)
class IncomingSmsInstrumentedTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Test fun foreignOrMalformedTargetsNeverResolve() {
        assertNull(IncomingSmsNotifications.resolveTarget(ctx, null))
        assertNull(IncomingSmsNotifications.resolveTarget(ctx, Uri.parse("https://example.com/1")))
        assertNull(IncomingSmsNotifications.resolveTarget(ctx, Uri.parse("victorsms://other/1")))
        assertNull(IncomingSmsNotifications.resolveTarget(ctx, Uri.parse("victorsms://incoming-sms/notanumber")))
    }
}
