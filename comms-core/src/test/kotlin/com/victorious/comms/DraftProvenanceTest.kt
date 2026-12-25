package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DraftProvenanceTest {
    @Test fun noAiDraftMeansTheOwnerWroteIt() {
        assertEquals(Author.OWNER, DraftProvenance.author(null, "see you soon"))
        assertNull(DraftProvenance.label(Author.OWNER))
    }

    @Test fun anUnchangedDraftIsApprovedAndAChangedOneIsEdited() {
        assertEquals(Author.BOT_APPROVED, DraftProvenance.author("Sounds good, 7 works.", "Sounds good, 7 works."))
        assertEquals(Author.BOT_APPROVED, DraftProvenance.author("Sounds good, 7 works.", "  Sounds good, 7 works.\n"))
        assertEquals(Author.BOT_EDITED, DraftProvenance.author("Sounds good, 7 works.", "Sounds good, 8 works."))
        assertEquals("AI draft you sent as written", DraftProvenance.label(Author.BOT_APPROVED))
        assertEquals("AI draft you edited", DraftProvenance.label(Author.BOT_EDITED))
    }
}
