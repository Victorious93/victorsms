package com.victorious.sms.mail

import android.content.Context
import com.victorious.sms.atrest.AtRest
import com.victorious.sms.atrest.FileCipher
import com.victorious.sms.atrest.ProtectedFileUnreadableException
import com.victorious.sms.atrest.ProtectedFiles
import java.io.File
import java.nio.file.Files

/**
 * Draft and outbox attachment files under files/mail/<kind>/<draft id>/<n>.bin, encrypted at rest with the same
 * Keystore-wrapped AES-GCM file encryption as personas, voice notes and MMS recovery copies ([AtRest.protectedFiles]).
 *
 * - Writes are always encrypted; with no key the write fails instead of falling back to plaintext.
 * - A plaintext file left by an older version is still read, then converted in place (encrypted copy written, read back and
 *   compared, then moved over the original). The plaintext is replaced only after that check.
 * - An encrypted file that cannot be decrypted because the stored key was replaced (Keystore reset) is moved, never deleted,
 *   into no_backup/unreadable_mail_attachments, and [MailAttachmentUnreadableException] is thrown.
 * - If the Keystore does not answer this time, the file is left where it is and the same exception is thrown; a later try works.
 * Never logs names, contents or keys.
 */
class MailAttachmentUnreadableException(message: String) : java.io.IOException(message)

