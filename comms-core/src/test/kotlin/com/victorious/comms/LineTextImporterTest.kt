package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

/** LINE text export. The fixture is synthetic (invented names and text); the layout is read from the published shape, not a real export. */
class LineTextImporterTest {
    private val utc = ParseOptions(zone = ZoneOffset.UTC)
    private fun input(text: String) = ImportInput("[LINE] Chat history with Alice.txt", text.toByteArray())

    private val doc = "[LINE] Chat history with Alice\nSaved on: 12/23/2026, 10:30\n\n" +
        "Wed, 12/23/2026\n" +
        "10:30\tAlice\tHello there\n" +
        "10:31\tBob\t\"two lines\nsecond line with \"\"quotes\"\"\"\n" +
        "10:32\tBob\t[Photo]\n" +
        "10:33\tAlice has left the chat\n" +
        "10:34\tAlice\tsecret body\n" +
        "garbage line\n" +
        "Thu, 12/24/2026\n" +
        "09:05\tAlice\tNext day\n"

    @Test fun readsMessagesQuotesPlaceholdersAndSkipsServiceRows() {
        val r = LineTextImporter().parse(input(doc), utc)
        assertEquals("line", r.providerGuess)
        assertEquals("Alice", r.titleGuess)
        assertEquals(5, r.messages.size)
        assertEquals(1, r.errors.size)
        assertTrue(r.errors.none { it.message.contains("secret") })
        val a = r.messages[0]
        assertEquals("Alice", a.sender)
        assertNull(a.direction)
        assertEquals("Hello there", a.body)
        assertEquals(java.time.LocalDateTime.of(2026, 12, 23, 10, 30).toInstant(ZoneOffset.UTC).toEpochMilli(), a.ts)
        assertEquals("two lines\nsecond line with \"quotes\"", r.messages[1].body)
        assertEquals("Photo", r.messages[2].attachments.single().name)
        assertEquals(java.time.LocalDateTime.of(2026, 12, 24, 9, 5).toInstant(ZoneOffset.UTC).toEpochMilli(), r.messages[4].ts)
        assertTrue(r.warnings.any { it.contains("1 service rows") })
    }

    @Test fun readsDotDatesAndDayFirstOrder() {
        val text = "2026.12.23 Wednesday\n18:00\tAlice\thi\n18:01\tBob\tyo\n"
        val r = LineTextImporter().parse(input(text), utc)
        assertEquals(2, r.messages.size)
        assertEquals(java.time.LocalDateTime.of(2026, 12, 23, 18, 0).toInstant(ZoneOffset.UTC).toEpochMilli(), r.messages[0].ts)
        val dmy = "Wed, 13/12/2026\n18:00\tAlice\thi\n18:01\tBob\tyo\n"
        val d = LineTextImporter().parse(input(dmy), utc)
        assertEquals(java.time.LocalDateTime.of(2026, 12, 13, 18, 0).toInstant(ZoneOffset.UTC).toEpochMilli(), d.messages[0].ts)
    }

    @Test fun unclosedQuoteAndRowBeforeDateAreErrorsNotGuesses() {
        val r = LineTextImporter().parse(input("[LINE] Chat history with A\n10:00\tA\tx\n\nWed, 12/23/2026\n10:01\tA\t\"open\nmore\n"), utc)
        assertEquals(0, r.messages.size)
        assertEquals(2, r.errors.size)
    }

    @Test fun emptyFilesAndFilesWithoutMessageRowsGiveNoMessages() {
        assertTrue(LineTextImporter().parse(input(""), utc).messages.isEmpty())
        val headerOnly = LineTextImporter().parse(input("[LINE] Chat history with Alice\nSaved on: 12/23/2026, 10:30\n"), utc)
        assertTrue(headerOnly.messages.isEmpty())
        assertTrue(headerOnly.errors.isEmpty())
        assertEquals("Alice", headerOnly.titleGuess)
        val prose = LineTextImporter().parse(input("just some notes\nnothing dated here\n"), utc)
        assertTrue(prose.messages.isEmpty())
        assertEquals(listOf(1, 2), prose.errors.map { it.line })
        assertTrue(prose.errors.all { it.message == "Line is not a dated message row." })
    }

    @Test fun anUnreadableDateOrTimeIsReportedByLineAndTheRestIsKept() {
        val text = "Wed, 12/23/2026\n25:99\tAlice\tbad time\n10:01\tAlice\tkept\n10:02\t\tno sender\n10:03\tBob\t\n"
        val r = LineTextImporter().parse(input(text), utc)
        assertEquals(listOf("kept"), r.messages.map { it.body })
        assertEquals(listOf(2), r.errors.map { it.line })
        assertEquals("Unreadable date or time.", r.errors.single().message)
        assertTrue(r.warnings.any { it.contains("2 service rows") })
    }

    @Test fun sniffClaimsLineAndNotOtherChatLogs() {
        assertTrue(LineTextImporter().sniff(input(doc)) >= 90)
        val wa = ImportInput("chat.txt", "12/23/26, 10:30 - Alice: hi\n12/23/26, 10:31 - Bob: yo\n".toByteArray())
        assertEquals(0, LineTextImporter().sniff(wa))
        assertEquals("line-txt", Importers.detect(input(doc)).first().first.id)
    }
}
