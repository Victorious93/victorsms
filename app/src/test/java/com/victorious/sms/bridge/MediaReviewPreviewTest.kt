package com.victorious.sms.bridge

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaReviewPreviewTest {
    @Test fun imageBoundsRejectOversizedAndInvalidDimensions() {
        assertNull(MediaReviewPreview.sampleSize(0, 100))
        assertNull(MediaReviewPreview.sampleSize(100_000, 100_000))
        assertNull(MediaReviewPreview.sampleSize(Int.MAX_VALUE, Int.MAX_VALUE))
        assertEquals(1, MediaReviewPreview.sampleSize(800, 600))
        assertEquals(4, MediaReviewPreview.sampleSize(4096, 2048))
        assertEquals(8, MediaReviewPreview.sampleSize(4097, 2048))
        assertNull(MediaReviewPreview.image(byteArrayOf(1, 2, 3)))
        assertNull(MediaReviewPreview.image(ByteArray(DraftHandoff.MAX_INLINE_MEDIA + 1)))
    }

    @Test fun audioSourceOnlyReadsWithinStoredBytes() {
        val source = MediaReviewPreview.AudioBytes(byteArrayOf(1, 2, 3, 4))
        val buffer = ByteArray(6)
        assertEquals(4L, source.getSize())
        assertEquals(2, source.readAt(2, buffer, 1, 4))
        assertArrayEquals(byteArrayOf(0, 3, 4, 0, 0, 0), buffer)
        assertEquals(-1, source.readAt(4, buffer, 0, 1))
        assertEquals(-1, source.readAt(Long.MAX_VALUE, buffer, 0, 1))
        assertEquals(0, source.readAt(0, buffer, 0, 0))
        assertTrue(runCatching { source.readAt(-1, buffer, 0, 1) }.isFailure)
        assertTrue(runCatching { source.readAt(0, buffer, 5, 2) }.isFailure)
        assertTrue(runCatching { MediaReviewPreview.AudioBytes(ByteArray(DraftHandoff.MAX_INLINE_MEDIA + 1)) }.isFailure)
        source.close()
    }
}
