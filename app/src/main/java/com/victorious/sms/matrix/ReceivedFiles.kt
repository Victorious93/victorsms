package com.victorious.sms.matrix

import java.util.Locale

/**
 * Rules for opening and saving pictures, videos and files that other people sent in Matrix chats. Free of Android and
 * SDK types so they are unit-tested on the JVM. Nothing is downloaded until the owner taps Open or Save; the bytes are
 * fetched (and, in encrypted rooms, decrypted) by the SDK into memory, never pre-fetched.
 */
object ReceivedFiles {
    /** Files larger than this are not downloaded on the phone; the sender's stated size is checked first, then the real one. */
    const val MAX_BYTES = 25L * 1024 * 1024

    /** Folder (under the app's cache) for the one plaintext copy handed to another app; emptied at app start. */
    const val STAGE_DIR = "matrix_received"

    /** A staged copy older than this is removed the next time anything is staged. */
    const val STAGE_MAX_AGE_MS = 60L * 60 * 1000

    /** Whether a download may start: under the cap, or of unknown size (then the real size is checked after). */
    fun downloadAllowed(statedBytes: Long?, downloadedBytes: Int? = null): Boolean =
        (statedBytes == null || statedBytes in 0..MAX_BYTES) &&
            (downloadedBytes == null || downloadedBytes <= MAX_BYTES)

    /**
     * A file name that is safe to write and to show: no path separators, control characters or leading dots, at most
     * 120 characters with the extension kept.
     */
    fun safeName(name: String?): String {
        val cleaned = name.orEmpty()
            .map { c -> if (c == '/' || c == '\\' || c.isISOControl() || c == ':') '_' else c }
            .joinToString("")
            .trim().trimStart('.').trim()
        if (cleaned.isEmpty()) return "file"
        if (cleaned.length <= 120) return cleaned
        val ext = extensionOf(cleaned)
        val keep = if (ext.isNotEmpty() && ext.length <= 10) ".$ext" else ""
        return cleaned.take(120 - keep.length).trimEnd() + keep
    }

    /** Lower-case extension without the dot, or "" when there is none. */
    fun extensionOf(name: String): String {
        val dot = name.lastIndexOf('.')
        return if (dot <= 0 || dot == name.length - 1) "" else name.substring(dot + 1).lowercase(Locale.US)
    }

    private val MIME_SHAPE = Regex("[A-Za-z0-9.+_-]{1,64}/[A-Za-z0-9.+_-]{1,96}")

    private val BY_EXTENSION = mapOf(
        "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "gif" to "image/gif", "webp" to "image/webp",
        "heic" to "image/heic", "heif" to "image/heif", "bmp" to "image/bmp",
        "mp4" to "video/mp4", "m4v" to "video/mp4", "webm" to "video/webm", "3gp" to "video/3gpp", "mov" to "video/quicktime", "mkv" to "video/x-matroska",
        "mp3" to "audio/mpeg", "m4a" to "audio/mp4", "ogg" to "audio/ogg", "opus" to "audio/ogg", "wav" to "audio/wav",
        "pdf" to "application/pdf", "txt" to "text/plain", "csv" to "text/csv", "zip" to "application/zip",
        "doc" to "application/msword", "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "xls" to "application/vnd.ms-excel", "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "ppt" to "application/vnd.ms-powerpoint", "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "odt" to "application/vnd.oasis.opendocument.text", "vcf" to "text/x-vcard", "ics" to "text/calendar",
    )

    /**
     * The type handed to the other app. The sender's stated type is used only when it is well formed; otherwise the
     * extension decides; otherwise it is a generic binary file. HTML and SVG are opened as plain text so a browser never
     * runs script from a chat file, and app installers keep their real type so [isRisky] can refuse them.
     */
    fun safeMime(stated: String?, name: String): String {
        val fromSender = stated?.trim()?.lowercase(Locale.US)?.takeIf { MIME_SHAPE.matches(it) }
        val mime = fromSender?.takeIf { it != "application/octet-stream" }
            ?: BY_EXTENSION[extensionOf(name)]
            ?: fromSender
            ?: "application/octet-stream"
        return if (mime in SCRIPTED_DOCUMENTS || extensionOf(name) in SCRIPTED_EXTENSIONS) "text/plain" else mime
    }

    private val SCRIPTED_DOCUMENTS = setOf("text/html", "application/xhtml+xml", "image/svg+xml", "text/javascript", "application/javascript")
    private val SCRIPTED_EXTENSIONS = setOf("html", "htm", "xhtml", "svg", "mht", "mhtml")

    private val RISKY_EXTENSIONS = setOf(
        "apk", "apks", "apkm", "xapk", "aab", "dex", "jar", "so",
        "exe", "msi", "bat", "cmd", "com", "scr", "ps1", "vbs", "js", "jse", "wsf", "hta", "lnk",
        "sh", "bash", "run", "bin", "deb", "rpm", "dmg", "pkg", "app",
    )
    private val RISKY_MIMES = setOf(
        "application/vnd.android.package-archive", "application/x-msdownload", "application/x-msdos-program",
        "application/x-sh", "application/x-executable", "application/java-archive",
    )

    /**
     * App installers and programs. VictorSMS never hands these to another app to open (an APK would go straight to the
     * installer); the owner can still Save one and decide later.
     */
    fun isRisky(name: String, statedMime: String?): Boolean =
        extensionOf(name) in RISKY_EXTENSIONS || statedMime?.trim()?.lowercase(Locale.US) in RISKY_MIMES

    /** "1.2 MB" or "14 KB"; "" when the size is unknown. */
    fun sizeLabel(bytes: Long?): String = when {
        bytes == null || bytes < 0 -> ""
        bytes >= 1024 * 1024 -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        else -> String.format(Locale.US, "%d KB", (bytes + 1023) / 1024)
    }

    /** The line shown in the chat: "📎 report.pdf · 1.2 MB", or "🎬 clip.mp4 · 4.0 MB" for a video. */
    fun label(name: String, bytes: Long?, video: Boolean): String {
        val size = sizeLabel(bytes)
        return (if (video) "🎬 " else "📎 ") + safeName(name) + if (size.isEmpty()) "" else " · $size"
    }

    /** Staged copies to remove: everything older than [STAGE_MAX_AGE_MS], given (name, lastModified) pairs. */
    fun expired(entries: List<Pair<String, Long>>, nowMs: Long): List<String> =
        entries.filter { (_, modified) -> nowMs - modified >= STAGE_MAX_AGE_MS || modified > nowMs }.map { it.first }
}
