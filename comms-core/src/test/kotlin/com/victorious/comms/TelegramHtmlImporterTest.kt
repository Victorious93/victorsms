package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

/** Telegram Desktop HTML export. The fixture is synthetic (invented names and text), shaped like Telegram Desktop's markup. */
class TelegramHtmlImporterTest {
    private val utc = ParseOptions(zone = ZoneOffset.UTC)
    private fun input(text: String, name: String = "messages.html") = ImportInput(name, text.toByteArray())

    private val html = """<!DOCTYPE html><html><head><title>Exported Data</title></head><body><div class="page_wrap">
<div class="page_header"><div class="content"><div class="text bold">Alice</div></div></div>
<div class="page_body chat_page"><div class="history">
<div class="message service" id="message-1"><div class="body details">23 December 2020</div></div>
<div class="message default clearfix" id="message10"><div class="body">
<div class="pull_right date details" title="23.12.2020 15:04:05 UTC+01:00">15:04</div>
<div class="from_name">Alice </div>
<div class="text">Hi &amp; hello<br>see <a href="https://example.com/x">this</a> &#39;ok&#39;</div></div></div>
<div class="message default clearfix joined" id="message11"><div class="body">
<div class="pull_right date details" title="23.12.2020 15:05:00 UTC+01:00">15:05</div>
<div class="text">second</div></div></div>
<div class="message default clearfix" id="message12"><div class="body">
<div class="pull_right date details" title="23.12.2020 09:00:00 UTC-05:00">09:00</div>
<div class="from_name">Me</div>
<div class="media_wrap clearfix"><a class="photo_wrap clearfix pull_left" href="photos/photo_1@23-12-2020.jpg"><img/></a></div></div></div>
<div class="message default clearfix" id="message13"><div class="body">
<div class="pull_right date details" title="nonsense">x</div>
<div class="from_name">Bob</div><div class="text">secret body</div></div></div>
</div></div></div></body></html>"""

    @Test fun readsSendersJoinedMessagesTimesAndMedia() {
        val r = TelegramHtmlImporter().parse(input(html), utc)
        assertEquals("telegram", r.providerGuess)
        assertEquals("Alice", r.titleGuess)
        assertEquals(3, r.messages.size)
        assertEquals(1, r.errors.size)
        assertTrue("errors name the id only", r.errors[0].message.contains("Message 13") && !r.errors[0].message.contains("secret"))
        val a = r.messages[0]
        assertEquals("Alice", a.sender)
        assertNull(a.direction)
        assertEquals("Hi & hello\nsee this 'ok'", a.body)
        assertEquals("10", a.providerId)
        assertEquals(Instant.parse("2020-12-23T14:04:05Z").toEpochMilli(), a.ts)
        assertEquals("Alice", r.messages[1].sender)
        assertEquals("second", r.messages[1].body)
        val c = r.messages[2]
        assertEquals("Me", c.sender)
        assertEquals("", c.body)
        assertEquals("photo_1@23-12-2020.jpg", c.attachments.single().name)
        assertEquals(Instant.parse("2020-12-23T14:00:00Z").toEpochMilli(), c.ts)
        assertTrue(r.warnings.any { it.startsWith("1 service entries") })
        assertTrue(r.warnings.any { it.startsWith("1 formatted links") })
    }

    @Test fun missingOffsetAssumesTheChosenZone() {
        val noZone = html.replace(" UTC+01:00", "")
        val r = TelegramHtmlImporter().parse(input(noZone), ParseOptions(zone = ZoneOffset.ofHours(2)))
        assertEquals(Instant.parse("2020-12-23T13:04:05Z").toEpochMilli(), r.messages[0].ts)
        assertTrue(r.warnings.any { it.contains("assumed") })
    }

    @Test fun detectionClaimsTelegramHtmlButNotOtherHtml() {
        assertEquals("telegram-html", Importers.detect(input(html)).first().first.id)
        assertTrue(Importers.detect(input("<html><body><p>hello</p></body></html>", "x.html")).isEmpty())
    }

