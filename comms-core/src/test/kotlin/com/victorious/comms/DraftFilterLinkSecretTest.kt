package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Secrets carried inside a link or a pasted header are left out of a model request. Every value below is invented. */
class DraftFilterLinkSecretTest {
    private fun held(text: String): DraftFilter.Reason? = DraftFilter.check(text)

    @Test fun addressWithUserAndPasswordIsHeldBack() {
        assertEquals(DraftFilter.Reason.CREDENTIAL, held("try ftp://bob:hunter22@files.example.com/share"))
        assertEquals(DraftFilter.Reason.CREDENTIAL, held("https://admin:Zx9!q@192.168.1.1/"))
    }

    @Test fun basicAuthHeaderIsHeldBack() {
        assertEquals(DraftFilter.Reason.CREDENTIAL, held("Authorization: Basic dXNlcjpwYXNzd29yZDEyMw=="))
        assertEquals(DraftFilter.Reason.CREDENTIAL, held("authorization=basic dXNlcjpwYXNzd29yZA"))
    }

    @Test fun secretInTheQueryIsHeldBack() {
        assertEquals(DraftFilter.Reason.CREDENTIAL, held("https://example.com/reset?token=a1b2c3d4e5f6"))
        assertEquals(DraftFilter.Reason.CREDENTIAL, held("https://example.com/x?user=1&api_key=abcdef123456"))
        assertEquals(DraftFilter.Reason.CREDENTIAL, held("https://example.com/cb?access_token=zzzzzzzz9999#frag"))
        assertEquals(DraftFilter.Reason.CREDENTIAL, held("https://example.com/?client-secret=0123456789abcdef"))
    }

    @Test fun ordinaryLinksAndTalkAreNotHeldBack() {
        assertNull(held("see https://example.com/page?id=12345678&lang=en"))
        assertNull(held("https://example.com/path/to/thing"))
        assertNull(held("https://example.com/?token=short"))
        assertNull(held("the basic plan is fine, authorization pending"))
        assertNull(held("meet at https://maps.example.com/@51.5,-0.12 at noon"))
        assertNull(held("email me at bob@example.com: thanks"))
    }

    @Test fun filterReplacesTheLineAndCountsIt() {
        val r = DraftFilter.filter(listOf(false to "link https://u:p4ssw0rd@h.example.com/x", true to "ok thanks"))
        assertEquals(DraftFilter.PLACEHOLDER, r.lines[0].second)
        assertEquals("ok thanks", r.lines[1].second)
        assertEquals(1, r.heldBack[DraftFilter.Reason.CREDENTIAL])
    }
}
