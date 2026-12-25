package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Synthetic secrets inside quoted and multi-line text. A secret that sits in a quoted reply, a forwarded block or on
 * the line after its keyword must not survive [DraftFilter.filter]: the whole message is left out, or the identifier
 * is masked. Every value below is invented.
 */
class DraftFilterQuotedTest {
    private val secrets = listOf("482913", "hunter2-synthetic", "4111 1111 1111 1111", "ghp_0123456789abcdefghijABCDEFGHIJ")

    private fun outbound(vararg lines: String): String =
        DraftFilter.filter(lines.map { false to it }).lines.joinToString("\n") { it.second }

    @Test fun quotedCodeInsideAReplyIsLeftOut() {
        val text = "ok thanks\n\n> On Mon, Ana wrote:\n> Your verification code is 482913"
        val r = DraftFilter.filter(listOf(false to text))
        assertEquals(listOf(false to DraftFilter.PLACEHOLDER), r.lines)
        assertEquals(1, r.heldBack[DraftFilter.Reason.CODE])
    }

    @Test fun codeOnTheLineAfterItsKeywordIsLeftOut() {
        assertFalse(outbound("Your login code:\n\n482913").contains("482913"))
    }

    @Test fun forwardedCredentialIsLeftOut() {
        val text = "---------- Forwarded message ----------\nfrom: it@example.org\npassword: hunter2-synthetic"
        assertFalse(outbound(text).contains("hunter2-synthetic"))
    }

    @Test fun quotedCardAndTokenAreLeftOut() {
        assertFalse(outbound("> card 4111 1111 1111 1111 exp 09/29").contains("4111"))
        assertFalse(outbound("see below\n> token ghp_0123456789abcdefghijABCDEFGHIJ").contains("ghp_"))
    }

    @Test fun quotedIdentifiersAreMaskedWhereTheyAppear() {
        val out = outbound("> Ana wrote: call +1 (555) 201-8899 or ana.r@example.org")
        assertFalse(out.contains("8899"))
        assertFalse(out.contains("example.org"))
        assertTrue(out.contains("[phone]") && out.contains("[email]"))
    }

    @Test fun noSyntheticSecretReachesTheOutboundText() {
        val out = outbound(
            "Your verification code is 482913",
            "> wifi password hunter2-synthetic",
            "card 4111 1111 1111 1111 cvv 123",
            "deploy key ghp_0123456789abcdefghijABCDEFGHIJ",
            "see you at 7",
        )
        secrets.forEach { assertFalse("leaked $it", out.contains(it)) }
        assertTrue(out.contains("see you at 7"))
    }

    @Test fun nothingLeftWhenEveryLineIsAQuotedSecret() {
        val r = DraftFilter.filter(listOf(false to "> your code is 482913", true to "> password: hunter2-synthetic"))
        assertTrue(r.nothingLeft)
    }
}
