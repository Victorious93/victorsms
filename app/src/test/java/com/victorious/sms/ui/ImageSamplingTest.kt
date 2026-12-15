package com.victorious.sms.ui

import com.victorious.sms.ui.screens.ImageSampling
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Limits for images shown in Matrix chats (plain JVM; no image is decoded here). */
class ImageSamplingTest {
    @Test fun smallImagesAreNotScaled() {
        assertEquals(1, ImageSampling.inSampleSize(400, 300, 800))
        assertEquals(1, ImageSampling.inSampleSize(800, 800, 800))
    }

    @Test fun largeImagesAreSampledByPowersOfTwo() {
        assertEquals(2, ImageSampling.inSampleSize(1600, 900, 800))
        assertEquals("4000 / 4 is still over 800", 8, ImageSampling.inSampleSize(3000, 4000, 800))
        assertEquals(2, ImageSampling.inSampleSize(4000, 3000, 2048))
    }

    @Test fun nonsenseOrHugeDimensionsAreRefused() {
        assertEquals(0, ImageSampling.inSampleSize(0, 100, 800))
        assertEquals(0, ImageSampling.inSampleSize(-1, -1, 800))
        assertEquals(0, ImageSampling.inSampleSize(100_000, 100_000, 800))
        assertEquals(0, ImageSampling.inSampleSize(100, 100, 0))
    }

    @Test fun downloadsAreCappedByStatedAndActualSize() {
        assertTrue(ImageSampling.fullDownloadAllowed(null))
        assertTrue(ImageSampling.fullDownloadAllowed(5_000_000))
        assertFalse(ImageSampling.fullDownloadAllowed(ImageSampling.MAX_DOWNLOAD_BYTES + 1))
        assertFalse(ImageSampling.fullDownloadAllowed(-5))
        assertFalse("a file that turns out larger than stated is dropped",
            ImageSampling.fullDownloadAllowed(1_000, (ImageSampling.MAX_DOWNLOAD_BYTES + 1).toInt()))
    }
}
