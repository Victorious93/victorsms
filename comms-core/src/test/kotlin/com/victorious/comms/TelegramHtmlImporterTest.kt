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
}
