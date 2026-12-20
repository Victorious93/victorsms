
package com.victorious.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Names of omitted attachments are cleaned, and the reader notice and forward warning say what was left out and why. */
class OmittedAttachmentsTest {
    @Test fun anOrdinaryNameIsKept() {
        assertEquals("big report.pdf", OmittedAttachments.cleanName("big report.pdf"))
        assertEquals("informe año.docx", OmittedAttachments.cleanName("informe año.docx"))
    }

    @Test fun controlAndInvisibleCharactersAreRemovedAndWhitespaceIsCollapsed() {
        assertEquals("ab.txt", OmittedAttachments.cleanName("a\u0000b\u0007.txt"))
        assertEquals("a b .txt", OmittedAttachments.cleanName("a\nb\t.txt"))
        assertEquals("abc.txt", OmittedAttachments.cleanName("a\u202Eb\u200Bc.txt"))
        assertEquals("x y", OmittedAttachments.cleanName("   x    y   "))
    }

    @Test fun anEmptyOrInvisibleNameGetsAPlaceholder() {
        assertEquals("attachment", OmittedAttachments.cleanName(""))
        assertEquals("attachment", OmittedAttachments.cleanName(" \u0001\u200B "))
    }

    @Test fun aLongNameIsCutWithAnEllipsisAndNeverSplitsACharacter() {
        val cut = OmittedAttachments.cleanName("n".repeat(300) + ".bin")
        assertEquals(OmittedAttachments.MAX_NAME_CHARS, cut.length)
        assertTrue(cut.endsWith("…"))
        val e = OmittedAttachments.cleanName("😀".repeat(200))
        assertTrue(e.endsWith("…"))
        assertEquals(e, String(e.toByteArray(Charsets.UTF_8), Charsets.UTF_8))
        assertTrue(e.dropLast(1).chunked(2).all { it.length == 2 && it[0].isHighSurrogate() && it[1].isLowSurrogate() })
    }

    @Test fun theNumberOfNamesIsCapped() {
        val many = (1..50).map { "file" + it + ".bin" }
        assertEquals(OmittedAttachments.MAX_NAMES, OmittedAttachments.clean(many).size)
        assertEquals("… and 30 more", OmittedAttachments.readerNotice(many).last())
    }

    @Test fun theReaderNoticeIsEmptyWhenNothingWasLeftOut() {
        assertTrue(OmittedAttachments.readerNotice(emptyList()).isEmpty())
    }

    @Test fun theReaderNoticeNamesTheFilesAndSaysWhy() {
        val one = OmittedAttachments.readerNotice(listOf("big.bin"))
        assertEquals("1 attachment was not downloaded: over the 25 MiB incoming attachment limit. Still on the mail server, not on this phone.", one[0])
        assertEquals(listOf("• big.bin"), one.drop(1))
        val two = OmittedAttachments.readerNotice(listOf("a.bin", "b\u0000.bin"))
        assertTrue(two[0].startsWith("2 attachments were not downloaded"))
        assertEquals(listOf("• a.bin", "• b.bin"), two.drop(1))
    }

    @Test fun theForwardWarningOnlyAppearsForAForwardOfAMessageWithOmittedAttachments() {
        assertNull(OmittedAttachments.forwardWarning("forward", emptyList()))
        assertNull(OmittedAttachments.forwardWarning("reply", listOf("big.bin")))
        assertNull(OmittedAttachments.forwardWarning("replyall", listOf("big.bin")))
        assertNull(OmittedAttachments.forwardWarning("new", listOf("big.bin")))
        val w = OmittedAttachments.forwardWarning("forward", listOf("big.bin", "huge.zip"))!!
        assertTrue(w.startsWith("Not included in this forward: 2 attachments over the 25 MiB incoming attachment limit (big.bin, huge.zip)."))
        assertTrue(w.contains("stay on the mail server"))
        assertTrue(OmittedAttachments.forwardWarning("forward", listOf("x\u0000.bin"))!!.contains("(x.bin)"))
    }
}
