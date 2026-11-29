package com.victorious.sms.mail

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.victorious.mail.AttachmentData
import java.io.File
import java.io.IOException
import java.util.UUID

/** Only invoked after an explicit owner action on a received email attachment. */
object ReceivedAttachments {
    private const val MAX_SHARE_BYTES = 20 * 1024 * 1024
    private const val MAX_CACHE_BYTES = 40L * 1024 * 1024
    private const val MAX_AGE_MS = 24L * 60 * 60 * 1000

    fun save(ctx: Context, item: AttachmentData, destination: Uri) {
        require(destination.scheme == "content") { "Choose a document destination." }
        val output = ctx.contentResolver.openOutputStream(destination, "w") ?: throw IOException("Cannot open destination")
        output.use { it.write(item.bytes) }
    }

    fun mime(item: AttachmentData): String =
        item.mime.takeIf { it.matches(Regex("[A-Za-z0-9.+_-]+/[A-Za-z0-9.+_-]+")) } ?: "application/octet-stream"

    /** The chooser grants read access to exactly one staged file. No other attachment or message is included. */
    @Synchronized
    fun share(ctx: Context, item: AttachmentData): Intent {
        require(item.bytes.size <= MAX_SHARE_BYTES) { "Use Save for attachments over 20 MiB." }
        val root = File(ctx.cacheDir, "received_attachment_shares")
        check(root.isDirectory || root.mkdirs()) { "Cannot prepare temporary attachment storage." }
        val now = System.currentTimeMillis()
        root.listFiles().orEmpty().filter { now - it.lastModified() >= MAX_AGE_MS }.forEach { it.deleteRecursively() }
        val existing = root.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        require(existing + item.bytes.size <= MAX_CACHE_BYTES) { "Temporary attachment storage is full. Use Save instead." }
        val dir = File(root, UUID.randomUUID().toString())
        check(dir.mkdir()) { "Cannot prepare attachment." }
        try {
            val file = File(dir, AttachmentInput.safeName(item.filename))
            file.outputStream().use { it.write(item.bytes) }
            dir.setLastModified(now)
            val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file)
            return Intent(Intent.ACTION_SEND).setType(mime(item))
                .putExtra(Intent.EXTRA_STREAM, uri)
                .apply { clipData = ClipData.newRawUri("Selected attachment", uri) }
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: Exception) {
            dir.deleteRecursively()
            throw e
        }
    }
}
