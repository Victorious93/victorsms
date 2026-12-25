package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

/** Bad-input and edge behaviour of the Signal text reader. Fixtures are synthetic (invented names and text). */
class SignalTextImporterTest {
    private val utc = ParseOptions(zone = ZoneOffset.UTC)
    private fun parse(text: String, name: String = "x.txt") = SignalTextImporter().parse(ImportInput(name, text.toByteArray()), utc)

    @Test fun emptyAndUnrelatedTextGivesNoMessages() {
        assertTrue(parse("").messages.isEmpty())
        assertTrue(parse("\n\n  \n").errors.isEmpty())
        val r = parse("hello there\nhow are you\n")
        assertTrue(r.messages.isEmpty())
        assertEquals(listOf(1, 2), r.errors.map { it.line })
        assertTrue(r.errors.none { it.message.contains("hello") })
        assertEquals(0, SignalTextImporter().sniff(ImportInput("x.txt", "hello there\nhow are you\n".toByteArray())))
    }

    @Test fun serviceLinesAreSkippedAndCounted() {
        val r = parse("[2023-07-10 01:23] *** Safety number changed\n[2023-07-10 01:24] *** Missed call\n[2023-07-10 01:25] <alice> hi\n")
        assertEquals(listOf("hi"), r.messages.map { it.body })
        assertTrue(r.errors.isEmpty())
        assertTrue(r.warnings.any { it.startsWith("2 service lines") })
    }

    @Test fun continuationLinesJoinTheMessageAboveAndMarkdownOnlyMeIsSent() {
        val r = parse("[2019-05-29, 15:04] Me: first\nsecond line\n[2019-05-29, 15:05] Aya: reply\n", "Family.md")
        assertEquals(listOf("first\nsecond line", "reply"), r.messages.map { it.body })
        assertEquals(Direction.OUT, r.messages[0].direction)
        assertNull(r.messages[1].direction)
        assertEquals("Family", r.titleGuess)
    }

    @Test fun emptyMarkdownEntriesAndAttachmentOnlyEntriesAreHandled() {
        val r = parse("[2019-05-29, 15:04] Me: \n[2019-05-29, 15:05] Aya: ![pic](media/a.jpg)\n[2019-05-29, 15:06] Aya: kept\n", "chat.md")
        assertEquals(listOf("", "kept"), r.messages.map { it.body })
        assertEquals("pic", r.messages[0].attachments.single().name)
        assertEquals(listOf(1), r.errors.map { it.line })
        assertEquals("Message has no text and no attachment.", r.errors.single().message)
        assertNull(r.titleGuess)
    }

    @Test fun unreadableTimeIsReportedByLineAndBodiesStayOutOfErrors() {
        val r = parse("[2023-02-31 25:61] <alice> secret body\n[2023-07-10 01:23] <alice> ok\n")
        assertEquals(listOf("ok"), r.messages.map { it.body })
        assertEquals(listOf(1), r.errors.map { it.line })
        assertEquals("Unreadable timestamp.", r.errors.single().message)
        assertTrue(r.errors.none { it.message.contains("secret") })
    }

    @Test fun timeZoneIsFlaggedAsAssumed() {
        assertTrue(parse("[2023-07-10 01:23] <alice> hi\n").warnings.any { it.contains("carries no time zone") })
    }
}
