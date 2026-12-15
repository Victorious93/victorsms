package com.victorious.comms

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/*
 * More chat-export readers (Victorious Framework, 15 December 2026). Written from the published output shape of each
 * export; no third-party code is copied or linked. Signal's own encrypted .backup files are NOT read (see SignalTextImporter).
 */

/**
 * Signal chats exported as plain text by two tools that read Signal's data on your own computer:
 *  - signalbackup-tools "--exporttxt" (one file per chat): "[2023-07-10 01:23] <alice> Where are you?", attachment lines
 *    "[2023-07-10 01:26] *** <bob> sent "Signal-1.jpeg"" and other "***" service lines.
 *  - signal-export (sigexport) Markdown (one file per chat): "[2019-05-29, 15:04] Me: How is everyone?", where "Me" is the tool's
 *    own marker for messages you sent, and attachments are Markdown links on their own line.
 * Signal does not say which side the owner is in the first format, so the owner is asked (nothing is guessed). In the Markdown
 * format only the sender "Me" is read as sent by you. Times carry no zone (the chosen zone is assumed) and are minute-exact.
 * Message bodies are never logged; errors name only line numbers.
 */
class SignalTextImporter : Importer {
    override val id = "signal-txt"
    override val label = "Signal chat exported as text (signalbackup-tools .txt or signal-export .md)"

    private val txt = Regex("""^\[(\d{4}-\d{2}-\d{2})[ T](\d{1,2}:\d{2})(?::\d{2})?]\s+(.*)$""")
    private val md = Regex("""^\[(\d{4}-\d{2}-\d{2}),\s+(\d{1,2}:\d{2})]\s+(.*)$""")
    private val angle = Regex("""^<([^>]*)>\s?(.*)$""")
    private val sentFile = Regex("""^\*\*\*\s+<([^>]*)>\s+sent\s+"(.*)"\s*$""")
    private val mdLink = Regex("""^!?\[([^\]]*)]\(([^)]*)\)$""")
    private val reaction = Regex("""\s\([^()\n]{1,40}: [^()\n]{1,16}\)$""")

    private fun txtCount(lines: List<String>) = lines.count { l -> txt.matchEntire(l)?.groupValues?.get(3)?.let { angle.matches(it) || it.startsWith("***") } == true }
    private fun mdCount(lines: List<String>) = lines.count { md.matches(it) }

    override fun sniff(input: ImportInput): Int {
        val lines = input.text.lineSequence().take(60).toList()
        val t = txtCount(lines)
        if (t >= 2 || (t == 1 && lines.size <= 3)) return 93
        val m = mdCount(lines)
        if (m >= 2) {
            // The same shape is also an ISO-dated WhatsApp export. Claim it only on a Signal-specific sign.
            val signalSign = input.name.contains("signal", ignoreCase = true) ||
                lines.any { l -> md.matchEntire(l)?.groupValues?.get(3)?.startsWith("Me: ") == true } ||
                lines.any { mdLink.matches(it.trim()) }
            if (signalSign) return 88
        }
        return 0
    }

