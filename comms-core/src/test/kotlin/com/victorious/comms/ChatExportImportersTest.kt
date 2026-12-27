package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

/** Signal text exports and Facebook/Instagram Messenger JSON. Every fixture is synthetic (invented names and text), shaped like the real tools' output. */
class ChatExportImportersTest {
    private val utc = ParseOptions(zone = ZoneOffset.UTC)
    private fun input(text: String, name: String) = ImportInput(name, text.toByteArray())

    // ---- Signal: signalbackup-tools --exporttxt ----
    private val sbt = """
[2023-07-10 01:23] <alice> Where are you?
[2023-07-10 01:25] <bob> I'm at the beach.
and it is sunny
[2023-07-10 01:26] *** <bob> sent "Signal-1.jpeg"
[2023-07-10 01:26] *** <alice> started a call
[2023-07-10 01:27] <alice> Come home. You haven't washed the dishes. (Bob: 😮)
""".trimStart()

    @Test fun signalbackupToolsTextKeepsSenderTextAttachmentAndAsksWhoTheOwnerIs() {
        val r = SignalTextImporter().parse(input(sbt, "alice.txt"), utc)
        assertEquals("signal", r.providerGuess)
        assertTrue(r.errors.isEmpty())
        assertEquals(4, r.messages.size)
        assertEquals("alice", r.messages[0].sender)
        assertNull("this format does not say which side the owner is", r.messages[0].direction)
        assertEquals("I'm at the beach.\nand it is sunny", r.messages[1].body)
        assertEquals(Instant.parse("2023-07-10T01:25:00Z").toEpochMilli(), r.messages[1].ts)
        assertEquals(60_000L, r.messages[1].tsPrecisionMs)
        assertEquals("", r.messages[2].body)
        assertEquals("Signal-1.jpeg", r.messages[2].attachments.single().name)
        assertTrue(r.warnings.any { it.contains("1 service lines") })
        assertTrue(r.warnings.any { it.contains("1 messages end with a reaction note") })
        assertTrue(r.warnings.any { it.contains("zone") })
    }

    // ---- Signal: signal-export Markdown ----
    private val md = """
[2019-05-29, 15:04] Me: How is everyone?
[2019-05-29, 15:10] Aya: We're great!
![cat.jpg](media/cat.jpg)
[2019-05-29, 15:20] Jim: I'm not.
[2019-05-29, 15:21] Jim: [notes.pdf](media/notes.pdf)
""".trimStart()

    @Test fun signalExportMarkdownTreatsMeAsOutgoingAndPullsAttachmentLinksOutOfTheText() {
        val r = SignalTextImporter().parse(input(md, "Family.md"), utc)
        assertTrue(r.errors.isEmpty())
        assertEquals(4, r.messages.size)
        assertEquals(Direction.OUT, r.messages[0].direction)
        assertNull(r.messages[1].direction)
        assertEquals("We're great!", r.messages[1].body)
        assertEquals("cat.jpg", r.messages[1].attachments.single().name)
        assertEquals("", r.messages[3].body)
        assertEquals("notes.pdf", r.messages[3].attachments.single().name)
        assertEquals("Family", r.titleGuess)
        assertTrue(r.warnings.any { it.contains("\"Me\"") })
    }

    @Test fun detectionPicksSignalForItsShapesAndLeavesWhatsAppAlone() {
        assertEquals("signal-txt", Importers.detect(input(sbt, "alice.txt")).first().first.id)
        assertEquals("signal-txt", Importers.detect(input(md, "Family.md")).first().first.id)
        // The same bracketed shape with no Signal sign stays a WhatsApp-style log.
        val wa = "[2019-05-29, 15:04] Aya: hi\n[2019-05-29, 15:10] Jim: yo\n"
        assertEquals("whatsapp-txt", Importers.detect(input(wa, "WhatsApp Chat with Aya.txt")).first().first.id)
        val androidWa = "5/29/19, 3:04 PM - Aya: hi\n5/29/19, 3:05 PM - Jim: yo\n"
        assertTrue(Importers.detect(input(androidWa, "chat.txt")).none { it.first.id == "signal-txt" })
    }

    @Test fun badLinesAreErrorsWithLineNumbersAndNeverBlankMessages() {
        val text = "stray first line\n[2023-07-10 01:23] <alice> ok\n[2023-13-45 99:99] <alice> bad time\n[2023-07-10 01:30] <alice>\n"
        val r = SignalTextImporter().parse(input(text, "x.txt"), utc)
        assertEquals(listOf("ok"), r.messages.map { it.body })
        assertEquals(listOf(1, 3, 4), r.errors.map { it.line })
        assertTrue("errors carry no message text", r.errors.none { it.message.contains("ok") })
    }

    @Test fun aZipOfSignalExportsIsReadAndTheMarkdownEntryIsNotSkipped() {
        val zip = Fx.zipOf("Family.md" to md.toByteArray(), "media/cat.jpg" to ByteArray(10))
        val best = Importers.detect(zip).first().first
        assertEquals("zip", best.id)
        val r = best.parse(zip, utc)
        assertEquals(4, r.messages.size)
        assertEquals("signal", r.providerGuess)
    }

