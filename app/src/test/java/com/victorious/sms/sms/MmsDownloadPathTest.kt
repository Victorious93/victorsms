package com.victorious.sms.sms

import android.content.Context
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MmsDownloadPathTest {
    @Test fun generatedIdsCannotEscapeStagingDirectory() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val id = "0123456789abcdef0123456789abcdef"
        val file = MmsDownloader.downloadFile(ctx, id)
        assertEquals("mms-dl", file.parentFile!!.name)
        assertEquals("$id.dat", file.name)
        for (bad in listOf("", "..", "../voice_notes/x", "/tmp/x", "a".repeat(33), "G".repeat(32))) {
            assertFalse(MmsDownloader.validDownloadId(bad))
            assertTrue(runCatching { MmsDownloader.downloadFile(ctx, bad) }.isFailure)
        }
    }

    @Test fun fileProviderExposesTheMmsStagingFile() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val file = MmsDownloader.downloadFile(ctx, "a".repeat(32))
        file.parentFile!!.mkdirs()
        file.writeBytes(byteArrayOf(1))
        try {
            val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".mms-download", file)
            assertEquals("content", uri.scheme)
            assertEquals(ctx.packageName + ".mms-download", uri.authority)
            assertEquals("mms_download", uri.pathSegments.first())
        } finally {
            file.delete()
        }
    }
}