    override fun parse(input: ImportInput, options: ParseOptions): ParseResult {
        val warnings = ArrayList<String>()
        val errors = ArrayList<ParseError>()
        val lines = input.text.split("\n").map { it.trimEnd('\r') }
        val msgs = ArrayList<RawMessage>()
        var current: RawMessage? = null
        var markdown = false
        var service = 0
        var zoneAssumed = false
        var reactionSuffixes = 0
        fun flush() { current?.let { msgs.add(it) }; current = null }
        lines.forEachIndexed { idx, line ->
            val line1 = idx + 1
            val t = txt.matchEntire(line)
            val m = if (t == null) md.matchEntire(line) else null
            val head = t ?: m
            if (head == null) {
                val c = current
                if (c != null) current = c.copy(body = c.body + "\n" + line)
                else if (line.isNotBlank()) errors.add(ParseError(line1, "Line has no timestamp and no message above it; each message needs a date and time."))
                return@forEachIndexed
            }
            flush()
            val rest = head.groupValues[3]
            val ts = Timestamps.parse(head.groupValues[1] + " " + head.groupValues[2], options.zone, DateOrder.MDY)
            if (ts == null) { errors.add(ParseError(line1, "Unreadable timestamp.")); return@forEachIndexed }
            if (ts.zoneAssumed) zoneAssumed = true
            if (t != null) {
                sentFile.matchEntire(rest)?.let { f ->
                    current = RawMessage(f.groupValues[1].trim(), null, "", ts.ms, ts.precisionMs, attachments = listOf(AttachmentMeta(f.groupValues[2].takeIf { it.isNotBlank() }, null, null)), sourceLine = line1)
                    return@forEachIndexed
                }
                val a = angle.matchEntire(rest)
                if (a == null) { service++; return@forEachIndexed }
                current = RawMessage(a.groupValues[1].trim(), null, a.groupValues[2], ts.ms, ts.precisionMs, sourceLine = line1)
            } else {
                markdown = true
                val cut = rest.indexOf(": ")
                if (cut <= 0) { service++; return@forEachIndexed }
                val sender = rest.substring(0, cut).trim()
                current = RawMessage(sender, if (sender == ME) Direction.OUT else null, rest.substring(cut + 2), ts.ms, ts.precisionMs, sourceLine = line1)
            }
        }
        flush()
        // Markdown attachments are links on their own line; keep them as attachment names and out of the text.
        val finished = msgs.mapNotNull { r ->
            val out: RawMessage
            if (markdown) {
                val atts = ArrayList<AttachmentMeta>(r.attachments)
                val kept = r.body.split("\n").filter { l ->
                    val g = mdLink.matchEntire(l.trim())
                    if (g != null) { atts.add(AttachmentMeta(g.groupValues[1].takeIf { it.isNotBlank() } ?: g.groupValues[2].substringAfterLast('/').takeIf { it.isNotBlank() }, null, null)); false } else true
                }
                out = r.copy(body = kept.joinToString("\n").trim('\n'), attachments = atts)
            } else {
                out = r.copy(body = r.body.trimEnd('\n'))
                if (out.body.isNotEmpty() && reaction.containsMatchIn(out.body.lines().last())) reactionSuffixes++
            }
            if (out.body.isBlank() && out.attachments.isEmpty()) {
                errors.add(ParseError(out.sourceLine, "Message has no text and no attachment."))
                null
            } else out
        }
        if (zoneAssumed) warnings.add("Signal's text export carries no time zone; ${options.zone} was assumed. Times are exact to the minute only.")
        if (service > 0) warnings.add("$service service lines (calls, group changes, safety-number notices) were skipped.")
        if (markdown && finished.any { it.direction == Direction.OUT }) warnings.add("Lines written as \"Me\" are treated as sent by you, because that is how signal-export marks them.")
        if (reactionSuffixes > 0) warnings.add("$reactionSuffixes messages end with a reaction note such as (Name: emoji) that the exporter adds; it stays in the text because it cannot be told apart from what was written.")
        if (finished.any { it.attachments.isNotEmpty() }) warnings.add("Attachments are listed by name only; the files themselves are not imported.")
        val title = if (markdown) input.name.substringBeforeLast('.').trim().takeIf { it.isNotEmpty() && !it.equals("chat", true) } else null
        return ParseResult(id, "signal", null, finished, errors, warnings, titleGuess = title)
    }

    private companion object { const val ME = "Me" }
}

/**
 * Facebook Messenger and Instagram direct-message exports from "Download your information" in JSON format
 * (one file per thread chunk: message_1.json, message_2.json ...): {"participants":[{"name":..}], "messages":[{"sender_name",
 * "timestamp_ms","content", "photos"/"videos"/"audio_files"/"files"/"gifs"/"sticker", "share", "reactions", "is_unsent", ...}], "title", "thread_path"}.
 * Messages are stored newest first; the engine orders them by time. Older exports write each UTF-8 byte of accented letters and
 * emoji as a separate character (for example "Ã©" for é); text that decodes cleanly as UTF-8 after undoing that is repaired, anything
 * else is left exactly as written. Calls, group changes and unsent messages are counted and skipped. The file does not say which
 * participant is the owner, so the owner is asked. Instagram files use the same shape and are labelled "instagram" only when the
 * file mentions instagram in its media paths; otherwise "messenger".
 */
class MessengerJsonImporter : Importer {
    override val id = "messenger-json"
    override val label = "Facebook Messenger / Instagram messages (JSON, Download your information)"
    private val json = Json { isLenient = false }

