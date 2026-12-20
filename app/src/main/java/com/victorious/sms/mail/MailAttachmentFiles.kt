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

    /** Encrypts plaintext attachment files left by older versions. Safe to run more than once. */
    fun protectLegacy(): Int {
        var n = 0
        root.walkTopDown().filter { it.isFile && it.name.endsWith(".bin") }.forEach { f ->
            if (f.length() <= MAX_FILE_BYTES + OVERHEAD && runCatching { protectedFiles().protectInPlace(f, PURPOSE) }.getOrDefault(false)) n++
        }
        return n
    }

    companion object {
        const val PURPOSE = "mail-attachment"
        const val QUARANTINE_DIR = "unreadable_mail_attachments"
        const val MAX_FILE_BYTES = 5 * 1024 * 1024
        private const val OVERHEAD = 64
        const val LOCKED = "The phone's key store did not answer, so this attachment cannot be read right now. Nothing was deleted; try again later."
        const val MISSING = "An attachment of this message is missing or was set aside because it could not be unlocked. It is not sent without it."
        const val UNREADABLE = "An attachment of this message cannot be unlocked (the phone's key store was reset). It is kept on this phone, unread."
    }
}
