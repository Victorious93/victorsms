package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

/** Slack channel-day JSON. The fixture is synthetic (invented names and text), shaped like Slack's documented export. */
class SlackJsonImporterTest {
    private val utc = ParseOptions(zone = ZoneOffset.UTC)
    private fun input(text: String) = ImportInput("2020-12-23.json", text.toByteArray())

    private val doc = """[
  {"type":"message","user":"U024BE7LH","text":"Hi <@U061F7AUR> see <https://example.org/a|the page> &amp; <https://example.org/b>",
   "ts":"1608732245.000200","client_msg_id":"abc-1","user_profile":{"real_name":"Alice A","display_name":"alice"}},
  {"type":"message","user":"U061F7AUR","text":"","ts":"1608732300.000300",
   "files":[{"name":"x.png","mimetype":"image/png","size":2048}]},
  {"type":"message","subtype":"channel_join","user":"U999","text":"<@U999> has joined the channel","ts":"1608732400.000400"},
  {"type":"message","user":"U061F7AUR","text":"secret body","ts":"not a time"},
  {"type":"message","subtype":"thread_broadcast","user":"U061F7AUR","text":"also here","ts":"1608732500.000500"}
]"""

    @Test fun readsSendersTimesAttachmentsAndSkipsServiceEntries() {
        val r = SlackJsonImporter().parse(input(doc), utc)
        assertEquals("slack", r.providerGuess)
        assertEquals(3, r.messages.size)
        assertEquals(1, r.errors.size)
        assertTrue("errors never echo the body", r.errors.none { it.message.contains("secret") })
        val a = r.messages[0]
        assertEquals("alice", a.sender)
        assertNull(a.direction)
        assertEquals("Hi @U061F7AUR see the page & https://example.org/b", a.body)
        assertEquals(1608732245000L, a.ts)
        assertEquals("abc-1", a.providerId)
        val b = r.messages[1]
        assertEquals("U061F7AUR", b.sender)
        assertEquals("x.png", b.attachments.single().name)
        assertEquals(2048L, b.attachments.single().bytes)
        assertEquals("also here", r.messages[2].body)
        assertTrue(r.warnings.any { it.startsWith("1 service entries") })
    }

    @Test fun sniffsSlackButNotOtherJson() {
        assertTrue(SlackJsonImporter().sniff(input(doc)) >= 90)
        assertEquals(0, SlackJsonImporter().sniff(input("""[{"a":1}]""")))
        assertEquals(0, SlackJsonImporter().sniff(input("""{"messages":[{"type":"message","ts":"1608732245.000200"}]}""")))
        assertEquals("slack-json", Importers.detect(input(doc)).first().first.id)
    }

    @Test fun badInputFailsWithoutMessages() {
        assertTrue(SlackJsonImporter().parse(input("[nope"), utc).errors.isNotEmpty())
        val obj = SlackJsonImporter().parse(input("""{"a":1}"""), utc)
        assertTrue(obj.messages.isEmpty() && obj.errors.single().message.contains("Unexpected JSON shape"))
    }

    @Test fun emptyOrNonJsonInputGivesOneErrorAndNoMessages() {
        for (text in listOf("", "   ", "plain text", "7")) {
            val r = SlackJsonImporter().parse(input(text), utc)
            assertTrue(r.messages.isEmpty())
            assertEquals(1, r.errors.size)
        }
        val empty = SlackJsonImporter().parse(input("[]"), utc)
        assertTrue(empty.messages.isEmpty() && empty.errors.isEmpty())
    }

    @Test fun badEntriesAreReportedByPositionAndTheGoodOnesAreKept() {
        val text = """[
          "x",
          {"type":"message","user":"U1","text":"","ts":"1608732245.000200"},
          {"type":"message","user":"U1","text":"no time at all"},
          {"type":"message","user":"U1","text":"too short","ts":"12345"},
          {"type":"message","user":"U1","text":"kept","ts":"1608732245.000200"}
        ]"""
        val r = SlackJsonImporter().parse(input(text), utc)
        assertEquals(listOf("kept"), r.messages.map { it.body })
        assertEquals(listOf(1, 2, 3, 4), r.errors.map { it.line })
        assertTrue("errors never echo the body", r.errors.none { it.message.contains("no time") || it.message.contains("too short") })
    }
}
