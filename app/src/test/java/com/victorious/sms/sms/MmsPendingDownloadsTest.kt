package com.victorious.sms.sms

import android.app.Activity
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Failed MMS downloads are kept for an owner-tapped retry (provider audit gap 1). JVM/Robolectric only, no carrier. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MmsPendingDownloadsTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val dir = File(ctx.cacheDir, "pending-test").also { it.mkdirs() }
    private val file = File(dir, "pending.json")
    private var clock = 1_000_000L
    private val store = MmsPendingDownloads(file) { clock }
    private val n = MmsNotification("T123", "https://mmsc.example/abc")
    private val a = "0123456789abcdef0123456789abcdef"
    private val b = "fedcba9876543210fedcba9876543210"

    @After fun clean() {
        dir.deleteRecursively()
        File(ctx.cacheDir, "mms-dl").deleteRecursively()
        MmsDownloader.dir(ctx).deleteRecursively()
        runCatching {
            val cache = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache")
            cache.isAccessible = true
            (cache.get(null) as MutableMap<*, *>).clear()
        }
    }

    @Test fun aRunningDownloadIsNotListedUntilItFailsOrGoesUnanswered() {
        store.begin(n, 2, a)
        assertTrue(store.failedDownloads().isEmpty())
        clock += MmsPendingDownloads.NO_ANSWER_MS + 1
        val row = store.failedDownloads().single()
        assertTrue(row.noAnswer(clock))
        assertEquals(2, row.subscriptionId)
    }

    @Test fun aCarrierErrorIsKeptAndASuccessRemovesIt() {
        store.begin(n, null, a)
        store.failed(a, MmsDownloadFailure.CARRIER_ERROR)
        assertEquals(MmsDownloadFailure.CARRIER_ERROR, store.failedDownloads().single().failure)
        store.succeeded(a)
        assertTrue(store.failedDownloads().isEmpty())
        assertNull(store.get(a))
    }

    @Test fun failuresARetryCannotFixAreDropped() {
        for (failure in listOf(MmsDownloadFailure.TOO_LARGE, MmsDownloadFailure.NOT_SAVED)) {
            store.begin(n, null, a)
            store.failed(a, failure)
            assertNull(failure.name, store.get(a))
        }
    }

    @Test fun aRetryReplacesTheOldEntryAndKeepsWhenItFirstArrived() {
        store.begin(n, 3, a)
        store.failed(a, MmsDownloadFailure.NOTHING_RECEIVED)
        val first = clock
        clock += 60_000
        val again = store.begin(n, null, b)
        assertNull(store.get(a))
        assertEquals(first, again.firstSeen)
        assertEquals(2, again.attempts)
        assertEquals("the SIM that received it is kept", 3, again.subscriptionId)
        assertTrue("running again, so not listed", store.failedDownloads().isEmpty())
    }

    @Test fun entriesExpireAfterSevenDaysAndAreCapped() {
        store.begin(n, null, a)
        store.failed(a, MmsDownloadFailure.CARRIER_ERROR)
        clock += MmsPendingDownloads.KEEP_MS + 1
        assertTrue(store.failedDownloads().isEmpty())
        repeat(MmsPendingDownloads.MAX_ENTRIES + 5) { i ->
            clock += 1
            val id = "%032x".format(i + 1)
            store.begin(MmsNotification("T$i", "https://mmsc.example/$i"), null, id)
            store.failed(id, MmsDownloadFailure.CARRIER_ERROR)
        }
        val kept = store.failedDownloads()
        assertEquals(MmsPendingDownloads.MAX_ENTRIES, kept.size)
        assertEquals("newest first", "T${MmsPendingDownloads.MAX_ENTRIES + 4}", kept.first().transactionId)
    }

    @Test fun aDamagedFileIsTreatedAsEmpty() {
        file.writeText("{not json")
        assertTrue(store.failedDownloads().isEmpty())
        store.begin(n, null, a)
        assertEquals(a, store.get(a)?.id)
    }

    @Test fun finishRecordsTheOutcomeInTheStore() {
        store.begin(n, null, a)
        MmsDownloader.finish(ctx, a, 4, null, store) { }
        assertEquals(MmsDownloadFailure.CARRIER_ERROR, store.get(a)?.failure)

        store.begin(n, null, b)
        MmsDownloader.downloadFile(ctx, b).also { it.parentFile!!.mkdirs(); it.writeBytes(byteArrayOf(1, 2, 3)) }
        MmsDownloader.finish(ctx, b, Activity.RESULT_OK, null, store) { }
        assertNull("a downloaded PDU (kept as a recovery copy here) leaves nothing to retry", store.get(b))
    }

    @Test fun theStoreHoldsNoSenderOrContentAndTheNoticeOffersTryAgain() {
        store.begin(n, null, a)
        store.failed(a, MmsDownloadFailure.CARRIER_ERROR)
        val text = file.readText()
        assertFalse(text.contains("from", ignoreCase = true))
        assertTrue(ctx.getString(com.victorious.sms.R.string.mms_download_failed_carrier).contains("try again"))
        assertTrue(ctx.getString(com.victorious.sms.R.string.mms_download_failed_empty).contains("try again"))
    }
}
