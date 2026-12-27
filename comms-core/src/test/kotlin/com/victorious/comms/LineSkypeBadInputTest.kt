package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

/** Bad-input behaviour of [LineTextImporter] and [SkypeJsonImporter]: damaged files give errors, never invented or blank messages. */
class LineSkypeBadInputTest {
    private val utc = ParseOptions(zone = ZoneOffset.UTC)
    private fun line(text: String) = LineTextImporter().parse(ImportInput("chat.txt", text.toByteArray()), utc)
    private fun skype(text: String) = SkypeJsonImporter().parse(ImportInput("messages.json", text.toByteArray()), utc)

    // ---- LINE ----

    @Test fun lineEmptyFileGivesNoMessages() {
        for (text in listOf("", "   ", "\n\n")) {
            val r = line(text)
            assertTrue("'$text'", r.messages.isEmpty())
        }
    }

    @Test fun lineMessageRowBeforeAnyDateIsAnErrorByPosition() {
        val r = line("10:30\tAlice\tsecret before date\n")
        assertTrue(r.messages.isEmpty())
        assertEquals(1, r.errors.size)
        assertEquals(1, r.errors[0].line)
        assertTrue(r.errors[0].message.contains("before any date"))
        assertTrue(r.errors.none { it.message.contains("secret") })
    }

    @Test fun lineQuotedMessageThatNeverClosesIsAnErrorAndNotAMessage() {
        val r = line("Wed, 12/23/2026\n10:30\tAlice\t\"never closes\nmore text\n")
        assertTrue(r.messages.isEmpty())
        assertEquals(1, r.errors.size)
        assertEquals(2, r.errors[0].line)
        assertTrue(r.errors[0].message.contains("never closes"))
    }

    @Test fun lineRowsWithoutASenderOrWithoutABodyAreSkippedNotInvented() {
        val r = line("Wed, 12/23/2026\n10:30\t\thello\n10:31\tAlice\t\n10:32\tAlice\tkept\n")
        assertEquals(listOf("kept"), r.messages.map { it.body })
        assertTrue(r.errors.isEmpty())
        assertTrue(r.warnings.any { it.contains("2 service rows") })
    }

    @Test fun lineTextThatIsNotAChatGivesOneErrorPerLineAndNoMessages() {
        val r = line("just some words\nanother line of words\n")
        assertTrue(r.messages.isEmpty())
        assertEquals(listOf(1, 2), r.errors.map { it.line })
    }

    // ---- Skype ----

    private fun assertRefused(r: ParseResult, fragment: String) {
        assertTrue(r.messages.isEmpty())
        assertEquals(1, r.errors.size)
        assertEquals(0, r.errors[0].line)
        assertTrue(r.errors[0].message, r.errors[0].message.contains(fragment))
    }

    @Test fun skypeNonJsonAndWrongShapesAreRefused() {
        assertRefused(skype("not json"), "Not valid JSON")
        assertRefused(skype(""), "Not valid JSON")
        assertRefused(skype("[1,2]"), "Unexpected JSON shape")
        assertRefused(skype("{}"), "No conversations array")
        assertRefused(skype("""{"conversations":[]}"""), "No conversation found")
        assertRefused(skype("""{"conversations":[{"displayName":"x"}]}"""), "No MessageList")
    }

    @Test fun skypeFileWithTwoConversationsIsRefusedAndNothingIsRead() {
        val one = """{"displayName":"A","MessageList":[{"messagetype":"Text","content":"hi","originalarrivaltime":"2026-12-23T10:30:00Z","displayName":"Alice"}]}"""
        assertRefused(skype("""{"conversations":[$one,$one]}"""), "2 conversations")
    }

    @Test fun skypeDamagedMessagesAreErrorsByPositionAndTheGoodOneIsKept() {
        val r = skype(
            """{"conversations":[{"displayName":"A","MessageList":[
            "not an object",
            {"messagetype":"Text","content":"","originalarrivaltime":"2026-12-23T10:30:00Z","displayName":"Alice"},
            {"messagetype":"Text","content":"no time","displayName":"Alice"},
            {"messagetype":"Text","content":"bad time","originalarrivaltime":"yesterday","displayName":"Alice"},
            {"messagetype":"Event/Call","content":"call"},
            {"messagetype":"Text","content":"kept","originalarrivaltime":"2026-12-23T10:30:00Z","displayName":"Alice"}
            ]}]}""",
        )
        assertEquals(listOf("kept"), r.messages.map { it.body })
        assertEquals(listOf(1, 2, 3, 4), r.errors.map { it.line })
        assertTrue(r.errors.none { it.message.contains("no time") || it.message.contains("bad time") })
        assertTrue(r.warnings.any { it.contains("1 calls") })
    }

    @Test fun skypeTruncatedFileIsRefused() {
        val r = skype("""{"conversations":[{"displayName":"A","MessageList":[{"messagetype":"Text","content":"hi","originalarr""")
        assertRefused(r, "Not valid JSON")
    }
}