    override fun sniff(input: ImportInput): Int {
        val head = input.text.take(12000)
        if (!head.trimStart().startsWith("{") || !head.contains("\"messages\"")) return 0
        val sender = head.contains("\"sender_name\"")
        val time = head.contains("\"timestamp_ms\"")
        return when {
            sender && time && head.contains("\"participants\"") -> 94
            sender && time -> 85
            else -> 0
        }
    }

    override fun parse(input: ImportInput, options: ParseOptions): ParseResult {
        val warnings = ArrayList<String>()
        val errors = ArrayList<ParseError>()
        val provider = if (input.text.take(20000).contains("instagram", ignoreCase = true)) "instagram" else "messenger"
        fun fail(message: String) = ParseResult(id, provider, null, emptyList(), errors + ParseError(0, message), warnings)
        val root = try { json.parseToJsonElement(input.text) } catch (e: Exception) { return fail("Not valid JSON: ${e.message?.take(120)}") }
        val obj = root as? JsonObject ?: return fail("Unexpected JSON shape; expected one exported thread file such as message_1.json.")
        val array = obj["messages"] as? JsonArray ?: return fail("No messages array found.")
        val msgs = ArrayList<RawMessage>()
        var service = 0
        var unsent = 0
        var repaired = 0
        var reactions = 0
        fun fix(s: String): String { val f = repairEncoding(s); if (f != s) repaired++; return f }
        array.forEachIndexed { idx, el ->
            val line = idx + 1
            val o = el as? JsonObject
            if (o == null) { errors.add(ParseError(line, "Element is not an object.")); return@forEachIndexed }
            val type = o.str("type")
            if (o.prim("call_duration") != null || type == "Call" || type == "Subscribe" || type == "Unsubscribe") { service++; return@forEachIndexed }
            if (o.prim("is_unsent") == "true") { unsent++; return@forEachIndexed }
            val sender = o.str("sender_name")?.let { fix(it) }?.trim()
            if (sender.isNullOrEmpty()) { errors.add(ParseError(line, "Message has no sender.")); return@forEachIndexed }
            val ms = o.prim("timestamp_ms")?.toLongOrNull()
            if (ms == null || ms < 100_000_000_000L) { errors.add(ParseError(line, "Unreadable timestamp.")); return@forEachIndexed }
            var body = o.str("content")?.let { fix(it) }.orEmpty()
            val atts = ArrayList<AttachmentMeta>()
            for (key in MEDIA_KEYS) (o[key] as? JsonArray)?.forEach { a -> (a as? JsonObject)?.str("uri")?.let { atts.add(AttachmentMeta(it.substringAfterLast('/').takeIf { n -> n.isNotBlank() }, null, null)) } }
            (o["sticker"] as? JsonObject)?.str("uri")?.let { atts.add(AttachmentMeta(it.substringAfterLast('/').takeIf { n -> n.isNotBlank() }, null, null)) }
            if (body.isEmpty()) (o["share"] as? JsonObject)?.str("link")?.let { body = it }
            if (o["reactions"] is JsonArray) reactions++
            if (body.isEmpty() && atts.isEmpty()) { errors.add(ParseError(line, "Message has no text and no recognised attachment.")); return@forEachIndexed }
            msgs.add(RawMessage(sender, null, body, ms, 1, attachments = atts, sourceLine = line))
        }
        if (service > 0) warnings.add("$service calls and group changes were skipped.")
        if (unsent > 0) warnings.add("$unsent unsent messages (no text in the export) were skipped.")
        if (repaired > 0) warnings.add("$repaired texts used Facebook's broken character encoding and were repaired.")
        if (reactions > 0) warnings.add("Reactions on $reactions messages are not imported.")
        if (msgs.any { it.attachments.isNotEmpty() }) warnings.add("Attachments are listed by name only; the files themselves are not imported.")
        val title = obj.str("title")?.let { fix(it) }?.trim()?.takeIf { it.isNotEmpty() }
        return ParseResult(id, provider, null, msgs, errors, warnings, titleGuess = title)
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.prim(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

    companion object {
        private val MEDIA_KEYS = listOf("photos", "videos", "audio_files", "files", "gifs")

        /** Undoes "UTF-8 bytes written as Latin-1 code points"; returns [s] unchanged unless that decodes cleanly as UTF-8. */
        fun repairEncoding(s: String): String {
            if (s.all { it.code < 0x80 } || s.any { it.code > 0xFF }) return s
            val bytes = ByteArray(s.length) { s[it].code.toByte() }
            return try {
                Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
            } catch (e: CharacterCodingException) { s }
        }
    }
}

/**
 * Google Voice text threads from Google Takeout (Voice/Calls/"Name - Text - 2021-03-04T12_34_56Z.html", 15 December 2026).
 * Written from the published shape of the file: one `<div class="message">` per text with `<abbr class="dt" title="ISO time with offset">`,
 * `<cite class="sender vcard"><a class="tel" href="tel:+number"><abbr class="fn">Name</abbr></a></cite>` and `<q>text</q>`.
 * Takeout labels your own messages "Me", which is read as sent by you. The time carries its offset, so no zone is assumed.
 * Read with regular expressions, not an XML parser, so there is no entity or DTD handling to attack. Bodies are never logged;
 * errors name the message number only. Not checked against a real Takeout export.
 */
class GoogleVoiceHtmlImporter : Importer {
    override val id = "google-voice-html"
    override val label = "Google Voice text thread (Google Takeout .html)"

    private val message = Regex("""<div\s+class="message"[^>]*>(.*?)</div>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val dt = Regex("""<abbr\s+class="dt"\s+title="([^"]*)"""", RegexOption.IGNORE_CASE)
    private val tel = Regex("""<a\s+class="tel"\s+href="tel:([^"]*)"""", RegexOption.IGNORE_CASE)
    private val fn = Regex("""<abbr\s+class="fn"[^>]*>(.*?)</abbr>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val q = Regex("""<q>(.*?)</q>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val media = Regex("""<(img|audio|video)\b""", RegexOption.IGNORE_CASE)
    private val br = Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE)
    private val tag = Regex("""<[^>]*>""")
    private val numeric = Regex("""&#(x[0-9a-fA-F]{1,6}|\d{1,7});""")

    override fun sniff(input: ImportInput): Int {
        val head = input.text.take(200_000)
        return if (head.contains("hChatLog") && message.containsMatchIn(head)) 94 else 0
    }

    override fun parse(input: ImportInput, options: ParseOptions): ParseResult {
        val errors = ArrayList<ParseError>()
        val msgs = ArrayList<RawMessage>()
        var n = 0
        var mediaOnly = 0
        for (m in message.findAll(input.text)) {
            n++
            val block = m.groupValues[1]
            val rawTime = dt.find(block)?.groupValues?.get(1)
            val ms = rawTime?.let { runCatching { java.time.OffsetDateTime.parse(it) }.getOrNull() }
            val body = q.find(block)?.groupValues?.get(1)?.let { text(it) }
            // A picture or voice message has a time but no text: it is counted and left out, not reported as a parse error.
            if (ms != null && body.isNullOrEmpty() && media.containsMatchIn(block)) { mediaOnly++; continue }
            if (ms == null || body == null) { errors.add(ParseError(n, "Message $n has no readable time or text.")); continue }
            val name = fn.find(block)?.groupValues?.get(1)?.let { text(it) }.orEmpty()
            val number = tel.find(block)?.groupValues?.get(1)?.trim().orEmpty()
            val mine = name.equals("Me", ignoreCase = true)
            val fractional = rawTime.contains('.')
            msgs.add(
                RawMessage(
                    if (mine) "Me" else name.ifBlank { number },  // one file is one thread, so no counterpart
                    if (mine) Direction.OUT else Direction.IN,
                    body, ms.toInstant().toEpochMilli(), if (fractional) 1L else 1000L,
                    sourceLine = n,
                ),
            )
        }
        if (n == 0) errors.add(ParseError(0, "No messages found."))
        val warnings = ArrayList<String>()
        warnings.add("Pictures, voice notes and call records in the Takeout are not imported, only the text.")
        if (mediaOnly > 0) warnings.add("$mediaOnly picture or media message(s) with no text were left out.")
        val title = input.name.substringBeforeLast('.').substringBefore(" - Text - ").trim().takeIf { it.isNotEmpty() }
        return ParseResult(id, "googlevoice", null, msgs, errors, warnings, titleGuess = title)
    }

    private fun text(html: String): String =
        decode(tag.replace(br.replace(html, "\n"), "")).trim()

    private fun decode(s: String): String {
        val a = numeric.replace(s) { r ->
            val v = r.groupValues[1]
            val cp = if (v.startsWith("x")) v.substring(1).toIntOrNull(16) else v.toIntOrNull()
            if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else r.value
        }
        return a.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&nbsp;", " ").replace("&amp;", "&")
    }
}