    // ---- Messenger / Instagram ----
    // "Café 😀" with each UTF-8 byte written as its own character, as Facebook's older exports do.
    private val messenger = """
{
 "participants": [{"name": "Sam Example"}, {"name": "Alex"}],
 "messages": [
  {"sender_name": "Alex", "timestamp_ms": 1672567500000, "content": "Caf\u00c3\u00a9 \u00f0\u009f\u0098\u0080", "type": "Generic", "reactions": [{"reaction": "x", "actor": "Sam Example"}]},
  {"sender_name": "Sam Example", "timestamp_ms": 1672567440000, "photos": [{"uri": "messages/inbox/samexample_1/photos/1.jpg", "creation_timestamp": 1672567440}], "type": "Generic"},
  {"sender_name": "Sam Example", "timestamp_ms": 1672567380000, "content": "plain ascii", "type": "Generic"},
  {"sender_name": "Sam Example", "timestamp_ms": 1672567320000, "type": "Generic", "is_unsent": true},
  {"sender_name": "Alex", "timestamp_ms": 1672567260000, "type": "Call", "call_duration": 12},
  {"sender_name": "Sam Example", "timestamp_ms": 1672567200000, "share": {"link": "https://example.org/x"}, "type": "Share"},
  {"sender_name": "Sam Example", "timestamp_ms": 1672567199000, "type": "Generic"}
 ],
 "title": "Sam Example",
 "is_still_participant": true,
 "thread_path": "inbox/samexample_1"
}
"""

    @Test fun messengerRepairsTheBrokenEncodingSkipsServiceEntriesAndKeepsAttachmentNames() {
        val r = MessengerJsonImporter().parse(input(messenger, "message_1.json"), utc)
        assertEquals("messenger", r.providerGuess)
        assertEquals("Sam Example", r.titleGuess)
        assertEquals(listOf("Café 😀", "", "plain ascii", "https://example.org/x"), r.messages.map { it.body })
        assertEquals("1.jpg", r.messages[1].attachments.single().name)
        assertEquals(Instant.ofEpochMilli(1672567500000).toEpochMilli(), r.messages[0].ts)
        assertEquals(1L, r.messages[0].tsPrecisionMs)
        assertNull(r.messages[0].direction)
        assertEquals(listOf(7), r.errors.map { it.line })
        assertTrue(r.warnings.any { it.contains("1 calls") })
        assertTrue(r.warnings.any { it.contains("1 unsent") })
        assertTrue(r.warnings.any { it.contains("1 texts used Facebook's broken") })
        assertTrue(r.warnings.any { it.contains("Reactions on 1") })
    }

    @Test fun repairNeverChangesTextThatIsAlreadyCorrectOrNotRepairable() {
        assertEquals("Café", MessengerJsonImporter.repairEncoding("Café"))
        assertEquals("Café", MessengerJsonImporter.repairEncoding("Caf\u00c3\u00a9"))
        assertEquals("日本語", MessengerJsonImporter.repairEncoding("日本語"))
        assertEquals("plain", MessengerJsonImporter.repairEncoding("plain"))
        assertEquals("Ã", MessengerJsonImporter.repairEncoding("Ã"))
    }

    @Test fun instagramFilesAreLabelledByTheirMediaPaths() {
        val ig = messenger.replace("messages/inbox/samexample_1/photos", "your_instagram_activity/messages/inbox/samexample_1/photos")
        assertEquals("instagram", MessengerJsonImporter().parse(input(ig, "message_1.json"), utc).providerGuess)
    }

    @Test fun messengerDetectionBeatsTheGenericJsonReaderAndBrokenJsonIsAnError() {
        assertEquals("messenger-json", Importers.detect(input(messenger, "message_1.json")).first().first.id)
        val r = MessengerJsonImporter().parse(input("""{"messages": [{"sender_name": "A",""", "message_1.json"), utc)
        assertTrue(r.messages.isEmpty())
        assertEquals(1, r.errors.size)
    }

    // ---- through the real engine ----
    @Test fun endToEndSignalAndMessengerAskWhoYouAreAndReimportAddsNothing() {
        val (a, db) = newArchive()
        val e = ImportEngine(a)
        val signal = input(sbt, "alice.txt")
        fun req(f: ImportInput, label: String, self: Set<String>, force: Boolean = false) =
            ImportRequest(f, providerLabel = label, account = "alex", selfSenders = self, force = force, options = utc)
        assertEquals(setOf("alice", "bob"), e.preview(req(signal, "signal", emptySet())).unresolvedSenders.toSet())
        val r = e.commit(req(signal, "signal", setOf("bob")))
        assertEquals(4, r.groups[0].added)
        val conv = a.conversation(r.groups[0].conversation)!!
        assertEquals("signal", conv.provider.lowercase())
        assertEquals(2, a.messages(conv.id, 100).count { it.direction == Direction.OUT })
        val before = db.rows("SELECT COUNT(*) n FROM messages")[0]["n"]
        assertEquals(0, e.commit(req(signal, "signal", setOf("bob"), force = true)).groups[0].added)
        assertEquals(before, db.rows("SELECT COUNT(*) n FROM messages")[0]["n"])

        val m = input(messenger, "message_1.json")
        val mr = e.commit(req(m, "messenger", setOf("Alex")))
        assertEquals(4, mr.groups[0].added)
        assertEquals(0, e.commit(req(m, "messenger", setOf("Alex"), force = true)).groups[0].added)
    }

    @Test fun importsNeverTurnOnAnyGrantOrAutomation() {
        val (a, db) = newArchive()
        val e = ImportEngine(a)
        e.commit(ImportRequest(input(sbt, "alice.txt"), providerLabel = "signal", account = "alex", selfSenders = setOf("bob"), options = utc))
        assertEquals(1L, db.rows("SELECT COUNT(*) n FROM conversations")[0]["n"].toString().toLong())
        assertEquals("every conversation stays closed to assistants", 0L, db.rows("SELECT COUNT(*) n FROM conversations WHERE assistant_access<>0")[0]["n"].toString().toLong())
    }
}
