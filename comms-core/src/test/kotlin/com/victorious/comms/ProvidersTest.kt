package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The provider capability table: what each label can send, and the refusal sentences the owner sees. */
class ProvidersTest {
    @Test fun labelLookupIgnoresCaseAndSurroundingSpaces() {
        assertEquals("sms", Providers.of("  SMS ").provider)
        assertEquals("matrix", Providers.of("Matrix").provider)
    }

    @Test fun unknownAndEmptyLabelsGetNothing() {
        assertSame(Capabilities.NONE, Providers.of("viber"))
        assertSame(Capabilities.NONE, Providers.of(""))
        assertFalse(Providers.of("viber").canImport)
    }

    @Test fun legacySmsBackupLabelIsSms() {
        assertSame(Providers.of("sms"), Providers.of("sms-backup"))
    }

    @Test fun importOnlyLabelsCanImportButNeverSend() {
        for (p in listOf("whatsapp", "textnow", "telegram", "signal", "messenger", "instagram", "googlevoice", "paste", "zip")) {
            val c = Providers.of(p)
            assertTrue("$p imports", c.canImport)
            assertFalse("$p must not send", c.canSend)
            assertEquals("$p has no body limit to offer", 0, c.maxBodyChars)
        }
    }

    @Test fun everySendableProviderHasAPositiveLimit() {
        val senders = Providers.all().filter { it.canSend }
        assertEquals(listOf("email", "matrix", "sms"), senders.map { it.provider })
        assertTrue(senders.all { it.maxBodyChars > 0 })
    }

    @Test fun allIsSortedByProviderName() {
        val names = Providers.all().map { it.provider }
        assertEquals(names.sorted(), names)
    }

    @Test fun refusalOnAnImportOnlyProviderNamesTheProvider() {
        val msg = Providers.refusal("textnow", "hi")
        assertNotNull(msg)
        assertTrue(msg!!.contains("textnow"))
    }

    @Test fun refusalOnUnknownProviderEvenWithAGoodBody() {
        assertNotNull(Providers.refusal("viber", "hello"))
    }

    @Test fun blankBodyIsRefusedOnASendableProvider() {
        assertEquals("The message is empty.", Providers.refusal("sms", "   "))
        assertEquals("The message is empty.", Providers.refusal("sms", ""))
    }

    @Test fun bodyLimitIsInclusive() {
        val max = Providers.of("sms").maxBodyChars
        assertNull(Providers.refusal("sms", "a".repeat(max)))
        val msg = Providers.refusal("sms", "a".repeat(max + 1))
        assertNotNull(msg)
        assertTrue(msg!!.contains("${max + 1}") && msg.contains("$max"))
    }

    @Test fun refusalUsesTheLegacyAliasLimit() {
        val max = Providers.of("sms").maxBodyChars
        assertNotNull(Providers.refusal("sms-backup", "a".repeat(max + 1)))
        assertNull(Providers.refusal("sms-backup", "ok"))
    }
}
