package com.victorious.comms

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.nio.ByteBuffer
import java.time.LocalDateTime
import java.time.ZoneOffset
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
            if (ms == null || body.isNullOrEmpty()) { errors.add(ParseError(n, "Message $n has no readable time or text.")); continue }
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

/**
 * Telegram Desktop "Export chat history" in its default HTML format (messages.html, messages2.html, ... , 23 December 2026).
 * Written from the shape Telegram Desktop writes: `<div class="message default clearfix" id="messageN">` per message (and
 * `class="message service"` for joins, calls and pins), with `<div class="pull_right date details" title="dd.MM.yyyy HH:mm:ss UTC+hh:mm">`,
 * `<div class="from_name">Name</div>` (absent on a message joined to the previous one from the same sender, which then
 * takes that sender) and `<div class="text">text</div>`. The title carries the offset, so no zone is assumed unless it is missing.
 * Telegram does not say which person is you, so direction stays unset and the wizard asks. Read with regular expressions, not an
 * XML parser, so there is no entity or DTD handling to attack. Bodies are never logged; errors name the message id only.
 * Link addresses and media files are not imported (a media-only message becomes an attachment note). Not checked against a real export.
 */
class TelegramHtmlImporter : Importer {
    override val id = "telegram-html"
    override val label = "Telegram Desktop chat export (HTML)"

