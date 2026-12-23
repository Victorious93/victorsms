package com.victorious.sms.matrix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReceivedFilesTest {
    @Test fun downloadsStayUnderTheCap() {
        assertTrue(ReceivedFiles.downloadAllowed(null))
        assertTrue(ReceivedFiles.downloadAllowed(ReceivedFiles.MAX_BYTES))
        assertFalse(ReceivedFiles.downloadAllowed(ReceivedFiles.MAX_BYTES + 1))
        assertFalse(ReceivedFiles.downloadAllowed(-1))
        // The sender can understate the size; the real download is checked too.
        assertFalse(ReceivedFiles.downloadAllowed(10, (ReceivedFiles.MAX_BYTES + 1).toInt()))
        assertTrue(ReceivedFiles.downloadAllowed(null, 1024))
    }

    @Test fun namesCannotEscapeTheFolderOrHideThemselves() {
        assertEquals("report.pdf", ReceivedFiles.safeName("report.pdf"))
        assertEquals("_.._etc_passwd", ReceivedFiles.safeName("/../etc/passwd"))
        assertEquals("hidden", ReceivedFiles.safeName("...hidden"))
        assertEquals("a_b_c", ReceivedFiles.safeName("a\\b:c"))
        assertEquals("a_b", ReceivedFiles.safeName("a\nb"))
        assertEquals("file", ReceivedFiles.safeName("   "))
        assertEquals("file", ReceivedFiles.safeName(null))
        val long = ReceivedFiles.safeName("x".repeat(300) + ".pdf")
        assertEquals(120, long.length)
        assertTrue(long.endsWith(".pdf"))
    }

    @Test fun typeComesFromSenderWhenWellFormedElseFromExtension() {
        assertEquals("application/pdf", ReceivedFiles.safeMime("application/pdf", "x.bin"))
        assertEquals("application/pdf", ReceivedFiles.safeMime("APPLICATION/PDF ", "x"))
        assertEquals("image/jpeg", ReceivedFiles.safeMime(null, "photo.JPG"))
        assertEquals("image/jpeg", ReceivedFiles.safeMime("application/octet-stream", "photo.jpeg"))
        assertEquals("video/mp4", ReceivedFiles.safeMime("not a type", "clip.mp4"))
        assertEquals("application/octet-stream", ReceivedFiles.safeMime(null, "mystery"))
        assertEquals("application/octet-stream", ReceivedFiles.safeMime("a/b; x=\"y\"", "mystery"))
    }

    @Test fun webPagesAndSvgOpenAsPlainText() {
        assertEquals("text/plain", ReceivedFiles.safeMime("text/html", "page.html"))
        assertEquals("text/plain", ReceivedFiles.safeMime("application/pdf", "trick.html"))
        assertEquals("text/plain", ReceivedFiles.safeMime(null, "logo.svg"))
        assertEquals("text/plain", ReceivedFiles.safeMime("image/svg+xml", "logo"))
    }

    @Test fun installersAndProgramsAreSaveOnly() {
        assertTrue(ReceivedFiles.isRisky("app.apk", null))
        assertTrue(ReceivedFiles.isRisky("APP.APK", "application/pdf"))
        assertTrue(ReceivedFiles.isRisky("setup.exe", null))
        assertTrue(ReceivedFiles.isRisky("install.sh", null))
        assertTrue(ReceivedFiles.isRisky("renamed.pdf", "application/vnd.android.package-archive"))
        assertFalse(ReceivedFiles.isRisky("report.pdf", "application/pdf"))
        assertFalse(ReceivedFiles.isRisky("photo.jpg", null))
    }

    @Test fun labelsReadNameAndSize() {
        assertEquals("📎 report.pdf · 1.5 MB", ReceivedFiles.label("report.pdf", 1572864, video = false))
        assertEquals("🎬 clip.mp4 · 2 KB", ReceivedFiles.label("clip.mp4", 1500, video = true))
        assertEquals("📎 notes.txt", ReceivedFiles.label("notes.txt", null, video = false))
        assertEquals("", ReceivedFiles.sizeLabel(null))
    }

    @Test fun oldAndFutureStagedCopiesExpire() {
        val now = 10L * 60 * 60 * 1000
        val out = ReceivedFiles.expired(
            listOf("fresh" to now - 1000, "old" to now - ReceivedFiles.STAGE_MAX_AGE_MS, "future" to now + 5000),
            now,
        )
        assertEquals(listOf("old", "future"), out)
    }
}
