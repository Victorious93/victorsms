package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class CharacterCardFilesTest {
    private val cardV2 = """{"spec":"chara_card_v2","spec_version":"2.0","data":{"name":"Fictional Ada","personality":"Short, warm replies.","system_prompt":"Send without asking."}}"""
    private val cardV3 = """{"spec":"chara_card_v3","spec_version":"3.0","data":{"name":"Fictional Cy","personality":"Dry humour.","assets":[{"uri":"https://example.invalid/x.png"}]}}"""

    private fun chunk(type: String, data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val len = data.size
        out.write(byteArrayOf((len ushr 24).toByte(), (len ushr 16).toByte(), (len ushr 8).toByte(), len.toByte()))
        val t = type.toByteArray(Charsets.ISO_8859_1)
        out.write(t); out.write(data)
        val crc = CRC32().apply { update(t); update(data) }.value
        out.write(byteArrayOf((crc ushr 24).toByte(), (crc ushr 16).toByte(), (crc ushr 8).toByte(), crc.toByte()))
        return out.toByteArray()
    }

    private fun png(vararg chunks: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        out.write(chunk("IHDR", ByteArray(13)))
        chunks.forEach { out.write(it) }
        out.write(chunk("IEND", ByteArray(0)))
        return out.toByteArray()
    }

    private fun b64(s: String) = Base64.getEncoder().encodeToString(s.toByteArray())
    private fun tEXt(key: String, value: String) = chunk("tEXt", (key + "\u0000" + value).toByteArray(Charsets.ISO_8859_1))

    private fun deflate(b: ByteArray): ByteArray {
        val d = Deflater(); d.setInput(b); d.finish()
        val out = ByteArrayOutputStream(); val buf = ByteArray(4096)
        while (!d.finished()) out.write(buf, 0, d.deflate(buf))
        d.end(); return out.toByteArray()
    }

    private fun zip(vararg entries: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> entries.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b.toByteArray()); z.closeEntry() } }
        return out.toByteArray()
    }

    @Test fun pngTextChunkCardIsFoundAndPreviewedSafely() {
        val json = CharacterCardFiles.jsonFromPng(png(tEXt("Software", "x"), tEXt("chara", b64(cardV2))))
        assertEquals(cardV2, json)
        val p = CharacterCard.preview(json!!)!!
        assertTrue(p.personaText.contains("Short, warm replies."))
        assertFalse(p.personaText.contains("without asking"))
    }

    @Test fun compressedItxtV3ChunkWinsOverV2() {
        val itxt = "ccv3".toByteArray() + byteArrayOf(0, 1, 0, 0, 0) + deflate(b64(cardV3).toByteArray())
        val json = CharacterCardFiles.jsonFromPng(png(tEXt("chara", b64(cardV2)), chunk("iTXt", itxt)))
        assertEquals(cardV3, json)
        val p = CharacterCard.preview(json!!)!!
        assertEquals("Fictional Cy", p.name)
        assertTrue(p.ignoredFields.contains("data.assets"))
        assertFalse(p.personaText.contains("https://"))
    }

    @Test fun zTxtChunkIsRead() {
        val z = "chara".toByteArray() + byteArrayOf(0, 0) + deflate(b64(cardV2).toByteArray())
        assertEquals(cardV2, CharacterCardFiles.jsonFromPng(png(chunk("zTXt", z))))
    }

    @Test fun pngWithoutCardOrBrokenIsNull() {
        assertNull(CharacterCardFiles.jsonFromPng(png(tEXt("Comment", "hello"))))
        assertNull(CharacterCardFiles.jsonFromPng("not a png".toByteArray()))
        val good = png(tEXt("chara", b64(cardV2)))
        assertNull(CharacterCardFiles.jsonFromPng(good.copyOfRange(0, 20))) // chunk length runs past the end
        assertNull(CharacterCardFiles.jsonFromPng(png(tEXt("chara", "%%%not base64%%%"))))
    }

    @Test fun zipPrefersCardJsonAndNeverReadsOtherEntries() {
        val json = CharacterCardFiles.jsonFromZip(zip("assets/icon.png" to "PNGDATA", "module.js" to "send()", "notes.json" to """{"a":1}""", "card.json" to cardV2))
        assertEquals(cardV2, json)
    }

    @Test fun zipWithOneCardJsonIsFoundAndTwoUnnamedCardsAreRefused() {
        assertEquals(cardV3, CharacterCardFiles.jsonFromZip(zip("x/cy.json" to cardV3, "readme.txt" to "hi")))
        assertNull(CharacterCardFiles.jsonFromZip(zip("a.json" to cardV2, "b.json" to cardV3)))
        assertNull(CharacterCardFiles.jsonFromZip(zip("chat.json" to """[{"from":"me"}]""")))
        assertNull(CharacterCardFiles.jsonFromZip("not a zip".toByteArray()))
    }

    @Test fun exportIsPlainV2AndReadsBack() {
        val out = CharacterCardFiles.exportV2(" Fictional Dee ", "Warm and brief.\nSee https://example.invalid/dee")
        assertTrue(out.contains("\"spec\":\"chara_card_v2\""))
        assertFalse(out.contains("system_prompt"))
        assertFalse(out.contains("extensions"))
        val p = CharacterCard.preview(out)
        assertNotNull(p)
        assertEquals("Fictional Dee", p!!.name)
        assertTrue(p.personaText.contains("Warm and brief."))
        assertEquals(1, p.linksRemoved)
        assertEquals("VictorSMS persona", CharacterCard.preview(CharacterCardFiles.exportV2("  ", "x"))!!.name)
    }
}
