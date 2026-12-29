package com.victorious.comms

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.Inflater
import java.util.zip.ZipInputStream

/**
 * Finds the card JSON inside the two file kinds character cards usually come in, and writes a persona back out as a
 * plain Character Card V2. Pure Kotlin; nothing is saved here, and nothing in a card is run.
 *
 * - PNG cards keep the card as base64 JSON in a text chunk named `chara` (V2) or `ccv3` (V3). `tEXt`, `zTXt` and
 *   `iTXt` chunks are read; the picture itself is ignored.
 * - Zip cards (including `.charx`) are read for one `card.json`, or else the only `.json` entry that is a card.
 *   Other entries (pictures, scripts, anything else) are never read into the persona.
 *
 * Every read is bounded, so a huge or hostile file is refused instead of filling memory.
 */
object CharacterCardFiles {
    const val MAX_JSON_BYTES = 2 * 1024 * 1024
    const val MAX_ZIP_ENTRIES = 200
    private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    /** Card JSON from a PNG card, or null when this is not a PNG or holds no card. A `ccv3` chunk wins over `chara`. */
    fun jsonFromPng(bytes: ByteArray): String? {
        if (bytes.size < 8 || !bytes.copyOfRange(0, 8).contentEquals(PNG_SIGNATURE)) return null
        var pos = 8
        var v2: String? = null
        var v3: String? = null
        while (pos + 12 <= bytes.size) {
            val len = readInt(bytes, pos)
            if (len < 0 || len > bytes.size - pos - 12) return null
            val type = String(bytes, pos + 4, 4, Charsets.ISO_8859_1)
            val data = bytes.copyOfRange(pos + 8, pos + 8 + len)
            if (type == "IEND") break
            val text = when (type) {
                "tEXt" -> textChunk(data)
                "zTXt" -> zTextChunk(data)
                "iTXt" -> iTextChunk(data)
                else -> null
            }
            if (text != null) {
                val (key, value) = text
                when (key) {
                    "chara" -> if (v2 == null) v2 = decodeBase64Json(value)
                    "ccv3" -> if (v3 == null) v3 = decodeBase64Json(value)
                }
            }
            pos += len + 12
        }
        return v3 ?: v2
    }

    /** Card JSON from a zip (or `.charx`) card, or null when no entry is a card. */
    fun jsonFromZip(bytes: ByteArray): String? {
        val candidates = ArrayList<Pair<String, String>>()
        runCatching {
            ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
                var count = 0
                var e = z.nextEntry
                while (e != null) {
                    if (++count > MAX_ZIP_ENTRIES) return null
                    val name = e.name
                    if (!e.isDirectory && !name.contains("..") && name.lowercase().endsWith(".json")) {
                        val body = readBounded(z) ?: return null
                        candidates += name to body.toString(Charsets.UTF_8)
                    }
                    e = z.nextEntry
                }
            }
        }.getOrElse { return null }
        val cards = candidates.filter { CharacterCard.preview(it.second) != null }
        val named = cards.firstOrNull { it.first.substringAfterLast('/').equals("card.json", ignoreCase = true) }
        return named?.second ?: cards.singleOrNull()?.second
    }

    /**
     * A Character Card V2 holding [personaText] as its description, with no instructions, extensions or other
     * fields. Reading it back with [CharacterCard.preview] keeps the text, minus any web links.
     */
    fun exportV2(name: String, personaText: String): String {
        val label = name.trim().ifBlank { "VictorSMS persona" }.take(80)
        val data = JsonObject(
            mapOf(
                "name" to JsonPrimitive(label),
                "description" to JsonPrimitive(personaText.trim()),
                "personality" to JsonPrimitive(""),
                "scenario" to JsonPrimitive(""),
                "first_mes" to JsonPrimitive(""),
                "mes_example" to JsonPrimitive(""),
            ),
        )
        val root = JsonObject(
            mapOf("spec" to JsonPrimitive("chara_card_v2"), "spec_version" to JsonPrimitive("2.0"), "data" to data),
        )
        return root.toString()
    }

    private fun readInt(b: ByteArray, at: Int): Int =
        ((b[at].toInt() and 0xFF) shl 24) or ((b[at + 1].toInt() and 0xFF) shl 16) or
            ((b[at + 2].toInt() and 0xFF) shl 8) or (b[at + 3].toInt() and 0xFF)

    private fun textChunk(d: ByteArray): Pair<String, String>? {
        val z = d.indexOf(0)
        if (z <= 0) return null
        return String(d, 0, z, Charsets.ISO_8859_1) to String(d, z + 1, d.size - z - 1, Charsets.ISO_8859_1)
    }

    private fun zTextChunk(d: ByteArray): Pair<String, String>? {
        val z = d.indexOf(0)
        if (z <= 0 || z + 2 > d.size || d[z + 1].toInt() != 0) return null
        val body = inflate(d.copyOfRange(z + 2, d.size)) ?: return null
        return String(d, 0, z, Charsets.ISO_8859_1) to String(body, Charsets.ISO_8859_1)
    }

    private fun iTextChunk(d: ByteArray): Pair<String, String>? {
        val z = d.indexOf(0)
        if (z <= 0 || z + 3 > d.size) return null
        val compressed = d[z + 1].toInt() == 1
        if (compressed && d[z + 2].toInt() != 0) return null
        var p = z + 3
        val lang = indexOf(d, 0, p)
        if (lang < 0) return null
        val translated = indexOf(d, 0, lang + 1)
        if (translated < 0) return null
        p = translated + 1
        val raw = d.copyOfRange(p, d.size)
        val body = if (compressed) inflate(raw) ?: return null else raw
        return String(d, 0, z, Charsets.ISO_8859_1) to String(body, Charsets.UTF_8)
    }

    private fun indexOf(d: ByteArray, v: Int, from: Int): Int {
        for (i in from until d.size) if (d[i].toInt() == v) return i
        return -1
    }

    private fun ByteArray.indexOf(v: Int): Int = indexOf(this, v, 0)

    private fun inflate(input: ByteArray): ByteArray? {
        val inf = Inflater()
        return try {
            inf.setInput(input)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (!inf.finished()) {
                val n = inf.inflate(buf)
                if (n == 0 && (inf.needsInput() || inf.needsDictionary())) return null
                out.write(buf, 0, n)
                if (out.size() > MAX_JSON_BYTES) return null
            }
            out.toByteArray()
        } catch (_: Exception) {
            null
        } finally {
            inf.end()
        }
    }

    private fun decodeBase64Json(value: String): String? {
        val cleaned = value.filterNot { it.isWhitespace() }
        if (cleaned.length > MAX_JSON_BYTES * 4 / 3 + 4) return null
        val decoded = runCatching { Base64.getDecoder().decode(cleaned) }.getOrNull() ?: return null
        if (decoded.size > MAX_JSON_BYTES) return null
        return decoded.toString(Charsets.UTF_8)
    }

    private fun readBounded(z: ZipInputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = z.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > MAX_JSON_BYTES) return null
        }
        return out.toByteArray()
    }
}