internal class MailAttachmentFiles(
    private val root: File,
    private val quarantineDir: File,
    private val protectedFiles: () -> ProtectedFiles,
    private val keyAvailable: () -> Boolean,
    private val keyReplaced: () -> Boolean,
) {
    constructor(context: Context) : this(
        File(context.applicationContext.filesDir, "mail"),
        File(AtRest.keyDir(context), QUARANTINE_DIR),
        { AtRest.protectedFiles(context) },
        { AtRest.files(context) != null },
        { AtRest.filesKeyWasReplaced(context) },
    )

    fun dir(kind: String, id: String) = File(root, kind + "/" + id.replace(Regex("[^A-Za-z0-9._-]"), "_"))

    fun write(f: File, bytes: ByteArray) {
        if (bytes.size > MAX_FILE_BYTES) throw IllegalArgumentException("attachment too large")
        try {
            protectedFiles().writeBytes(f, PURPOSE, bytes)
        } catch (e: ProtectedFileUnreadableException) {
            throw MailAttachmentUnreadableException("The phone's key store did not answer, so the attachment was not saved. Try again.")
        }
    }

    /** The attachment bytes, decrypted in memory. Legacy plaintext files are returned and then encrypted in place. */
    fun read(f: File): ByteArray {
        if (f.length() > MAX_FILE_BYTES + OVERHEAD) throw MailAttachmentUnreadableException("An attachment file is larger than the 5 MiB limit.")
        val raw = f.readBytes()
        if (!FileCipher.isEncrypted(raw)) {
            runCatching { protectedFiles().protectInPlace(f, PURPOSE) }
            return raw
        }
        val plain = try {
            protectedFiles().readBytes(f, PURPOSE)
        } catch (e: ProtectedFileUnreadableException) { null }
        if (plain != null) {
            if (plain.size > MAX_FILE_BYTES) throw MailAttachmentUnreadableException("An attachment file is larger than the 5 MiB limit.")
            return plain
        }
        if (!keyAvailable()) throw MailAttachmentUnreadableException(LOCKED)
        if (keyReplaced()) setAside(f)
        throw MailAttachmentUnreadableException(UNREADABLE)
    }

    /** Moves an unreadable encrypted file aside; never deletes it. */
    private fun setAside(f: File) {
        runCatching {
            quarantineDir.mkdirs()
            var n = 0
            var target = File(quarantineDir, System.currentTimeMillis().toString() + "-" + f.parentFile?.name + "-" + f.name)
            while (target.exists()) target = File(quarantineDir, System.currentTimeMillis().toString() + "-" + (++n) + "-" + f.parentFile?.name + "-" + f.name)
            Files.move(f.toPath(), target.toPath())
        }
    }

    /** Reads a cached received attachment. These were only ever written encrypted, so a plaintext file is treated as damaged. */
    fun readCachedMessage(f: File): ByteArray {
        if (f.length() > MAX_FILE_BYTES + 64) throw MailAttachmentUnreadableException("too large")
        val raw = f.readBytes()
        if (!FileCipher.isEncrypted(raw)) throw MailAttachmentUnreadableException("not encrypted")
        return read(f)
    }

    /** Encrypts plaintext attachment files left by older versions. Safe to run more than once. */
    fun protectLegacy(): Int {
        var n = 0
        root.walkTopDown().filter { it.isFile && it.name.endsWith(".bin") }.forEach { f ->
            if (f.length() <= MAX_FILE_BYTES + OVERHEAD && runCatching { protectedFiles().protectInPlace(f, PURPOSE) }.getOrDefault(false)) n++
        }
        return n
    }


    // ------------------------------------------------------------------------------------------------ cleanup of attachment files

    private fun safeName(id: String) = id.replace(Regex("[^A-Za-z0-9._-]"), "_")

    /** True when [f] really is inside files/mail/drafts or files/mail/outbox (canonical paths, so no ".." or symlink escape). */
    private fun insideMail(f: File): Boolean {
        val p = runCatching { f.canonicalPath }.getOrNull() ?: return false
        return listOf("drafts", "outbox", "messages").any { k ->
            val base = runCatching { File(root, k).canonicalPath }.getOrNull() ?: return@any false
            p.startsWith(base + File.separator)
        }
    }

    private fun deleteInside(f: File): Boolean = insideMail(f) && f.delete()

    /** Removes the whole attachment folder of one draft or outbox item. Returns the number of files removed. */
    fun removeItem(kind: String, id: String): Int {
        if (kind !in KINDS) return 0
        val dir = dir(kind, id)
        if (!insideMail(dir) || !dir.isDirectory) return 0
        var n = 0
        dir.listFiles()?.forEach { f -> if (f.isFile && deleteInside(f)) n++ }
        if (insideMail(dir)) dir.delete()
        return n
    }

    /** After a draft or outbox item is saved with [keep] attachments, removes its files numbered [keep] and higher (and leftover temp files). */
    fun trimItem(kind: String, id: String, keep: Int): Int {
        if (kind !in KINDS) return 0
        val dir = dir(kind, id)
        if (!insideMail(dir) || !dir.isDirectory) return 0
        var n = 0
        dir.listFiles()?.forEach { f ->
            if (!f.isFile) return@forEach
            val m = Regex("^(\\d+)\\.bin$").find(f.name)
            val stale = if (m != null) (m.groupValues[1].toLongOrNull() ?: 0L) >= keep else f.name.startsWith(".") && f.name.endsWith(".tmp")
            if (stale && deleteInside(f)) n++
        }
        return n
    }

    /**
     * Startup sweep. [liveDrafts] and [liveOutbox] are the sanitized folder names still referenced. Removes folders under
     * files/mail/drafts and files/mail/outbox that nothing references. Only those two folders are looked at; quarantine folders
     * live elsewhere (no_backup) and are never touched. The caller must only call this when the mail database opened normally.
     */
    fun sweep(liveDrafts: Set<String>, liveOutbox: Set<String>, liveMessages: Set<String> = emptySet()): Int {
        var n = 0
        for ((kind, live) in listOf("drafts" to liveDrafts, "outbox" to liveOutbox, "messages" to liveMessages)) {
            val base = File(root, kind)
            base.listFiles()?.forEach { d ->
                if (d.isDirectory && insideMail(d) && d.name !in live) {
                    d.listFiles()?.forEach { f -> if (f.isFile && deleteInside(f)) n++ }
                    if (insideMail(d)) d.delete()
                }
            }
        }
        return n
    }

    private fun messagesBase(): File? {
        val base = File(root, "messages")
        if (!base.isDirectory) return null
        // The messages folder itself must not be a symlink pointing elsewhere.
        val c = runCatching { base.canonicalPath }.getOrNull() ?: return null
        val r = runCatching { root.canonicalPath }.getOrNull() ?: return null
        return if (c == r + File.separator + "messages") base else null
    }

    private fun insideMessages(f: File): Boolean {
        val p = runCatching { f.canonicalPath }.getOrNull() ?: return false
        val base = messagesBase()?.canonicalPath ?: return false
        return p.startsWith(base + File.separator)
    }

    /** Message attachment folders under files/mail/messages with their total file bytes and newest file time. Only that folder is looked at. */
    fun messageCacheEntries(): List<MessageCacheEntry> {
        val base = messagesBase() ?: return emptyList()
        return base.listFiles().orEmpty().filter { it.isDirectory && insideMessages(it) }.map { d ->
            val files = d.listFiles().orEmpty().filter { it.isFile && insideMessages(it) }
            MessageCacheEntry(d.name, files.sumOf { it.length() }, files.maxOfOrNull { it.lastModified() } ?: d.lastModified())
        }
    }

    /** Total bytes of files under files/mail/messages. */
    fun messageCacheBytes(): Long = messageCacheEntries().sumOf { it.bytes }

    /** Removes one message's attachment folder, only if it is really inside files/mail/messages. */
    fun removeMessageCache(key: String): Int {
        val dir = dir("messages", key)
        if (!insideMessages(dir) || !dir.isDirectory) return 0
        var n = 0
        dir.listFiles()?.forEach { f -> if (f.isFile && insideMessages(f) && f.delete()) n++ }
        if (insideMessages(dir)) dir.delete()
        return n
    }

    fun folderName(id: String) = safeName(id)

    companion object {
        const val PURPOSE = "mail-attachment"
        val KINDS = setOf("drafts", "outbox", "messages")
        const val QUARANTINE_DIR = "unreadable_mail_attachments"
        const val MAX_FILE_BYTES = 5 * 1024 * 1024
        private const val OVERHEAD = 64
        const val LOCKED = "The phone's key store did not answer, so this attachment cannot be read right now. Nothing was deleted; try again later."
        const val MISSING = "An attachment of this message is missing or was set aside because it could not be unlocked. It is not sent without it."
        const val UNREADABLE = "An attachment of this message cannot be unlocked (the phone's key store was reset). It is kept on this phone, unread."
    }
}

/** One folder under files/mail/messages: its (sanitized) name, total file bytes and newest file modification time. */
internal data class MessageCacheEntry(val name: String, val bytes: Long, val modifiedMs: Long)
