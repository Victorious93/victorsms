package com.victorious.sms.mail

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.OpenableColumns
import com.victorious.mail.AttachmentData
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.IOException

/** User-selected content only; no filesystem paths, background discovery, or implicit sends. */
object AttachmentInput {
    const val MAX_FILES = 8
    const val MAX_FILE_BYTES = 5 * 1024 * 1024
    const val MAX_TOTAL_BYTES = 10 * 1024 * 1024

    fun isMediaShare(intent: Intent?): Boolean {
        if (intent?.action !in setOf(Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE)) return false
        val type = intent?.type.orEmpty().lowercase(java.util.Locale.ROOT)
        return type.startsWith("image/") || type.startsWith("video/") ||
            type.startsWith("audio/") || type == "application/pdf"
    }

    @Suppress("DEPRECATION")
    fun sharedUris(intent: Intent?): List<Uri> {
        if (!isMediaShare(intent) || intent == null) return emptyList()
        return try {
            val uris = if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
                if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
            } else {
                val uri = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                listOfNotNull(uri)
            }
            uris.orEmpty().distinct().takeIf { it.size <= MAX_FILES && it.all { u -> u.scheme == "content" } }.orEmpty()
        } catch (_: RuntimeException) {
            emptyList()
        }
    }

    /** Refuse oversize streams even when their provider reports no size or reports an incorrect size. */
    fun readBounded(input: InputStream, limit: Int): ByteArray {
        require(limit in 0..MAX_FILE_BYTES)
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            if (n == 0) {
                val one = input.read()
                if (one < 0) break
                if (out.size() >= limit) throw IOException("Attachment exceeds the size limit")
                out.write(one)
            } else {
                if (n > limit - out.size()) throw IOException("Attachment exceeds the size limit")
                out.write(buffer, 0, n)
            }
        }
        return out.toByteArray()
    }

    /** Android file names are limited to 255 UTF-8 bytes; stay well under that and keep a short extension. */
    internal const val MAX_NAME_BYTES = 200

    fun safeName(name: String?): String {
        val cleaned = name.orEmpty().filterNot { it.isISOControl() || it == '/' || it == '\\' }.trim().take(180)
            .takeIf { it.isNotBlank() && it != "." && it != ".." } ?: return "attachment"
        return fitBytes(cleaned).takeIf { it.isNotBlank() && it != "." && it != ".." } ?: "attachment"
    }

    private fun fitBytes(name: String): String {
        fun bytes(s: String) = s.toByteArray(Charsets.UTF_8).size
        if (bytes(name) <= MAX_NAME_BYTES) return name
        val dot = name.lastIndexOf('.')
        val ext = if (dot > 0 && name.length - dot <= 16 && bytes(name.substring(dot)) <= 32) name.substring(dot) else ""
        var stem = if (ext.isEmpty()) name else name.substring(0, dot)
        while (stem.isNotEmpty() && bytes(stem) + bytes(ext) > MAX_NAME_BYTES) {
            // Drop one code point at a time so a surrogate pair is never split.
            stem = stem.substring(0, stem.offsetByCodePoints(stem.length, -1))
        }
        return (stem.trimEnd() + ext)
    }

    /**
     * Limits shared by picked files and attachments already in the composer (from Forward or a resumed draft).
     * [canAdd] is false when the existing attachments already fill the 8-file or 10 MiB total limit.
     * [overLimit] is true when the existing attachments alone exceed a limit; they are kept so the owner can remove some.
     */
    fun totalBytes(existing: List<AttachmentData>): Long = existing.sumOf { it.bytes.size.toLong() }
    fun canAdd(existing: List<AttachmentData>): Boolean = existing.size < MAX_FILES && totalBytes(existing) < MAX_TOTAL_BYTES
    fun overLimit(existing: List<AttachmentData>): Boolean = existing.size > MAX_FILES || totalBytes(existing) > MAX_TOTAL_BYTES
    fun limitNotice(existing: List<AttachmentData>): String? = when {
        overLimit(existing) -> "This email has " + existing.size + " attachments (" + mib(totalBytes(existing)) + " MiB). The limit is 8 attachments and 10 MiB in total. Remove some to attach more files, save the draft or send."
        !canAdd(existing) -> "Attachment limit reached (8 attachments, 10 MiB in total). Remove an attachment to add more."
        else -> null
    }
    private fun mib(b: Long) = String.format(java.util.Locale.US, "%.1f", b / (1024.0 * 1024.0))

    /** Call on an IO dispatcher, only after an owner action. A failed batch adds no attachments. */
    fun load(ctx: Context, selected: List<Uri>, existing: List<AttachmentData>): List<AttachmentData> {
        val uris = selected.distinct()
        require(uris.isNotEmpty() && uris.size + existing.size <= MAX_FILES) { "Choose at most eight attachments in total." }
        val resolver = ctx.contentResolver
        var remaining = MAX_TOTAL_BYTES.toLong() - existing.sumOf { it.bytes.size.toLong() }
        return uris.map { uri ->
            require(uri.scheme == "content" && !uri.authority.isNullOrBlank() &&
                uri.authority != ctx.packageName && !uri.authority.orEmpty().startsWith(ctx.packageName + ".")) { "Unsupported attachment source." }
            require(ctx.checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED) {
                "The file permission is missing. Choose the file again."
            }
            require(remaining > 0) { "The total attachment size limit is 10 MiB." }
            val limit = minOf(remaining, MAX_FILE_BYTES.toLong()).toInt()
            val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (!c.moveToFirst()) null else {
                    val size = c.getColumnIndex(OpenableColumns.SIZE)
                    if (size >= 0 && !c.isNull(size) && c.getLong(size) > limit) throw IOException("Attachment exceeds the size limit")
                    val col = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (col >= 0) c.getString(col) else null
                }
            }
            val bytes = resolver.openInputStream(uri)?.use { readBounded(it, limit) } ?: throw IOException("Could not open the selected file")
            remaining -= bytes.size
            val mime = resolver.getType(uri)?.takeIf { it.matches(Regex("[A-Za-z0-9.+_-]+/[A-Za-z0-9.+_-]+")) } ?: "application/octet-stream"
            AttachmentData(safeName(name), mime, bytes)
        }
    }
}
