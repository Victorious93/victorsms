package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

/** Bad-input behaviour of [CsvImporter] and [JsonImporter]: damaged files give errors by position, never invented or blank messages. */
class CsvJsonBadInputTest {
    private val utc = ParseOptions(zone = ZoneOffset.UTC)
    private fun csv(text: String) = CsvImporter().parse(ImportInput("chat.csv", text.toByteArray()), utc)
    private fun json(text: String) = JsonImporter().parse(ImportInput("chat.json", text.toByteArray()), utc)

    private fun assertRefused(r: ParseResult, fragment: String) {
        assertTrue(r.messages.isEmpty())
        assertEquals(1, r.errors.size)
        assertEquals(fragment, true, r.errors[0].message.contains(fragment))
    }

    // ---- CSV ----

    @Test fun csvEmptyFileIsRefused() {
        assertRefused(csv(""), "empty")
    }

    @Test fun csvWithoutBodyOrTimestampColumnAsksForAMappingAndReadsNothing() {
        val r = csv("who,what\nAlice,hello\n")
        assertTrue(r.messages.isEmpty())
        assertEquals(1, r.errors.size)
        assertEquals(1, r.errors[0].line)
        assertEquals(listOf("timestamp", "body"), r.needsMapping)
        assertTrue(r.errors.none { it.message.contains("hello") })
    }

    @Test fun csvShortRowsAndUnreadableTimestampsAreErrorsByLineAndGoodRowsAreKept() {
        val r = csv(
            "timestamp,body,sender\n" +
                "2026-12-23T10:30:00Z,kept,Alice\n" +
                "2026-12-23T10:31:00Z\n" +
                "yesterday,secret words,Alice\n" +
                "2026-12-23T10:32:00Z,also kept,Bob\n",
        )
        assertEquals(listOf("kept", "also kept"), r.messages.map { it.body })
        assertEquals(listOf(3, 4), r.errors.map { it.line })
        assertTrue(r.errors.none { it.message.contains("secret") })
    }

    @Test fun csvHeaderOnlyGivesNoMessagesAndNoErrors() {
        val r = csv("timestamp,body\n")
        assertTrue(r.messages.isEmpty())
        assertTrue(r.errors.isEmpty())
    }

    // ---- JSON ----

    @Test fun jsonNonJsonAndWrongShapesAreRefused() {
        assertRefused(json("not json"), "Not valid JSON")
        assertRefused(json(""), "Not valid JSON")
        assertRefused(json("42"), "Unexpected JSON shape")
        assertRefused(json("{}"), "No messages array")
        assertRefused(json("""{"messages":"nope"}"""), "No messages array")
    }

    @Test fun jsonTruncatedFileIsRefused() {
        assertRefused(json("""[{"body":"hi","timestamp":"2026-12-23T10:30:00Z","sen"""), "Not valid JSON")
    }

    @Test fun jsonDamagedElementsAreErrorsByPositionAndGoodOnesAreKept() {
        val r = json(
            """[
            "not an object",
            {"body":"no time"},
            {"timestamp":"2026-12-23T10:30:00Z"},
            {"body":"bad time secret","timestamp":"yesterday"},
            {"body":"kept","timestamp":"2026-12-23T10:30:00Z","sender":"Alice"}
            ]""",
        )
        assertEquals(listOf("kept"), r.messages.map { it.body })
        assertEquals(listOf(1, 2, 3, 4), r.errors.map { it.line })
        assertTrue(r.errors.none { it.message.contains("secret") || it.message.contains("no time") })
    }

    @Test fun jsonEmptyArrayGivesNoMessagesAndNoErrors() {
        val r = json("[]")
        assertTrue(r.messages.isEmpty())
        assertTrue(r.errors.isEmpty())
    }
}
