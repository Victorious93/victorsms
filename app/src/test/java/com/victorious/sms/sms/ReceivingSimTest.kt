package com.victorious.sms.sms

import android.content.Context
import android.content.Intent
import android.telephony.SubscriptionManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 34])
class ReceivingSimTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()

    @Test fun readsThePlatformExtraThenTheLegacyOne() {
        assertEquals(3, receivingSubscription(Intent().putExtra(SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX, 3).putExtra("subscription", 9)))
        assertEquals(9, receivingSubscription(Intent().putExtra("subscription", 9)))
        assertEquals(0, receivingSubscription(Intent().putExtra("subscription", 0)))
    }

    @Test fun anIntentThatNamesNoUsableSimGivesNull() {
        assertNull(receivingSubscription(Intent()))
        assertNull(receivingSubscription(Intent().putExtra("subscription", -1)))
        assertNull(receivingSubscription(Intent().putExtra("subscription", Int.MAX_VALUE)))
        assertNull(receivingSubscription(Intent().putExtra("subscription", "2")))
    }

    @Test fun theDownloadUsesTheReceivingSimsManager() {
        assertEquals(4, MmsDownloader.managerFor(ctx, 4)!!.subscriptionId)
        assertNotNull(MmsDownloader.managerFor(ctx, null))
    }
}
