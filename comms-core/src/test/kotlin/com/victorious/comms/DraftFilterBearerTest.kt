package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** "Bearer <token>" is left out as a credential; the ordinary English word "bearer" is not. Every token is invented. */
class DraftFilterBearerTest {
    private fun held(text: String): DraftFilter.Reason? = DraftFilter.check(text)

    @Test fun bearerTokensAreCredentials() {
        assertEquals(DraftFilter.Reason.CREDENTIAL, held("Authorization: Bearer a1b2c3d4e5f6g7h8i9j0"))
        assertEquals(DraftFilter.Reason.CREDENTIAL, held("use bearer Zx9Qw8Er7Ty6Ui5Op4As"))
        assertEquals(DraftFilter.Reason.CREDENTIAL, held("BEARER   abcdefghijklmnopqrstuvwxyz123456"))
        assertEquals(DraftFilter.Reason.CREDENTIAL, held("header: Bearer \"q1w2e3r4t5y6u7i8o9p0\""))
        // Letters only, but long enough to be a token rather than a word.
        assertEquals(DraftFilter.Reason.CREDENTIAL, held("Bearer abcdefghijklmnopqrstuvwxyzabcdefghijkl"))
    }

    @Test fun ordinarySentencesWithBearerAreNotHeldBack() {
        assertNull(held("The bearer of this letter is my cousin."))
        assertNull(held("Bearer bonds are taxed differently."))
        assertNull(held("Please pay the bearer on demand."))
        assertNull(held("She is the bearer of bad news, sadly."))
        assertNull(held("Bearer shares were common once."))
        assertNull(held("bearer abcdef"))
        // A long plain word after "bearer" is still a word.
        assertNull(held("bearer responsibilities"))
    }

    @Test fun aBearerLineIsReplacedWholeAndTheRestStays() {
        val r = DraftFilter.filter(listOf(false to "Authorization: Bearer a1b2c3d4e5f6g7h8i9j0", false to "The bearer of this note says hi"))
        assertEquals(DraftFilter.PLACEHOLDER, r.lines[0].second)
        assertEquals("The bearer of this note says hi", r.lines[1].second)
        assertEquals(1, r.heldBackTotal)
    }
}
