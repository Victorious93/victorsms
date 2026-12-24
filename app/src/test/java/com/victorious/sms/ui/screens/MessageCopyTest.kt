package com.victorious.sms.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MessageCopyTest {
    @Test fun blankOrMissingTextIsNotCopied() {
        assertNull(MessageCopy.prepare(null))
        assertNull(MessageCopy.prepare(""))
        assertNull(MessageCopy.prepare(" \n\t "))
    }

    @Test fun textIsTrimmedButOtherwiseKeptAsWritten() {
        assertEquals("see you at 3\nbring the book", MessageCopy.prepare("  see you at 3\nbring the book \n"))
    }

    @Test fun veryLongTextIsCapped() {
        val out = MessageCopy.prepare("a".repeat(MessageCopy.MAX_CHARS + 500))!!
        assertEquals(MessageCopy.MAX_CHARS, out.length)
    }
}
