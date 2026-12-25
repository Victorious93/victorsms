package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

/** DiscordChatExporter JSON. The fixture is synthetic (invented names and text), shaped like the tool's documented output. */
class DiscordJsonImporterTest {
    private val utc = ParseOptions(zone = ZoneOffset.UTC)
    private fun input(text: String) = ImportInput("general.json", text.toByteArray())

    private val doc = """{
  "guild": {"id": "1", "name": "Test Server"},
  "channel": {"id": "2", "type": "GuildTextChat", "name": "general"},
  "dateRange": {"after": null, "before": null},
  "messages": [
    {"id": "10", "type": "Default", "timestamp": "2020-12-23T15:04:05.1234567+01:00", "content": "Hi there",
     "author": {"id": "7", "name": "alice", "nickname": "Alice A", "isBot": false}, "attachments": [], "embeds": []},
    {"id": "11", "type": "Reply", "timestamp": "2020-12-23T14:05:00+00:00", "content": "",
     "author": {"id": "8", "name": "bob", "nickname": "bob"},
     "attachments": [{"id": "9", "url": "https://cdn.example/x.png", "fileName": "x.png", "fileSizeBytes": 2048}], "embeds": []},
    {"id": "12", "type": "ChannelPinnedMessage", "timestamp": "2020-12-23T14:06:00+00:00", "content": "Pinned a message.",
     "author": {"name": "alice", "nickname": "alice"}},
    {"id": "13", "type": "Default", "timestamp": "not a time", "content": "secret body", "author": {"name": "bob", "nickname": "bob"}},
    {"id": "14", "type": "Default", "timestamp": "2020-12-23T14:07:00Z", "content": "see this",
     "author": {"name": "carol", "nickname": ""}, "embeds": [{"title": "link"}]},
    {"id": "15", "type": "Default", "timestamp": "2020-12-23T14:08:00Z", "content": "", "author": {"name": "carol"}}
  ],
  "messageCount": 6
}"""

    @Test fun readsSendersTimesAttachmentsAndSkipsServiceEntries() {
        val r = DiscordJsonImporter().parse(input(doc), utc)
        assertEquals("discord", r.providerGuess)
        assertEquals("general", r.titleGuess)
        assertEquals(3, r.messages.size)
        assertEquals(2, r.errors.size)
        assertTrue("errors never echo the body", r.errors.none { it.message.contains("secret") })
        val a = r.messages[0]
        assertEquals("Alice A", a.sender)
        assertNull(a.direction)
        assertEquals("Hi there", a.body)
        assertEquals("10", a.providerId)
        assertEquals(Instant.parse("2020-12-23T14:04:05.123Z").toEpochMilli(), a.ts)
        val b = r.messages[1]
        assertEquals("bob", b.sender)
        assertEquals("x.png", b.attachments.single().name)
        assertEquals(2048L, b.attachments.single().bytes)
        assertEquals("carol", r.messages[2].sender)
        assertTrue(r.warnings.any { it.startsWith("1 service entries") })
        assertTrue(r.warnings.any { it.startsWith("1 messages had embeds") })
    }

    @Test fun sniffsDiscordButNotTelegramOrPlainJson() {
        assertTrue(DiscordJsonImporter().sniff(input(doc)) >= 90)
        assertEquals(0, DiscordJsonImporter().sniff(input("""{"name":"x","type":"personal_chat","messages":[{"date_unixtime":"1"}]}""")))
        assertEquals(0, DiscordJsonImporter().sniff(input("""[{"a":1}]""")))
        assertEquals("discord-json", Importers.detect(input(doc)).first().first.id)
    }

    @Test fun badInputFailsWithoutMessages() {
        assertTrue(DiscordJsonImporter().parse(input("{nope"), utc).errors.isNotEmpty())
        val none = DiscordJsonImporter().parse(input("""{"guild":{},"channel":{}}"""), utc)
        assertTrue(none.messages.isEmpty() && none.errors.single().message.contains("No messages"))
    }

    @Test fun nonObjectFileAndMissingMessagesArrayEachGiveOneError() {
        for (text in listOf("""[1,2]""", "", "   ")) {
            val r = DiscordJsonImporter().parse(input(text), utc)
            assertTrue(r.messages.isEmpty())
            assertEquals(1, r.errors.size)
        }
        val shape = DiscordJsonImporter().parse(input("""[{"messages":[]}]"""), utc)
        assertTrue(shape.errors.single().message.contains("Unexpected JSON shape"))
        val notArray = DiscordJsonImporter().parse(input("""{"messages":{"a":1}}"""), utc)
        assertTrue(notArray.errors.single().message.contains("No messages array"))
        val empty = DiscordJsonImporter().parse(input("""{"messages":[]}"""), utc)
        assertTrue(empty.messages.isEmpty() && empty.errors.isEmpty())
    }

    @Test fun badEntriesAreReportedByPositionAndTheGoodOnesAreKept() {
        val text = """{"messages":[
          7,
          {"id":"1","type":"Default","timestamp":"2020-12-23T14:07:00Z","content":"","author":{"name":"a"}},
          {"id":"2","type":"Default","content":"no time at all","author":{"name":"a"}},
          {"id":"3","type":"Default","timestamp":"2020-12-23T14:08:00Z","content":"kept","author":{"name":"a"}}
        ]}"""
        val r = DiscordJsonImporter().parse(input(text), utc)
        assertEquals(listOf("kept"), r.messages.map { it.body })
        assertEquals(listOf(1, 2, 3), r.errors.map { it.line })
        assertTrue("errors never echo the body", r.errors.none { it.message.contains("no time at all") })
    }
}
