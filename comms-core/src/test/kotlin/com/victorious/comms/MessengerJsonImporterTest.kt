package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

/** Bad-input behaviour of the Messenger / Instagram JSON reader. Fixtures are synthetic (invented names and text). */
class MessengerJsonImporterTest {
    private val utc = ParseOptions(zone = ZoneOffset.UTC)
    private fun parse(text: String) = MessengerJsonImporter().parse(ImportInput("message_1.json", text.toByteArray()), utc)

    @Test fun badInputFailsWithoutMessages() {
        assertTrue(parse("{nope").errors.single().message.startsWith("Not valid JSON"))
        assertTrue(parse("[]").errors.single().message.contains("Unexpected JSON shape"))
        assertTrue(parse("""{"title":"x"}""").errors.single().message.contains("No messages array"))
        assertTrue(parse("""{"messages":"x"}""").errors.single().message.contains("No messages array"))
        assertTrue(listOf("{nope", "[]", """{"title":"x"}""").all { parse(it).messages.isEmpty() })
        assertEquals(0, parse("""{"messages":[]}""").messages.size)
    }

    @Test fun badEntriesAreReportedByPositionAndTheRestIsKept() {
        val text = """{"participants":[{"name":"A"}],"messages":[
  7,
  {"sender_name":"","timestamp_ms":1608733445123,"content":"no sender"},
  {"sender_name":"Alice","timestamp_ms":"soon","content":"secret body"},
  {"sender_name":"Alice","timestamp_ms":5,"content":"too early"},
  {"sender_name":"Alice","timestamp_ms":1608733445123},
  {"sender_name":"Alice","timestamp_ms":1608733445123,"content":"kept"}
]}"""
        val r = parse(text)
        assertEquals(listOf("kept"), r.messages.map { it.body })
        assertEquals(listOf(1, 2, 3, 4, 5), r.errors.map { it.line })
        assertEquals("Element is not an object.", r.errors[0].message)
        assertEquals("Message has no sender.", r.errors[1].message)
        assertEquals("Unreadable timestamp.", r.errors[2].message)
        assertEquals("Unreadable timestamp.", r.errors[3].message)
        assertEquals("Message has no text and no recognised attachment.", r.errors[4].message)
        assertTrue(r.errors.none { it.message.contains("secret") })
    }

    @Test fun serviceAndUnsentEntriesAreSkippedAndCounted() {
        val text = """{"messages":[
  {"sender_name":"A","timestamp_ms":1608733445123,"call_duration":30},
  {"sender_name":"A","timestamp_ms":1608733445123,"type":"Subscribe"},
  {"sender_name":"A","timestamp_ms":1608733445123,"is_unsent":true},
  {"sender_name":"A","timestamp_ms":1608733445123,"content":"hi"}
]}"""
        val r = parse(text)
        assertEquals(1, r.messages.size)
        assertTrue(r.errors.isEmpty())
        assertTrue(r.warnings.any { it.startsWith("2 calls") })
        assertTrue(r.warnings.any { it.startsWith("1 unsent") })
    }

    @Test fun brokenEncodingIsRepairedOnlyWhenItDecodesCleanly() {
        assertEquals("caf\u00e9", MessengerJsonImporter.repairEncoding("caf\u00c3\u00a9"))
        assertEquals("caf\u00e9", MessengerJsonImporter.repairEncoding("caf\u00e9"))
        assertEquals("\u00e9\u00e9", MessengerJsonImporter.repairEncoding("\u00e9\u00e9"))
        assertEquals("\u4f60", MessengerJsonImporter.repairEncoding("\u4f60"))
    }
}
