package com.victorious.sms.archive

import com.victorious.comms.OriginalStore
import com.victorious.sms.atrest.AtRest
import com.victorious.sms.atrest.ProtectedFiles
import java.io.File

/**
 * Original import files (the exports a conversation was imported from), content-addressed by SHA-256 like
 * [com.victorious.comms.DirOriginalStore], but encrypted with AES-256-GCM. Files saved by older versions are still read and
 * are converted by [AtRest.protectLegacyFiles]. An encrypted original that can no longer be decrypted reads as missing.
 */
class EncryptedOriginalStore(private val dir: File, private val files: ProtectedFiles) : OriginalStore {
    init { dir.mkdirs() }

    private fun file(sha: String): File {
        require(sha.matches(Regex("[0-9a-f]{64}"))) { "bad digest" }
        return File(dir, sha)
    }

    override fun put(sha256: String, bytes: ByteArray) {
        val f = file(sha256)
        if (!f.exists()) files.writeBytes(f, AtRest.Purpose.ORIGINALS, bytes)
    }

    override fun get(sha256: String): ByteArray? = runCatching { files.readBytes(file(sha256), AtRest.Purpose.ORIGINALS) }.getOrNull()

    override fun delete(sha256: String) { file(sha256).delete() }
}
