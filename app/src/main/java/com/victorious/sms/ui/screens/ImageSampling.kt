package com.victorious.sms.ui.screens

/** Limits for showing images received in Matrix chats. Pure Kotlin, unit-tested on the JVM. */
object ImageSampling {
    /** Images larger than this are not downloaded in full; a server thumbnail is used or nothing is shown. */
    const val MAX_DOWNLOAD_BYTES = 20L * 1024 * 1024
    /** Decoded images are never larger than this many pixels, whatever the file claims. */
    const val MAX_SOURCE_PIXELS = 50_000_000L
    const val LIST_SIDE = 800
    const val FULL_SIDE = 2048

    /** Power-of-two sample size so the decoded image's longer side is at most [maxSide]; 0 refuses the image. */
    fun inSampleSize(width: Int, height: Int, maxSide: Int): Int {
        if (width <= 0 || height <= 0 || maxSide <= 0) return 0
        if (width.toLong() * height > MAX_SOURCE_PIXELS) return 0
        var sample = 1
        while (maxOf(width, height) / sample > maxSide) sample *= 2
        return sample
    }

    /** Whether to fetch the full file: allowed when its stated size is under the limit, or unknown. */
    fun fullDownloadAllowed(statedBytes: Long?, downloadedBytes: Int? = null): Boolean =
        (statedBytes == null || statedBytes in 0..MAX_DOWNLOAD_BYTES) &&
            (downloadedBytes == null || downloadedBytes <= MAX_DOWNLOAD_BYTES)
}