    private val start = Regex("""<div\s+class="message\s+(default|service)([^"]*)"\s+id="message(-?\d+)"""", RegexOption.IGNORE_CASE)
    private val title = Regex("""class="[^"]*\bdate\b[^"]*"\s+title="([^"]*)"""", RegexOption.IGNORE_CASE)
    private val from = Regex("""<div\s+class="from_name">(.*?)</div>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val textDiv = Regex("""<div\s+class="text">(.*?)</div>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val mediaLink = Regex("""<a\s+class="[^"]*(?:photo_wrap|\bmedia\b)[^"]*"\s+href="([^"]*)"""", RegexOption.IGNORE_CASE)
    private val link = Regex("""<a\s+[^>]*href="([^"]*)"[^>]*>(.*?)</a>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val pageTitle = Regex("""class="page_header".*?<div\s+class="text bold">(.*?)</div>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val br = Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE)
    private val tag = Regex("""<[^>]*>""")
    private val numeric = Regex("""&#(x[0-9a-fA-F]{1,6}|\d{1,7});""")
    private val stamp = Regex("""^(\d{2})\.(\d{2})\.(\d{4}) (\d{2}):(\d{2}):(\d{2})(?: UTC([+-]\d{2}):(\d{2}))?$""")

    override fun sniff(input: ImportInput): Int {
        val head = input.text.take(200_000)
        return if (head.contains("page_header") && start.containsMatchIn(head) && head.contains("date details")) 93 else 0
    }

    override fun parse(input: ImportInput, options: ParseOptions): ParseResult {
        val errors = ArrayList<ParseError>()
        val warnings = ArrayList<String>()
        val msgs = ArrayList<RawMessage>()
        val text = input.text
        val starts = start.findAll(text).toList()
        var service = 0
        var zoneAssumed = false
        var linkTargetsDropped = 0
        var lastSender = ""
        for ((i, m) in starts.withIndex()) {
            val end = if (i + 1 < starts.size) starts[i + 1].range.first else text.length
            val block = text.substring(m.range.first, end)
            val msgId = m.groupValues[3]
            if (m.groupValues[1].equals("service", ignoreCase = true)) { service++; continue }
            val joined = Regex("""\bjoined\b""").containsMatchIn(m.groupValues[2])
            val fromHtml = if (joined) null else from.find(block)?.groupValues?.get(1)
            val sender = if (fromHtml != null) decode(strip(fromHtml)).also { lastSender = it } else lastSender
            val bodyHtml = textDiv.find(block)?.groupValues?.get(1)
            val body = bodyHtml?.let {
                link.findAll(it).forEach { a -> if (strip(a.groupValues[2]).trim() != decode(a.groupValues[1]).trim()) linkTargetsDropped++ }
                decode(strip(it))
            }.orEmpty()
            val attachments = ArrayList<AttachmentMeta>()
            if (body.isEmpty() && (block.contains("media_wrap") || block.contains("photo_wrap"))) {
                val href = mediaLink.find(block)?.groupValues?.get(1)
                attachments.add(AttachmentMeta(href?.substringAfterLast('/')?.takeIf { it.isNotBlank() && !it.startsWith("(") }, null, null))
            }
            if (body.isEmpty() && attachments.isEmpty()) { errors.add(ParseError(i + 1, "Message $msgId has no text and no recognised attachment.")); continue }
            val ts = parseStamp(title.find(block)?.groupValues?.get(1), options)
            if (ts == null) { errors.add(ParseError(i + 1, "Message $msgId has no readable time.")); continue }
            if (ts.zoneAssumed) zoneAssumed = true
            if (sender.isEmpty()) { errors.add(ParseError(i + 1, "Message $msgId has no sender and none before it to continue from.")); continue }
            msgs.add(
                RawMessage(
                    sender = sender, direction = null, body = body, ts = ts.ms, tsPrecisionMs = 1000L,
                    providerId = msgId, attachments = attachments, sourceLine = i + 1,
                ),
            )
        }
        if (starts.isEmpty()) errors.add(ParseError(0, "No messages found."))
        if (zoneAssumed) warnings.add("Some messages had no time zone; their local time was read in ${options.zone}, so that zone was assumed.")
        if (service > 0) warnings.add("$service service entries (joins, calls, pins, renames) were skipped.")
        if (linkTargetsDropped > 0) warnings.add("$linkTargetsDropped formatted links kept only their visible text; the link addresses are not imported.")
        warnings.add("Pictures, voice notes and files are not imported, only a note that one was there.")
        val name = pageTitle.find(text.take(20_000))?.groupValues?.get(1)?.let { decode(strip(it)).trim() }?.takeIf { it.isNotEmpty() }
        return ParseResult(id, "telegram", null, msgs, errors, warnings, titleGuess = name)
    }

    private fun parseStamp(raw: String?, options: ParseOptions): Timestamps.Parsed? {
        val m = stamp.find(raw?.trim() ?: return null) ?: return null
        val g = m.groupValues
        return try {
            val local = LocalDateTime.of(g[3].toInt(), g[2].toInt(), g[1].toInt(), g[4].toInt(), g[5].toInt(), g[6].toInt())
            if (g[7].isEmpty()) {
                Timestamps.Parsed(local.atZone(options.zone).toInstant().toEpochMilli(), 1000L, true)
            } else {
                val sign = if (g[7].startsWith("-")) -1 else 1
                val offset = ZoneOffset.ofHoursMinutes(g[7].trimStart('+', '-').toInt() * sign, g[8].toInt() * sign)
                Timestamps.Parsed(local.toInstant(offset).toEpochMilli(), 1000L, false)
            }
        } catch (e: java.time.DateTimeException) { null }
    }

    private fun strip(html: String): String = tag.replace(br.replace(html, "\n"), "")

    private fun decode(s: String): String {
        val a = numeric.replace(s) { r ->
            val v = r.groupValues[1]
            val cp = if (v.startsWith("x")) v.substring(1).toIntOrNull(16) else v.toIntOrNull()
            if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else r.value
        }
        return a.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&nbsp;", " ").replace("&amp;", "&").trim()
    }
}

/**
 * DiscordChatExporter JSON (Tyrrrz/DiscordChatExporter, `--format Json`): one channel per file, with `guild`,
 * `channel` and a `messages` array. Read from the tool's documented shape; the fixture in the tests is synthetic and
 * no real export has been checked. Link and embed content, reactions and attachment URLs are not imported.
 */
class DiscordJsonImporter : Importer {
    override val id = "discord-json"
    override val label = "Discord chat export (DiscordChatExporter JSON)"
    private val json = Json { isLenient = false }

    override fun sniff(input: ImportInput): Int {
        val head = input.text.take(6000)
        if (!head.trimStart().startsWith("{") || !head.contains("\"messages\"")) return 0
        val top = head.contains("\"guild\"") && head.contains("\"channel\"")
        val fields = head.contains("\"isPinned\"") || (head.contains("\"author\"") && head.contains("\"timestamp\""))
        return when {
            top && fields -> 93
            top || head.contains("\"isPinned\"") -> 75
            else -> 0
        }
    }

    override fun parse(input: ImportInput, options: ParseOptions): ParseResult {
        val warnings = ArrayList<String>()
        val errors = ArrayList<ParseError>()
        fun fail(message: String) = ParseResult(id, "discord", null, emptyList(), errors + ParseError(0, message), warnings)
        val root = try { json.parseToJsonElement(input.text) } catch (e: Exception) { return fail("Not valid JSON: ${e.message?.take(120)}") }
        val obj = root as? JsonObject ?: return fail("Unexpected JSON shape; expected one exported channel.")
        val array = obj["messages"] as? JsonArray ?: return fail("No messages array found.")
        val msgs = ArrayList<RawMessage>()
        var service = 0
        var dropped = 0
        var zoneAssumed = false
        array.forEachIndexed { idx, el ->
            val line = idx + 1
            val o = el as? JsonObject
            if (o == null) { errors.add(ParseError(line, "Element is not an object.")); return@forEachIndexed }
            val type = o.str("type")
            if (type != null && type != "Default" && type != "Reply") { service++; return@forEachIndexed }
            val text = o.str("content").orEmpty()
            val attachments = ArrayList<AttachmentMeta>()
            (o["attachments"] as? JsonArray)?.forEach { a ->
                (a as? JsonObject)?.let { att -> attachments.add(AttachmentMeta(att.str("fileName"), null, att.num("fileSizeBytes"))) }
            }
            (o["stickers"] as? JsonArray)?.forEach { st ->
                (st as? JsonObject)?.str("name")?.let { attachments.add(AttachmentMeta(it, null, null)) }
            }
            if ((o["embeds"] as? JsonArray)?.isNotEmpty() == true) dropped++
            if (text.isEmpty() && attachments.isEmpty()) { errors.add(ParseError(line, "Message has no text and no recognised attachment.")); return@forEachIndexed }
            val ts = o.str("timestamp")?.let { Timestamps.parse(trimFraction(it), options.zone, DateOrder.MDY) }
            if (ts == null) { errors.add(ParseError(line, "Unreadable timestamp.")); return@forEachIndexed }
            if (ts.zoneAssumed) zoneAssumed = true
            val author = o["author"] as? JsonObject
            val sender = (author?.str("nickname")?.takeIf { it.isNotBlank() } ?: author?.str("name")).orEmpty().trim()
            msgs.add(
                RawMessage(
                    sender = sender, direction = null, body = text, ts = ts.ms, tsPrecisionMs = ts.precisionMs,
                    providerId = o.str("id")?.takeIf { it.isNotBlank() }, attachments = attachments, sourceLine = line,
                ),
            )
        }
        if (zoneAssumed) warnings.add("Some messages had no time zone; their time was read in ${options.zone}, so that zone was assumed.")
        if (service > 0) warnings.add("$service service entries (joins, pins, calls, renames) were skipped.")
        if (dropped > 0) warnings.add("$dropped messages had embeds (link previews, bot cards); only their plain text was imported.")
        val title = (obj["channel"] as? JsonObject)?.str("name")?.trim()?.takeIf { it.isNotEmpty() }
        return ParseResult(id, "discord", null, msgs, errors, warnings, titleGuess = title)
    }

    /** .NET writes seven fractional digits; [Timestamps] reads at most three. */
    private fun trimFraction(s: String): String = FRACTION.replace(s) { "." + it.groupValues[1].take(3) }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.num(key: String): Long? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.toLongOrNull()

    private companion object { val FRACTION = Regex("""\.(\d+)""") }
}

/**
 * Slack workspace export, one channel-day file (`channel/2020-12-23.json`): a top-level array of message objects with
 * `ts` ("1608732245.000200", seconds with a six-digit sequence part), `user`, optional `user_profile`, `text`,
 * `subtype` and `files`. Read from Slack's documented export shape; the fixture in the tests is synthetic and no real
 * export has been checked. Slack does not say which person is the owner, so the wizard asks. Channel join/leave,
 * topic and similar subtyped entries are skipped; reactions, link previews and file contents are not imported.
 */
class SlackJsonImporter : Importer {
    override val id = "slack-json"
    override val label = "Slack export (channel day JSON)"
    private val json = Json { isLenient = false }

    override fun sniff(input: ImportInput): Int {
        val head = input.text.take(6000)
        if (!head.trimStart().startsWith("[") || !TS.containsMatchIn(head)) return 0
        val typed = head.contains("\"type\"") && head.contains("\"message\"")
        return if (typed && (head.contains("\"user\"") || head.contains("\"bot_id\""))) 90 else if (typed) 60 else 0
    }

    override fun parse(input: ImportInput, options: ParseOptions): ParseResult {
        val warnings = ArrayList<String>()
        val errors = ArrayList<ParseError>()
        fun fail(message: String) = ParseResult(id, "slack", null, emptyList(), errors + ParseError(0, message), warnings)
        val root = try { json.parseToJsonElement(input.text) } catch (e: Exception) { return fail("Not valid JSON: ${e.message?.take(120)}") }
        val array = root as? JsonArray ?: return fail("Unexpected JSON shape; expected one Slack channel-day file (a list of messages).")
        val msgs = ArrayList<RawMessage>()
        var service = 0
        array.forEachIndexed { idx, el ->
            val line = idx + 1
            val o = el as? JsonObject
            if (o == null) { errors.add(ParseError(line, "Element is not an object.")); return@forEachIndexed }
            val type = o.str("type")
            val subtype = o.str("subtype")
            if ((type != null && type != "message") || (subtype != null && subtype !in KEPT_SUBTYPES)) { service++; return@forEachIndexed }
            val text = unmark(o.str("text").orEmpty())
            val attachments = ArrayList<AttachmentMeta>()
            (o["files"] as? JsonArray)?.forEach { f ->
                (f as? JsonObject)?.let { fo ->
                    val name = fo.str("name") ?: fo.str("title")
                    if (name != null) attachments.add(AttachmentMeta(name, fo.str("mimetype"), fo.num("size")))
                }
            }
            if (text.isEmpty() && attachments.isEmpty()) { errors.add(ParseError(line, "Message has no text and no recognised attachment.")); return@forEachIndexed }
            val tsMs = parseTs(o.str("ts"))
            if (tsMs == null) { errors.add(ParseError(line, "Unreadable timestamp.")); return@forEachIndexed }
            val profile = o["user_profile"] as? JsonObject
            val sender = listOf(profile?.str("display_name"), profile?.str("real_name"), o.str("username"), o.str("user"))
                .firstOrNull { !it.isNullOrBlank() }.orEmpty().trim()
            msgs.add(
                RawMessage(
                    sender = sender, direction = null, body = text, ts = tsMs, tsPrecisionMs = 1,
                    providerId = o.str("client_msg_id")?.takeIf { it.isNotBlank() } ?: o.str("ts"),
                    attachments = attachments, sourceLine = line,
                ),
            )
        }
        if (service > 0) warnings.add("$service service entries (joins, leaves, topic and name changes, bot or app notices) were skipped.")
        if (msgs.isNotEmpty() && msgs.all { it.sender.isEmpty() }) warnings.add("No sender names were found in this file.")
        warnings.add("Slack user IDs such as U024BE7LH stand in for people when the file has no profile name.")
        return ParseResult(id, "slack", null, msgs, errors, warnings)
    }

    /** "1608732245.000200" -> epoch ms. The part after the dot is a sequence number, not a fraction, so only seconds count. */
    private fun parseTs(s: String?): Long? {
        val sec = s?.substringBefore('.')?.takeIf { it.length in 9..11 && it.all(Char::isDigit) }?.toLongOrNull() ?: return null
        return sec * 1000
    }

    /** Slack's message markup: <url|label> -> label, <url> -> url, <@U1> / <#C1|name> kept readable, entities decoded. */
    private fun unmark(s: String): String {
        val linked = MARKUP.replace(s) { m ->
            val inner = m.groupValues[1]
            val label = inner.substringAfter('|', "")
            when {
                label.isNotEmpty() -> label
                inner.startsWith("@") -> inner
                inner.startsWith("#") -> inner
                else -> inner
            }
        }
        return linked.replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&").trim()
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.num(key: String): Long? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.toLongOrNull()

    private companion object {
        val TS = Regex(""""ts"\s*:\s*"\d{9,11}\.\d+"""")
        val MARKUP = Regex("""<([^<>]+)>""")
        val KEPT_SUBTYPES = setOf("thread_broadcast", "file_share", "me_message", "reminder_add")
    }
}

/**
 * LINE "Save chat" / "Export chat history" text files. Read from the published shape (a "[LINE] Chat history with NAME"
 * header, a date line such as "Wed, 12/23/2026" or "2026.12.23 Wednesday", then one row per message: time, sender and text
 * separated by tabs; a message with line breaks is wrapped in double quotes, with inner quotes doubled). The fixture in the
 * tests is synthetic and no real LINE export has been checked, so the layout is [Likely], not confirmed. LINE does not say
 * which person is the owner, so the owner is asked. Rows with only a time and one more field (joins, calls, unsent notices)
 * are skipped and counted; "[Photo]", "[Sticker]" and similar placeholders become attachment names, not files.
 */
class LineTextImporter : Importer {
    override val id = "line-txt"
    override val label = "LINE chat saved as text (.txt)"

    private val header = Regex("""^\[LINE]\s+(.*)$""")
    private val title = Regex("""(?i)^chat history with\s+(.+)$""")
    private val dateLine = Regex("""^(?:[A-Za-z]{3,9},?\s+)?(\d{1,4}[/.\-]\d{1,2}[/.\-]\d{1,4})(?:\s*\(?[A-Za-z]{3,9}\)?)?$""")
    private val row = Regex("""^(\d{1,2}:\d{2}(?:\s?[AaPp][Mm])?)\t([^\t]*)\t(.*)$""")
    private val service = Regex("""^\d{1,2}:\d{2}(?:\s?[AaPp][Mm])?\t""")
    private val placeholder = Regex("""^\[(Photo|Video|Sticker|File|Voice message|Album|Contact|Location|Audio)]$""")

    /** A quoted field closes on an odd run of trailing quotes (an even run is escaped quotes inside the text). */
    private fun closesQuote(s: String) = s.takeLastWhile { it == '"' }.length % 2 == 1

    private fun lines(input: ImportInput) = input.text.split("\n").map { it.trimEnd('\r') }

    override fun sniff(input: ImportInput): Int {
        val ls = input.text.lineSequence().take(60).map { it.trimEnd('\r') }.toList()
        val rows = ls.count { row.matches(it) }
        val dates = ls.count { dateLine.matches(it.trim()) }
        if (ls.firstOrNull()?.let { header.matches(it) } == true && (rows >= 1 || ls.size <= 4)) return 95
        return if (dates >= 1 && rows >= 2) 80 else 0
    }

    override fun parse(input: ImportInput, options: ParseOptions): ParseResult {
        val warnings = ArrayList<String>()
        val errors = ArrayList<ParseError>()
        val ls = lines(input)
        val dateStrings = ls.mapNotNull { dateLine.matchEntire(it.trim())?.groupValues?.get(1) }
        val order = options.dateOrder ?: Timestamps.detectOrder(dateStrings) ?: DateOrder.MDY
        if (options.dateOrder == null && Timestamps.detectOrder(dateStrings) == null &&
            dateStrings.any { Regex("""^\d{1,2}[/.\-]\d{1,2}[/.\-]\d{2,4}""").containsMatchIn(it) }
        ) warnings.add("Day/month order is ambiguous in this file; month-first (MDY) was assumed. Choose day-first if that is wrong.")
        val msgs = ArrayList<RawMessage>()
        var date: String? = null
        var skipped = 0
        var zoneAssumed = false
        var chatTitle: String? = null
        var i = 0
        while (i < ls.size) {
            val line = ls[i]
            val line1 = i + 1
            i++
            if (line.isBlank()) continue
            val h = header.matchEntire(line)
            if (h != null) { chatTitle = title.matchEntire(h.groupValues[1].trim())?.groupValues?.get(1)?.trim(); continue }
            if (line.startsWith("Saved on", ignoreCase = true)) continue
            dateLine.matchEntire(line.trim())?.let { date = it.groupValues[1]; continue }
            val m = row.matchEntire(line)
            if (m == null) {
                if (service.containsMatchIn(line)) { skipped++ } else errors.add(ParseError(line1, "Line is not a dated message row."))
                continue
            }
            var body = m.groupValues[3]
            if (body.startsWith("\"") && !(body.length >= 2 && closesQuote(body))) {
                val sb = StringBuilder(body.substring(1))
                var closed = false
                while (i < ls.size && !closed) {
                    val next = ls[i]; i++
                    if (closesQuote(next)) { sb.append('\n').append(next.dropLast(1)); closed = true } else sb.append('\n').append(next)
                }
                if (!closed) { errors.add(ParseError(line1, "Quoted multi-line message never closes.")); continue }
                body = sb.toString().replace("\"\"", "\"")
            } else if (body.length >= 2 && body.startsWith("\"") && closesQuote(body)) {
                body = body.substring(1, body.length - 1).replace("\"\"", "\"")
            }
            val d = date
            if (d == null) { errors.add(ParseError(line1, "Message row appears before any date line.")); continue }
            val ts = Timestamps.parse(d + " " + m.groupValues[1].trim(), options.zone, order)
            if (ts == null) { errors.add(ParseError(line1, "Unreadable date or time.")); continue }
            if (ts.zoneAssumed) zoneAssumed = true
            val sender = m.groupValues[2].trim()
            val ph = placeholder.matchEntire(body.trim())
            if (sender.isEmpty() || (body.isBlank() && ph == null)) { skipped++; continue }
            msgs.add(
                if (ph != null) RawMessage(sender, null, "", ts.ms, ts.precisionMs, attachments = listOf(AttachmentMeta(ph.groupValues[1], null, null)), sourceLine = line1)
                else RawMessage(sender, null, body, ts.ms, ts.precisionMs, sourceLine = line1),
            )
        }
        if (zoneAssumed) warnings.add("LINE's text export carries no time zone; ${options.zone} was assumed. Times are exact to the minute only.")
        if (skipped > 0) warnings.add("$skipped service rows (joins, calls, unsent-message notices) were skipped.")
        if (msgs.any { it.attachments.isNotEmpty() }) warnings.add("Photos, stickers and files are noted by type only; the files themselves are not imported.")
        return ParseResult(id, "line", null, msgs, errors, warnings, titleGuess = chatTitle?.takeIf { it.isNotEmpty() })
    }
}

/**
 * Skype "Export your data" messages file (`messages.json`, or a single conversation cut from it): `{"userId", "exportDate",
 * "conversations":[{"id", "displayName", "MessageList":[{"id", "originalarrivaltime" (ISO, Z), "messagetype", "displayName",
 * "from", "content"}]}]}`. Read from the published shape; the fixture in the tests is synthetic and no real Skype export has been
 * checked, so the layout is [Likely]. Only "Text" and "RichText" messages are read (markup stripped, entities decoded); pictures
 * and files (`RichText/UriObject`, `RichText/Media_*`) are noted by type only; calls, member changes and other events are
 * skipped and counted. A whole-account file with more than one conversation is refused: cut out one conversation first.
 * Skype does not mark which person is the owner in a way this reader trusts, so the owner is asked.
 */
class SkypeJsonImporter : Importer {
    override val id = "skype-json"
    override val label = "Skype export (messages.json, one conversation)"
    private val json = Json { isLenient = false }

    override fun sniff(input: ImportInput): Int {
        val head = input.text.take(12000)
        if (!head.trimStart().startsWith("{") || !head.contains("\"conversations\"")) return 0
        val list = head.contains("\"MessageList\"")
        val time = head.contains("\"originalarrivaltime\"")
        return when {
            list && time -> 94
            list -> 70
            else -> 0
        }
    }

    override fun parse(input: ImportInput, options: ParseOptions): ParseResult {
        val warnings = ArrayList<String>()
        val errors = ArrayList<ParseError>()
        fun fail(message: String) = ParseResult(id, "skype", null, emptyList(), errors + ParseError(0, message), warnings)
        val root = try { json.parseToJsonElement(input.text) } catch (e: Exception) { return fail("Not valid JSON: ${e.message?.take(120)}") }
        val obj = root as? JsonObject ?: return fail("Unexpected JSON shape; expected a Skype messages.json file.")
        val convs = obj["conversations"] as? JsonArray ?: return fail("No conversations array found.")
        if (convs.size > 1) return fail("This file holds ${convs.size} conversations. Import one at a time: keep a single entry in \"conversations\" and try again.")
        val conv = convs.firstOrNull() as? JsonObject ?: return fail("No conversation found.")
        val list = conv["MessageList"] as? JsonArray ?: return fail("No MessageList found.")
        val msgs = ArrayList<RawMessage>()
        var service = 0
        var zoneAssumed = false
        list.forEachIndexed { idx, el ->
            val line = idx + 1
            val o = el as? JsonObject
            if (o == null) { errors.add(ParseError(line, "Element is not an object.")); return@forEachIndexed }
            val type = o.str("messagetype")
            val media = type != null && (type == "RichText/UriObject" || type.startsWith("RichText/Media_") || type == "RichText/Files")
            if (type != null && type != "Text" && type != "RichText" && !media) { service++; return@forEachIndexed }
            val text = if (media) "" else plain(o.str("content").orEmpty())
            if (!media && text.isEmpty()) { errors.add(ParseError(line, "Message has no text.")); return@forEachIndexed }
            val ts = o.str("originalarrivaltime")?.let { Timestamps.parse(it, options.zone, DateOrder.MDY) }
            if (ts == null) { errors.add(ParseError(line, "Unreadable timestamp.")); return@forEachIndexed }
            if (ts.zoneAssumed) zoneAssumed = true
            val sender = listOf(o.str("displayName"), o.str("from")).firstOrNull { !it.isNullOrBlank() }.orEmpty().trim()
            val atts = if (media) listOf(AttachmentMeta(if (type == "RichText/UriObject") "Picture" else "File", null, null)) else emptyList()
            msgs.add(RawMessage(sender, null, text, ts.ms, ts.precisionMs, providerId = o.str("id")?.takeIf { it.isNotBlank() }, attachments = atts, sourceLine = line))
        }
        if (zoneAssumed) warnings.add("Some messages had no time zone; ${options.zone} was assumed.")
        if (service > 0) warnings.add("$service calls, member changes and other events were skipped.")
        if (msgs.any { it.attachments.isNotEmpty() }) warnings.add("Pictures and files are noted by type only; the files themselves are not imported.")
        return ParseResult(id, "skype", null, msgs, errors, warnings, titleGuess = conv.str("displayName")?.trim()?.takeIf { it.isNotEmpty() })
    }

    /** Skype content is a small HTML fragment: <br> and quote blocks become line breaks, other tags are dropped, entities decoded. */
    private fun plain(html: String): String {
        val noQuote = QUOTE.replace(html, "")
        val broken = BR.replace(noQuote, "\n")
        return TAG.replace(broken, "")
            .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&#39;", "'").replace("&amp;", "&")
            .trim()
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private companion object {
        val QUOTE = Regex("""(?is)<quote\b.*?</quote>""")
        val BR = Regex("""(?i)<br\s*/?>""")
        val TAG = Regex("""<[^<>]*>""")
    }
}
