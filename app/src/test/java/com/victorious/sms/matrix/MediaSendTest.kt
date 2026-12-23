package com.victorious.sms.matrix

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaSendTest {
    @Test fun commonPicturesGoInlineOthersAsFiles() {
        assertEquals(MediaSend.Kind.IMAGE, MediaSend.kindOf("image/jpeg"))
        assertEquals(MediaSend.Kind.IMAGE, MediaSend.kindOf("IMAGE/PNG"))
        assertEquals(MediaSend.Kind.IMAGE, MediaSend.kindOf("image/webp"))
        assertEquals(MediaSend.Kind.FILE, MediaSend.kindOf("image/heic"))
        assertEquals(MediaSend.Kind.FILE, MediaSend.kindOf("application/pdf"))
        assertEquals(MediaSend.Kind.FILE, MediaSend.kindOf("application/octet-stream"))
    }

    @Test fun fileNamesCannotEscapeTheFolder() {
        assertEquals("photo.jpg", MediaSend.fileName("photo.jpg"))
        assertEquals("_.._etc_passwd", MediaSend.fileName("/../etc/passwd"))
        assertEquals("hidden", MediaSend.fileName("...hidden"))
        assertEquals("file", MediaSend.fileName("  "))
        assertEquals("a_b", MediaSend.fileName("a\\b"))
    }

    @Test fun summaryReadsSizeAndKind() {
        assertEquals("photo.jpg · 2 KB · picture", MediaSend.summary("photo.jpg", 1500, MediaSend.Kind.IMAGE))
        assertEquals("notes.pdf · 1.5 MB · file", MediaSend.summary("notes.pdf", 1572864, MediaSend.Kind.FILE))
    }
}
