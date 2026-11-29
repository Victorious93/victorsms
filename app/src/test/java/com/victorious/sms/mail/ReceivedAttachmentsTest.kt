package com.victorious.sms.mail

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.victorious.mail.AttachmentData
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReceivedAttachmentsTest {
    @Test fun shareUsesOneReadOnlyContentUriAndPreservesBytes() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val item = AttachmentData("../photo.jpg", "image/jpeg", byteArrayOf(1, 2, 3))
        val root = File(ctx.cacheDir, "received_attachment_shares")
        root.deleteRecursively()
        try {
            val intent = ReceivedAttachments.share(ctx, item)
            assertEquals(Intent.ACTION_SEND, intent.action)
            assertEquals("image/jpeg", intent.type)
            assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.flags)
            val uri = intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)!!
            assertEquals("content", uri.scheme)
            assertEquals(ctx.packageName + ".files", uri.authority)
            assertEquals(uri, intent.clipData!!.getItemAt(0).uri)
            assertEquals(1, intent.clipData!!.itemCount)
            val file = root.walkTopDown().single { it.isFile }
            assertEquals("..photo.jpg", file.name)
            assertArrayEquals(item.bytes, file.readBytes())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun malformedMimeFallsBackAndRawDestinationIsRefused() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val item = AttachmentData("x", "image/jpeg\ninvalid", byteArrayOf(1))
        assertEquals("application/octet-stream", ReceivedAttachments.mime(item))
        assertTrue(runCatching { ReceivedAttachments.save(ctx, item, Uri.parse("file:///tmp/x")) }.isFailure)
    }
}
