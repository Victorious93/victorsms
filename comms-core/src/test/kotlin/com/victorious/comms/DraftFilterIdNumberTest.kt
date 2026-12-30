package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Government ID numbers are left out of a model request. Every number below is invented. */
class DraftFilterIdNumberTest {
    private fun held(text: String): DraftFilter.Reason? = DraftFilter.check(text)

    @Test fun aLabelWithDigitsIsHeldBack() {
        assertEquals(DraftFilter.Reason.IDENTITY, held("my SSN is 123-45-6789"))
        assertEquals(DraftFilter.Reason.IDENTITY, held("ssn 123456789"))
        assertEquals(DraftFilter.Reason.IDENTITY, held("Social Security Number: 123 45 6789"))
        assertEquals(DraftFilter.Reason.IDENTITY, held("passport number X1234567"))
        assertEquals(DraftFilter.Reason.IDENTITY, held("Passport no. 481516234"))
        assertEquals(DraftFilter.Reason.IDENTITY, held("national insurance number QQ123456C 99"))
        assertEquals(DraftFilter.Reason.IDENTITY, held("driver's license number D1234567"))
        assertEquals(DraftFilter.Reason.IDENTITY, held("tax id number 12-3456789"))
    }

    @Test fun theUsShapeAloneIsHeldBack() {
        assertEquals(DraftFilter.Reason.IDENTITY, held("it's 123-45-6789 ok"))
        assertEquals(DraftFilter.Reason.IDENTITY, held("123-45-6789"))
    }

    @Test fun neverIssuedBlocksAndOrdinaryNumbersAreNotTheShape() {
        assertNull(held("000-12-3456"))
        assertNull(held("666-12-3456"))
        assertNull(held("912-12-3456"))
        assertNull(held("123-00-4567"))
        assertNull(held("123-45-0000"))
        assertNull(held("Booked for 2026-12-30"))
        assertNull(held("room 123-45-6789-01"))
    }

    @Test fun theLabelAloneIsOrdinaryTalk() {
        assertNull(held("I need to find my social security number before Friday."))
        assertNull(held("Do you have your passport number handy?"))
        assertNull(held("Bring your passport and driver's license."))
        assertNull(held("What is an SSN?"))
    }

    @Test fun anIdLineIsReplacedWholeAndTheRestStays() {
        val r = DraftFilter.filter(listOf(false to "my SSN is 123-45-6789", false to "see you at 6"))
        assertEquals(DraftFilter.PLACEHOLDER, r.lines[0].second)
        assertEquals("see you at 6", r.lines[1].second)
        assertEquals(1, r.heldBack[DraftFilter.Reason.IDENTITY])
        assertEquals("1 message left out (looked like an ID number).", DraftFilter.summary(r))
    }
}
