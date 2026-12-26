package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** Codes written in number words, and passwords given with a short label but not the word "password". */
class DraftFilterWordsTest {
    private fun held(text: String): DraftFilter.Reason? = DraftFilter.check(text)

    @Test fun aCodeWrittenInNumberWordsIsLeftOut() {
        assertEquals(DraftFilter.Reason.CODE, held("Your code is four eight two nine one three"))
        assertEquals(DraftFilter.Reason.CODE, held("OTP: seven, seven, two, one"))
        assertEquals(DraftFilter.Reason.CODE, held("the verification code is nine-one-four-two"))
        assertEquals(DraftFilter.Reason.CODE, held("Your PIN is three oh five eight"))
    }

    @Test fun numberWordsWithoutACodeWordStay() {
        assertNull(held("I bought four eight packs and two boxes"))
        assertNull(held("one two three four five"))
        assertNull(held("The code review went fine, four of us were there"))
    }

    @Test fun aPasswordWithAShortLabelIsLeftOut() {
        assertEquals(DraftFilter.Reason.CREDENTIAL, held("wifi is Bluebird42"))
        assertEquals(DraftFilter.Reason.CREDENTIAL, held("pw: hunter2"))
        assertEquals(DraftFilter.Reason.CREDENTIAL, held("login = ana.River!"))
        assertEquals(DraftFilter.Reason.CREDENTIAL, held("the router is Xk29-blue"))
    }

    @Test fun ordinaryLabelledPhrasesStay() {
        assertNull(held("login is tomorrow"))
        assertNull(held("wifi is down again"))
        assertNull(held("the sign in is at 9"))
        assertNull(held("pass is ok"))
    }

    @Test fun theHeldBackLineDoesNotReachTheRequest() {
        val r = DraftFilter.filter(listOf(false to "Your code is four eight two nine", true to "wifi is Bluebird42", false to "see you at 7"))
        val out = r.lines.joinToString(" ") { it.second }
        assertFalse(out.contains("four eight"))
        assertFalse(out.contains("Bluebird42"))
        assertEquals(2, r.heldBackTotal)
    }
}
