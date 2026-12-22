package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The strict reading of a reminder's message reference (roadmap 7b groundwork). */
class MessageRefTest {
    @Test fun archiveSmsAndMatrixRoundTrip() {
        for (ref in listOf(
            MessageRef.ArchiveMessage(7), MessageRef.SmsProviderMessage(123456789012L), MessageRef.MmsProviderMessage(42),
            MessageRef.MatrixEvent("!abc:example.org", "\$ev1:example.org"), MessageRef.MatrixEvent("!room", "\$Zm9vYmFyLV8"),
        )) assertEquals(ref, MessageRef.parse(ref.encode()))
    }

    @Test fun archiveFormAgreesWithTheFollowUpPropertyForRealIds() {
        val fu = FollowUp("u", 1, "", 0, FollowState.WAITING, 0, 0, FollowKind.AT_TIME, "archive:5")
        assertEquals(fu.archiveMessageId, (MessageRef.parse("archive:5") as MessageRef.ArchiveMessage).id)
        // The parser is stricter than the property: zero, negative and overflowing ids are not references.
        for (text in listOf("archive:0", "archive:-3", "archive:", "archive:x1", "archive:9999999999999999999")) assertNull(text, MessageRef.parse(text))
    }

    @Test fun badIdsAreRefused() {
        assertEquals("sms and mms rows are told apart", MessageRef.MmsProviderMessage(5), MessageRef.parse("mms:5"))
        for (text in listOf("mms:0", "mms:", "mms:5x", "Mms:5")) assertNull(text, MessageRef.parse(text))
        for (text in listOf("sms:0", "sms:-1", "sms:", "sms:12a", "sms: 12", "sms:1 2", "sms:+5", "sms:1234567890123456789", "archive:١٢")) {
            assertNull(text, MessageRef.parse(text))
        }
    }

    @Test fun badMatrixFormsAreRefused() {
        for (text in listOf(
            "matrix:", "matrix:|", "matrix:!room", "matrix:!room|", "matrix:|\$e", "matrix:room|\$e", "matrix:!room|e",
            "matrix:!room|\$e|x", "matrix:!|\$e", "matrix:!room|\$", "matrix:!ro om|\$e", "matrix:!room|\$e\n", "matrix:!room\t|\$e",
        )) assertNull(text, MessageRef.parse(text))
    }

    @Test fun unknownNullBlankAndOversizeAreRefused() {
        for (text in listOf(null, "", " ", "Archive:1", "file:1", "archive", "http://example.org", "archive:1 ")) assertNull(text, MessageRef.parse(text))
        val longEvent = "matrix:!r|\$" + "a".repeat(MessageRef.MAX_LENGTH)
        assertNull(MessageRef.parse(longEvent))
        val atLimit = "matrix:!r|\$" + "a".repeat(MessageRef.MAX_LENGTH - "matrix:!r|\$".length)
        assertEquals(MessageRef.MAX_LENGTH, atLimit.length)
        assertEquals(MessageRef.MatrixEvent("!r", "\$" + "a".repeat(MessageRef.MAX_LENGTH - "matrix:!r|\$".length)), MessageRef.parse(atLimit))
    }
}
