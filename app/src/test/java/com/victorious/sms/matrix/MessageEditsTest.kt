package com.victorious.sms.matrix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageEditsTest {
    @Test fun onlyOwnEditableTextCanBeEdited() {
        assertTrue(MessageEdits.canEdit(mine = true, sdkEditable = true, isText = true, deleted = false))
        assertFalse(MessageEdits.canEdit(mine = false, sdkEditable = true, isText = true, deleted = false))
        assertFalse(MessageEdits.canEdit(mine = true, sdkEditable = false, isText = true, deleted = false))
        assertFalse(MessageEdits.canEdit(mine = true, sdkEditable = true, isText = false, deleted = false))
        assertFalse(MessageEdits.canEdit(mine = true, sdkEditable = true, isText = true, deleted = true))
    }

    @Test fun onlyOwnUndeletedMessagesCanBeDeleted() {
        assertTrue(MessageEdits.canDelete(mine = true, hasItemId = true, deleted = false))
        assertFalse(MessageEdits.canDelete(mine = false, hasItemId = true, deleted = false))
        assertFalse(MessageEdits.canDelete(mine = true, hasItemId = false, deleted = false))
        assertFalse(MessageEdits.canDelete(mine = true, hasItemId = true, deleted = true))
    }

    @Test fun unchangedOrBlankEditsSendNothing() {
        assertNull(MessageEdits.newText("See you at 7", "See you at 7"))
        assertNull(MessageEdits.newText("See you at 7", "  See you at 7 \n"))
        assertNull(MessageEdits.newText("See you at 7", "   "))
        assertEquals("See you at 8", MessageEdits.newText("See you at 7", " See you at 8 "))
    }
}
