package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

/** Telegram Desktop JSON export. Every fixture below is synthetic (invented names, ids and text), shaped like a real export. */
class TelegramJsonImporterTest {
    private val utc = ParseOptions(zone = ZoneOffset.UTC)
    private fun input(text: String, name: String = "result.json") = ImportInput(name, text.toByteArray())
    private fun parse(text: String, o: ParseOptions = utc) = TelegramJsonImporter().parse(input(text), o)

    private val chat = """
{
 "name": "Sam Example",
 "type": "personal_chat",
 "id": 4242,
 "messages": [
  {"id": 1, "type": "service", "date": "2023-01-01T10:00:00", "date_unixtime": "1672567200", "actor": "Sam Example", "actor_id": "user1", "action": "phone_call", "duration_seconds": 30, "text": "", "text_entities": []},
  {"id": 2, "type": "message", "date": "2023-01-01T10:01:00", "date_unixtime": "1672567260", "from": "Sam Example", "from_id": "user1", "text": "Hello there", "text_entities": [{"type": "plain", "text": "Hello there"}]},
  {"id": 3, "type": "message", "date": "2023-01-01T10:02:00", "date_unixtime": "1672567320", "from": "Alex", "from_id": "user2", "text": ["see ", {"type": "link", "text": "https://example.org/a"}, " and ", {"type": "text_link", "text": "this", "href": "https://example.org/b"}, {"type": "bold", "text": "!"}], "text_entities": []},
  {"id": 4, "type": "message", "date": "2023-01-01T10:03:00", "date_unixtime": "1672567380", "from": "Sam Example", "from_id": "user1", "photo": "photos/photo_1@01-01-2023_10-03-00.jpg", "photo_file_size": 12345, "width": 800, "height": 600, "text": "", "text_entities": []},
  {"id": 5, "type": "message", "date": "2023-01-01T10:04:00", "date_unixtime": "1672567440", "from": "Alex", "from_id": "user2", "photo": "(File not included. Change data exporting settings to download.)", "text": "look", "text_entities": []},
  {"id": 6, "type": "message", "date": "2023-01-01T10:05:00", "date_unixtime": "1672567500", "from": "Sam Example", "from_id": "user1", "file": "voice_messages/audio_1.ogg", "media_type": "voice_message", "mime_type": "audio/ogg", "file_size": 999, "duration_seconds": 3, "text": "", "text_entities": []}
 ]
}
"""

    @Test fun readsSenderTextExactTimeAndTelegramId() {
        val r = parse(chat)
        assertEquals("telegram-json", r.importerId)
        assertEquals("telegram", r.providerGuess)
        assertEquals("Sam Example", r.titleGuess)
        assertTrue(r.errors.isEmpty())
        assertEquals(5, r.messages.size)
        val m = r.messages[0]
        assertEquals("Sam Example", m.sender)
        assertEquals("Hello there", m.body)
        assertEquals("2", m.providerId)
        assertNull("the export never says which side the owner is", m.direction)
        assertEquals(Instant.parse("2023-01-01T10:01:00Z").toEpochMilli(), m.ts)
        assertEquals(1000L, m.tsPrecisionMs)
    }

    @Test fun exactUnixTimeWinsOverTheZonelessLocalDate() {
        val r = parse(chat, ParseOptions(zone = ZoneOffset.ofHours(-8)))
        assertEquals(Instant.parse("2023-01-01T10:01:00Z").toEpochMilli(), r.messages[0].ts)
        assertTrue("no zone was assumed, so no zone warning", r.warnings.none { it.contains("zone") })
    }

    @Test fun formattedTextIsJoinedAndDroppedLinkTargetsAreReported() {
        val r = parse(chat)
        assertEquals("see https://example.org/a and this!", r.messages[1].body)
        assertTrue(r.warnings.any { it.contains("1 formatted links") })
    }

    @Test fun serviceEntriesAreCountedAndSkipped() {
        val r = parse(chat)
        assertTrue(r.warnings.any { it.contains("1 service entries") })
        assertTrue(r.messages.none { it.providerId == "1" })
    }

    @Test fun dateWithoutUnixTimeFallsBackToTheChosenZoneAndSaysSo() {
        val text = """{"name":"S","type":"personal_chat","messages":[{"id":9,"type":"message","date":"2023-01-01T10:00:00","from":"S","text":"hi"}]}"""
        val r = parse(text, ParseOptions(zone = ZoneOffset.ofHours(-5)))
        assertEquals(Instant.parse("2023-01-01T15:00:00Z").toEpochMilli(), r.messages[0].ts)
        assertTrue(r.warnings.any { it.contains("zone was assumed") })
    }

