package com.victorious.sms.matrix

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * Opens or saves a picture, video or file from a Matrix chat (roadmap 8b follow-up). Only invoked from the owner's tap
 * on Open or Save. Rules are in [ReceivedFiles].
 */
object ReceivedFileOpener {
    /** Downloads (and decrypts, in encrypted rooms) through the SDK into memory. Null when it fails or is over the cap. */
    suspend fun download(ctx: Context, accountId: String, source: org.matrix.rustcomponents.sdk.MediaSource, statedBytes: Long?): ByteArray? {
        if (!ReceivedFiles.downloadAllowed(statedBytes)) return null
        val client = MatrixManager.get(ctx).client(accountId) ?: return null
        val bytes = runCatching { client.getMediaContent(source) }.getOrNull() ?: return null
        return bytes.takeIf { ReceivedFiles.downloadAllowed(null, it.size) }
    }

    /** Writes the bytes to a document the owner picked with the system's Save dialog. */
    fun save(ctx: Context, destination: Uri, bytes: ByteArray) {
        require(destination.scheme == "content") { "Choose where to save the file." }
        val out = ctx.contentResolver.openOutputStream(destination, "w") ?: throw IOException("That place cannot be written to.")
        out.use { it.write(bytes) }
    }

    /**
     * Stages one plaintext copy and returns a chooser that grants read access to exactly that file and nothing else.
     * Older copies are removed first; all of them are removed at app start. Programs and app installers are refused.
     */
    @Synchronized
    fun openIntent(ctx: Context, name: String, statedMime: String?, bytes: ByteArray): Intent {
        val safe = ReceivedFiles.safeName(name)
        require(!ReceivedFiles.isRisky(safe, statedMime)) { "VictorSMS doesn't open apps or programs from chats. Use Save instead." }
        val root = File(ctx.cacheDir, ReceivedFiles.STAGE_DIR)
        check(root.isDirectory || root.mkdirs()) { "Cannot prepare the file." }
        val now = System.currentTimeMillis()
        val children = root.listFiles().orEmpty().associateBy { it.name }
        ReceivedFiles.expired(children.values.map { it.name to it.lastModified() }, now).forEach { children[it]?.deleteRecursively() }
        val dir = File(root, UUID.randomUUID().toString())
        check(dir.mkdir()) { "Cannot prepare the file." }
        try {
            val file = File(dir, safe)
            file.outputStream().use { it.write(bytes) }
            val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file)
            val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, ReceivedFiles.safeMime(statedMime, safe))
                .apply { clipData = ClipData.newRawUri(safe, uri) }
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            return Intent.createChooser(view, "Open $safe with")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: Exception) {
            dir.deleteRecursively()
            throw e
        }
    }

    /** Removes every staged copy. Called at app start. */
    fun clearStaged(cacheDir: File) { File(cacheDir, ReceivedFiles.STAGE_DIR).deleteRecursively() }
}
