package com.victorious.sms.sms

import android.app.Activity
import android.app.NotificationManager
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/** A failed MMS download is reported once, generically, and never silently dropped (provider audit gap 1). JVM/Robolectric only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MmsDownloadFailureTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val id = "0123456789abcdef0123456789abcdef"
    private val max = MmsRetrieve.MAX_PDU_BYTES

    @After fun clean() {
        MmsDownloader.dir(ctx).deleteRecursively()
        File(ctx.cacheDir, "mms-dl").deleteRecursively()
        // FileProvider caches its path strategy per authority for the whole JVM. finish() asks it for a URI, so drop the
        // entry bound to this test's temporary directory or a later test using the same authority would see a stale root.
        runCatching {
            val cache = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache")
            cache.isAccessible = true
            (cache.get(null) as MutableMap<*, *>).clear()
        }
    }

    private fun stage(bytes: ByteArray): File = MmsDownloader.downloadFile(ctx, id).also {
        it.parentFile!!.mkdirs()
        it.writeBytes(bytes)
    }

    @Test fun classifyCoversEveryResult() {
        assertNull(MmsDownloadFailure.classify(Activity.RESULT_OK, 1, max))
        assertNull(MmsDownloadFailure.classify(Activity.RESULT_OK, max.toLong(), max))
        assertEquals(MmsDownloadFailure.NOTHING_RECEIVED, MmsDownloadFailure.classify(Activity.RESULT_OK, 0, max))
        assertEquals(MmsDownloadFailure.TOO_LARGE, MmsDownloadFailure.classify(Activity.RESULT_OK, max + 1L, max))
        // Any non-OK result is a failure, whatever the platform's code (1 = unspecified, 4 = HTTP, 8 = no data network, ...).
        for (code in listOf(Activity.RESULT_CANCELED, 1, 2, 4, 5, 6, 8, 99)) {
            assertEquals(code.toString(), MmsDownloadFailure.CARRIER_ERROR, MmsDownloadFailure.classify(code, 500, max))
        }
    }

    @Test fun aFailedResultIsReportedAndTheStagedFileRemoved() {
        val src = stage(ByteArray(10) { 1 })
        val seen = mutableListOf<MmsDownloadFailure>()
        MmsDownloader.finish(ctx, id, 4, null) { seen += it }
        assertEquals(listOf(MmsDownloadFailure.CARRIER_ERROR), seen)
        assertFalse(src.exists())
        assertTrue("no recovery copy for a download that never produced a PDU", MmsDownloader.dir(ctx).listFiles().orEmpty().none { it.name.endsWith(".pdu") })
    }

    @Test fun anEmptyDownloadIsReportedAndRemoved() {
        val src = stage(ByteArray(0))
        val seen = mutableListOf<MmsDownloadFailure>()
        MmsDownloader.finish(ctx, id, Activity.RESULT_OK, null) { seen += it }
        assertEquals(listOf(MmsDownloadFailure.NOTHING_RECEIVED), seen)
        assertFalse(src.exists())
    }

    @Test fun aMissingStagedFileIsAlsoReported() {
        val seen = mutableListOf<MmsDownloadFailure>()
        MmsDownloader.finish(ctx, id, Activity.RESULT_OK, null) { seen += it }
        assertEquals(listOf(MmsDownloadFailure.NOTHING_RECEIVED), seen)
    }

    @Test fun anOversizedDownloadIsReportedAndRemovedInsteadOfLeftBehind() {
        val src = stage(ByteArray(max + 1))
        val seen = mutableListOf<MmsDownloadFailure>()
        MmsDownloader.finish(ctx, id, Activity.RESULT_OK, null) { seen += it }
        assertEquals(listOf(MmsDownloadFailure.TOO_LARGE), seen)
        assertFalse(src.exists())
    }

    @Test fun aDownloadedPduIsNotReportedAsAFailure() {
        // Undecodable bytes are kept as a recovery copy by the existing ingest path; that is not a download failure.
        val src = stage(byteArrayOf(1, 2, 3))
        val seen = mutableListOf<MmsDownloadFailure>()
        MmsDownloader.finish(ctx, id, Activity.RESULT_OK, null) { seen += it }
        assertTrue(seen.isEmpty())
        assertFalse(src.exists())
        assertEquals(listOf("$id.pdu"), MmsDownloader.dir(ctx).listFiles().orEmpty().filter { it.name.endsWith(".pdu") }.map { it.name })
    }

    @Test fun aThrowingReporterNeverCrashesTheReceiverPath() {
        val src = stage(ByteArray(10) { 1 })
        MmsDownloader.finish(ctx, id, 4, null) { throw IllegalStateException("boom") }
        assertFalse(src.exists())
    }

    @Test fun theNoticeIsGenericAndNamesNoSenderLinkOrContent() {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        shadowOf(nm).setNotificationsEnabled(true)
        for (failure in MmsDownloadFailure.entries) {
            IncomingSmsNotifications.postMmsDownloadFailed(ctx, failure)
        }
        // One notice, replaced by each newer failure, never stacked.
        val posted = shadowOf(nm).allNotifications
        assertEquals(1, posted.size)
        val n = posted.single()
        val text = listOf(
            n.extras.getCharSequence(android.app.Notification.EXTRA_TITLE),
            n.extras.getCharSequence(android.app.Notification.EXTRA_TEXT),
            n.extras.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT),
        ).joinToString(" ")
        assertTrue(text.contains("could not be downloaded"))
        assertFalse(Regex("[0-9]{5,}|https?://|@").containsMatchIn(text))
        assertNull("no tap target that could carry a sender or link", n.contentIntent)
        assertEquals("a public version without the reason", ctx.getString(com.victorious.sms.R.string.mms_download_failed_title),
            n.publicVersion?.extras?.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString())
    }

    @Test fun noNoticeWhenNotificationsAreOff() {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        shadowOf(nm).setNotificationsEnabled(false)
        IncomingSmsNotifications.postMmsDownloadFailed(ctx, MmsDownloadFailure.CARRIER_ERROR)
        assertTrue(shadowOf(nm).allNotifications.isEmpty())
    }
}