    @Test fun zipReadsSeveralMessageFilesAndSkipsOtherHtml() {
        val bos = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(bos).use { z ->
            z.putNextEntry(java.util.zip.ZipEntry("ChatExport/messages.html")); z.write(html.toByteArray()); z.closeEntry()
            z.putNextEntry(java.util.zip.ZipEntry("ChatExport/messages2.html")); z.write(html.toByteArray()); z.closeEntry()
            z.putNextEntry(java.util.zip.ZipEntry("ChatExport/css/style.css")); z.write("x".toByteArray()); z.closeEntry()
        }
        val r = ZipImporter().parse(ImportInput("export.zip", bos.toByteArray()), utc)
        assertEquals(6, r.messages.size)
        assertEquals("telegram", r.providerGuess)
    }

    private fun msg(id: String, stamp: String?, from: String?, inner: String, cls: String = "default clearfix") =
        """<div class="message $cls" id="message$id"><div class="body">""" +
            (stamp?.let { """<div class="pull_right date details" title="$it">x</div>""" } ?: "") +
            (from?.let { """<div class="from_name">$it</div>""" } ?: "") + inner + "</div></div>\n"

    private fun page(vararg rows: String) =
        """<div class="page_header"><div class="content"><div class="text bold">Alice</div></div></div><div class="history">""" +
            rows.joinToString("") + "</div>"

    @Test fun anUnreadableOrImpossibleTimeIsReportedByIdAndTheRestIsKept() {
        val text = page(
            msg("1", "31.02.2020 10:00:00 UTC+00:00", "Alice", """<div class="text">hidden one</div>"""),
            msg("2", "23.12.2020 10:00:00 UTC+99:00", "Alice", """<div class="text">hidden two</div>"""),
            msg("3", null, "Alice", """<div class="text">hidden three</div>"""),
            msg("4", "23.12.2020 10:00:00 UTC+00:00", "Alice", """<div class="text">kept</div>"""),
        )
        val r = TelegramHtmlImporter().parse(input(text), utc)
        assertEquals(listOf("kept"), r.messages.map { it.body })
        assertEquals(listOf(1, 2, 3), r.errors.map { it.line })
        assertEquals(
            listOf("Message 1 has no readable time.", "Message 2 has no readable time.", "Message 3 has no readable time."),
            r.errors.map { it.message },
        )
        assertTrue(r.errors.none { it.message.contains("hidden") })
    }

    @Test fun aMessageWithNoSenderAndNoEarlierSenderIsAnErrorNotAGuess() {
        val text = page(
            msg("5", "23.12.2020 10:00:00 UTC+00:00", null, """<div class="text">orphan</div>""", "default clearfix joined"),
            msg("6", "23.12.2020 10:01:00 UTC+00:00", "Bob", """<div class="text">first with a name</div>"""),
        )
        val r = TelegramHtmlImporter().parse(input(text), utc)
        assertEquals(listOf("first with a name"), r.messages.map { it.body })
        assertEquals("Bob", r.messages.single().sender)
        assertEquals(1, r.errors.size)
        assertEquals("Message 5 has no sender and none before it to continue from.", r.errors.single().message)
        assertTrue(!r.errors.single().message.contains("orphan"))
    }

    @Test fun anEmptyTextWithoutMediaIsAnErrorNotABlankMessage() {
        val text = page(
            msg("7", "23.12.2020 10:00:00 UTC+00:00", "Alice", """<div class="text">   </div>"""),
            msg("8", "23.12.2020 10:01:00 UTC+00:00", "Alice", ""),
        )
        val r = TelegramHtmlImporter().parse(input(text), utc)
        assertTrue(r.messages.isEmpty())
        assertEquals(listOf(1, 2), r.errors.map { it.line })
        assertTrue(r.errors.all { it.message.endsWith("has no text and no recognised attachment.") })
    }

    @Test fun emptyInputAndInputWithoutMessageBlocksGiveNoMessagesAndOneError() {
        for (t in listOf("", "<html><body><p>nothing here</p></body></html>")) {
            val r = TelegramHtmlImporter().parse(input(t), utc)
            assertTrue(r.messages.isEmpty())
            assertEquals(listOf(0), r.errors.map { it.line })
            assertEquals("No messages found.", r.errors.single().message)
        }
    }

    @Test fun serviceOnlyFilesGiveNoMessagesAndNoError() {
        val r = TelegramHtmlImporter().parse(input(page(msg("-1", null, null, """<div class="body details">x</div>""", "service"))), utc)
        assertTrue(r.messages.isEmpty())
        assertTrue(r.errors.isEmpty())
        assertTrue(r.warnings.any { it.startsWith("1 service entries") })
    }
}
