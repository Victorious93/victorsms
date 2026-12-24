package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

/** Skype messages.json. The fixture is synthetic (invented names and text), shaped like Skype's documented export. */
class SkypeJsonImporterTest {
    private val utc = ParseOptions(zone = ZoneOffset.UTC)
    private fun input(text: String) = ImportInput("messages.json", text.toByteArray())

    private val doc = """{"userId":"8:live:me","exportDate":"2026-12-23T10:00:00Z","conversations":[{"id":"8:live:alice","displayName":"Alice A","MessageList":[
  {"id":"1","originalarrivaltime":"2020-12-23T14:24:05.123Z","messagetype":"RichText","displayName":"Alice A","from":"8:live:alice","content":"Hi <b>you</b>&lt;3<br/>Tom &amp; Jerry"},
  {"id":"2","originalarrivaltime":"2020-12-23T14:25:00.000Z","messagetype":"Text","displayName":"Me","from":"8:live:me","content":"<quote author=\"x\">old</quote>reply"},
  {"id":"3","originalarrivaltime":"2020-12-23T14:26:00.000Z","messagetype":"RichText/UriObject","displayName":"Me","from":"8:live:me","content":"<URIObject/>"},
  {"id":"4","originalarrivaltime":"2020-12-23T14:27:00.000Z","messagetype":"Event/Call","from":"8:live:me","content":"<ended/>"},
  {"id":"5","originalarrivaltime":"yesterday","messagetype":"Text","from":"8:live:me","content":"secret body"}
]}]}"""

    @Test fun readsTextStripsMarkupNotesMediaAndSkipsEvents() {
        val r = SkypeJsonImporter().parse(input(doc), utc)
        assertEquals("skype", r.providerGuess)
        assertEquals("Alice A", r.titleGuess)
        assertEquals(3, r.messages.size)
        assertEquals(1, r.errors.size)
        assertTrue(r.errors.none { it.message.contains("secret") })
        val a = r.messages[0]
        assertEquals("Alice A", a.sender)
        assertNull(a.direction)
        assertEquals("Hi you<3\nTom & Jerry", a.body)
        assertEquals(1608733445123L, a.ts)
        assertEquals("1", a.providerId)
        assertEquals("reply", r.messages[1].body)
        assertEquals("Picture", r.messages[2].attachments.single().name)
        assertTrue(r.warnings.any { it.startsWith("1 calls") })
    }

    @Test fun refusesWholeAccountFiles() {
        val two = """{"userId":"u","conversations":[{"MessageList":[]},{"MessageList":[]}]}"""
        val r = SkypeJsonImporter().parse(input(two), utc)
        assertEquals(0, r.messages.size)
        assertTrue(r.errors.single().message.contains("2 conversations"))
    }

    @Test fun badInputFailsWithoutMessages() {
        fun parse(text: String) = SkypeJsonImporter().parse(input(text), utc)
        assertTrue(parse("[nope").errors.single().message.startsWith("Not valid JSON"))
        assertTrue(parse("[]").errors.single().message.contains("Unexpected JSON shape"))
        assertTrue(parse("""{"userId":"u"}""").errors.single().message.contains("No conversations array"))
        assertTrue(parse("""{"conversations":[]}""").errors.single().message.contains("No conversation found"))
        assertTrue(parse("""{"conversations":[1]}""").errors.single().message.contains("No conversation found"))
        assertTrue(parse("""{"conversations":[{"id":"x"}]}""").errors.single().message.contains("No MessageList"))
        assertTrue(listOf("[nope", "[]", """{"conversations":[]}""").all { parse(it).messages.isEmpty() })
    }

    @Test fun badEntriesAreReportedByPositionAndTheRestIsKept() {
        val text = """{"conversations":[{"MessageList":[
  7,
  {"id":"1","originalarrivaltime":"2020-12-23T14:24:05.000Z","messagetype":"Text","from":"8:live:a","content":"<br/>"},
  {"id":"2","originalarrivaltime":"2020-12-23T14:25:05.000Z","messagetype":"Text","from":"8:live:a","content":"kept"}
]}]}"""
        val r = SkypeJsonImporter().parse(input(text), utc)
        assertEquals(listOf("kept"), r.messages.map { it.body })
        assertEquals(listOf(1, 2), r.errors.map { it.line })
        assertEquals("Element is not an object.", r.errors[0].message)
        assertEquals("Message has no text.", r.errors[1].message)
    }

    @Test fun sniffClaimsSkypeAndNotOtherJson() {
        assertTrue(SkypeJsonImporter().sniff(input(doc)) >= 90)
        assertEquals(0, SkypeJsonImporter().sniff(input("""{"messages":[{"sender_name":"a","timestamp_ms":1}]}""")))
        assertEquals("skype-json", Importers.detect(input(doc)).first().first.id)
    }
}