    @Test fun mediaOnlyMessagesKeepAttachmentMetadataAndNeverGetAnInventedBody() {
        val r = parse(chat)
        val photo = r.messages[2]
        assertEquals("", photo.body)
        assertEquals(listOf(AttachmentMeta("photo_1@01-01-2023_10-03-00.jpg", "image/jpeg", 12345L)), photo.attachments)
        val notExported = r.messages[3]
        assertEquals("look", notExported.body)
        assertNull("a placeholder sentence is not a file name", notExported.attachments.single().name)
        val voice = r.messages[4]
        assertEquals("", voice.body)
        assertEquals(AttachmentMeta("audio_1.ogg", "audio/ogg", 999L), voice.attachments.single())
    }

    @Test fun aMessageWithNoTextAndNoMediaIsAnErrorNotABlankMessage() {
        val text = """{"name":"S","type":"personal_chat","messages":[
            {"id":1,"type":"message","date_unixtime":"1672567260","from":"S","text":""},
            {"id":2,"type":"message","date_unixtime":"1672567261","from":"S","text":"ok"},
            {"id":3,"type":"message","from":"S","text":"no time"},
            {"id":4,"type":"weird","date_unixtime":"1672567262","text":"x"},
            7]}"""
        val r = parse(text)
        assertEquals(listOf("ok"), r.messages.map { it.body })
        assertEquals(listOf(1, 3, 4, 5), r.errors.map { it.line })
    }

    @Test fun aWholeAccountExportIsRefusedInsteadOfMergingChatsIntoOne() {
        val r = parse("""{"about":"x","chats":{"list":[{"name":"A","type":"personal_chat","id":1,"messages":[]}]}}""")
        assertTrue(r.messages.isEmpty())
        assertTrue(r.errors.single().message.contains("one chat at a time"))
    }

    @Test fun brokenJsonReportsAnErrorInsteadOfThrowing() {
        val r = parse("""{"messages": [{"id": 1,""")
        assertTrue(r.messages.isEmpty())
        assertEquals(1, r.errors.size)
    }

    @Test fun detectionPrefersTelegramOverTheGenericJsonReaderAndLeavesOtherJsonAlone() {
        assertEquals("telegram-json", Importers.detect(input(chat)).first().first.id)
        val generic = input("""{"messages":[{"date":"2026-01-05T12:00:00Z","body":"yo","direction":"outgoing"}]}""", "c.json")
        assertTrue(Importers.detect(generic).none { it.first.id == "telegram-json" })
    }

    @Test fun aTelegramZipWithMediaFoldersImportsTheChatAndOnlyCountsTheMedia() {
        val zip = Fx.zipOf("result.json" to chat.toByteArray(), "photos/photo_1.jpg" to ByteArray(10), "voice_messages/audio_1.ogg" to ByteArray(10))
        val best = Importers.detect(zip).first().first
        assertEquals("zip", best.id)
        val r = best.parse(zip, utc)
        assertEquals(5, r.messages.size)
        assertEquals("telegram", r.providerGuess)
    }

    @Test fun endToEndTheOwnerIsAskedWhoTheyAreAndReimportAddsNothing() {
        val (a, db) = newArchive()
        val e = ImportEngine(a)
        val file = input(chat)
        fun req(self: Set<String> = emptySet(), force: Boolean = false) =
            ImportRequest(file, providerLabel = "Telegram", account = "alex", selfSenders = self, force = force, options = utc)
        val blocked = e.preview(req())
        assertEquals(setOf("Sam Example", "Alex"), blocked.unresolvedSenders.toSet())
        val r = e.commit(req(setOf("Alex")))
        assertEquals(5, r.groups[0].added)
        val conv = a.conversation(r.groups[0].conversation)!!
        assertEquals("telegram", conv.provider.lowercase())
        val msgs = a.messages(conv.id, 100)
        assertEquals(2, msgs.count { it.direction == Direction.OUT })
        assertEquals(2, msgs.count { it.body.isEmpty() })
        val before = db.rows("SELECT COUNT(*) n FROM messages")[0]["n"]
        val forced = e.commit(req(setOf("Alex"), force = true))
        assertEquals(0, forced.groups[0].added)
        assertNotNull(forced.groups[0])
        assertEquals(before, db.rows("SELECT COUNT(*) n FROM messages")[0]["n"])
    }
}
