package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

/** Google Voice Takeout text threads. The fixture is synthetic (invented names, numbers and text), shaped like the published Takeout markup. */
class GoogleVoiceHtmlImporterTest {
    private val utc = ParseOptions(zone = ZoneOffset.UTC)
    private fun input(text: String, name: String = "Alice - Text - 2021-03-04T12_34_56Z.html") = ImportInput(name, text.toByteArray())

    private val html = """<?xml version="1.0" ?><!DOCTYPE html><html><head><title>Alice</title></head><body><div class="hChatLog hfeed">
<div class="message"><abbr class="dt" title="2021-03-04T12:34:56.789-05:00">Mar 4, 2021, 12:34:56 PM Eastern Time</abbr>: <cite class="sender vcard"><a class="tel" href="tel:+15550100"><abbr class="fn" title="">Alice</abbr></a></cite>: <q>Hi &amp; hello<br>second line &#39;x&#39;</q></div>
<div class="message"><abbr class="dt" title="2021-03-04T17:40:00-05:00">Mar 4, 2021, 5:40:00 PM</abbr>: <cite class="sender vcard"><a class="tel" href="tel:+15550199"><abbr class="fn" title="">Me</abbr></a></cite>: <q>On my way</q></div>
<div class="message"><abbr class="dt" title="garbage">x</abbr>: <q>bad time</q></div>
</div></body></html>"""

    @Test fun readsTextDirectionAndOffsetAwareTimes() {
        val r = GoogleVoiceHtmlImporter().parse(input(html), utc)
        assertEquals("googlevoice", r.providerGuess)
        assertEquals(2, r.messages.size)
        assertEquals(1, r.errors.size)
        assertTrue("errors name the message number only", r.errors[0].message.contains("Message 3") && !r.errors[0].message.contains("bad time"))
        val a = r.messages[0]
        assertEquals("Alice", a.sender)
        assertEquals(Direction.IN, a.direction)
        assertEquals("Hi & hello\nsecond line 'x'", a.body)
        assertEquals(Instant.parse("2021-03-04T17:34:56.789Z").toEpochMilli(), a.ts)
        assertEquals(1L, a.tsPrecisionMs)
        val b = r.messages[1]
        assertEquals(Direction.OUT, b.direction)
        assertEquals(1000L, b.tsPrecisionMs)
        assertEquals("Alice", r.titleGuess)
    }

    @Test fun pictureOnlyMessagesAreLeftOutWithoutAnError() {
        val withPic = html.replace("</div></body>", """<div class="message"><abbr class="dt" title="2021-03-05T10:00:00-05:00">x</abbr>: <cite class="sender vcard"><a class="tel" href="tel:+15550100"><abbr class="fn" title="">Alice</abbr></a></cite>: <img src="pic.jpg" alt="MMS Attachment"/></div>
</div></body>""")
        val r = GoogleVoiceHtmlImporter().parse(input(withPic), utc)
        assertEquals(2, r.messages.size)
        assertEquals("only the bad-time message is an error", 1, r.errors.size)
        assertTrue(r.warnings.any { it.startsWith("1 picture or media message") })
    }

    @Test fun detectionClaimsGoogleVoiceButNotOtherText() {
        assertEquals("google-voice-html", Importers.detect(input(html)).first().first.id)
        assertTrue(Importers.detect(input("<html><body><p>hello</p></body></html>", "x.html")).isEmpty())
    }

    @Test fun zipReadsTextThreadsAndSkipsOtherHtml() {
        val bos = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(bos).use { z ->
            z.putNextEntry(java.util.zip.ZipEntry("Takeout/Voice/Calls/Alice - Text - 2021-03-04T12_34_56Z.html")); z.write(html.toByteArray()); z.closeEntry()
            z.putNextEntry(java.util.zip.ZipEntry("Takeout/Voice/Calls/Bob - Missed - 2021.html")); z.write("<html/>".toByteArray()); z.closeEntry()
        }
        val r = ZipImporter().parse(ImportInput("takeout.zip", bos.toByteArray()), utc)
        assertEquals(2, r.messages.size)
        assertEquals("googlevoice", r.providerGuess)
    }

    @Test fun importIsSavedAndReimportAddsNothing() {
        val (a, _) = newArchive()
        val e = ImportEngine(a)
        val req = ImportRequest(input(html), providerLabel = "googlevoice", account = "don", options = utc)
        assertEquals(2, e.commit(req).groups[0].added)
        assertEquals(0, e.commit(req.copy(force = true)).groups[0].added)
    }
}
