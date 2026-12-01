package com.victorious.sms.mail

import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AttachmentInputTest {
    @Test fun exactLimitIsAcceptedAndOversizeIsRejected() {
        val bytes = ByteArray(8193) { (it % 251).toByte() }
        assertArrayEquals(bytes, AttachmentInput.readBounded(ByteArrayInputStream(bytes), bytes.size))
        assertTrue(runCatching { AttachmentInput.readBounded(ByteArrayInputStream(bytes), bytes.size - 1) }.exceptionOrNull() is IOException)
        assertArrayEquals(byteArrayOf(), AttachmentInput.readBounded(ByteArrayInputStream(byteArrayOf()), 0))
    }

    @Test fun onlyMediaSendIntentsEnterTheMediaFlow() {
        assertTrue(AttachmentInput.isMediaShare(Intent(Intent.ACTION_SEND).setType("image/jpeg")))
        assertTrue(AttachmentInput.isMediaShare(Intent(Intent.ACTION_SEND_MULTIPLE).setType("audio/*")))
        assertFalse(AttachmentInput.isMediaShare(Intent(Intent.ACTION_SEND).setType("text/plain")))
        assertFalse(AttachmentInput.isMediaShare(Intent(Intent.ACTION_VIEW).setType("image/png")))
    }

    @Test fun sharedContentUrisAreDeduplicatedAndFilePathsAreRejected() {
        val item = Uri.parse("content://files.example/1")
        val share = Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/*")
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(item, item))
        assertEquals(listOf(item), AttachmentInput.sharedUris(share))
        share.putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(item, Uri.parse("file:///private/photo.jpg")))
        assertTrue(AttachmentInput.sharedUris(share).isEmpty())
        share.putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList((1..9).map { Uri.parse("content://files.example/$it") }))
        assertTrue(AttachmentInput.sharedUris(share).isEmpty())
    }

    @Test fun missingGrantAndOwnAuthorityAreRejectedBeforeOpening() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        assertTrue(runCatching {
            AttachmentInput.load(ctx, listOf(Uri.parse("content://ungranted.example/1")), emptyList())
        }.isFailure)
        assertTrue(runCatching {
            AttachmentInput.load(ctx, listOf(Uri.parse("content://${ctx.packageName}.files/1")), emptyList())
        }.isFailure)
    }

    @Test fun unsafeFilenameCharactersAreRemoved() {
        assertEquals("attachment", AttachmentInput.safeName(".."))
        assertEquals("ab.jpg", AttachmentInput.safeName("a/b.jpg"))
        assertEquals("ab.jpg", AttachmentInput.safeName("a\nb.jpg"))
        assertEquals(180, AttachmentInput.safeName("x".repeat(200)).length)
        val wide = AttachmentInput.safeName("日本語".repeat(50) + ".pdf")
        assertTrue(wide.toByteArray(Charsets.UTF_8).size <= AttachmentInput.MAX_NAME_BYTES)
        assertTrue(wide.endsWith(".pdf") && wide.startsWith("日本語"))
        val emoji = AttachmentInput.safeName("👍".repeat(170))
        assertTrue(emoji.toByteArray(Charsets.UTF_8).size <= AttachmentInput.MAX_NAME_BYTES)
        assertEquals(emoji, String(emoji.toByteArray(Charsets.UTF_8), Charsets.UTF_8)) // no split surrogate pair
    }
}
