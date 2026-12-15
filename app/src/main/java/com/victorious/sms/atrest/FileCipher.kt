package com.victorious.sms.atrest

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-256-GCM for small app-private files (persona text, saved personas, voice consent list, original import files), with a
 * data key from a [KeyVault]. Format: 8-byte magic, 12-byte IV, ciphertext with 16-byte tag. The [purpose] string is bound as
 * associated data, so a file from one store cannot be swapped into another.
 */
class FileCipher(key: ByteArray) {
    private val spec = SecretKeySpec(key.copyOf(), "AES")
    private val random = SecureRandom()

    fun encrypt(plain: ByteArray, purpose: String): ByteArray {
        val iv = ByteArray(12).also { random.nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, spec, GCMParameterSpec(128, iv))
        c.updateAAD(purpose.toByteArray(Charsets.UTF_8))
        return MAGIC + iv + c.doFinal(plain)
    }

    /** @throws java.security.GeneralSecurityException if the data was changed, or belongs to another key or purpose. */
    fun decrypt(blob: ByteArray, purpose: String): ByteArray {
        require(isEncrypted(blob) && blob.size >= MAGIC.size + 12 + 16) { "not an encrypted file" }
        val iv = blob.copyOfRange(MAGIC.size, MAGIC.size + 12)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, spec, GCMParameterSpec(128, iv))
        c.updateAAD(purpose.toByteArray(Charsets.UTF_8))
        return c.doFinal(blob, MAGIC.size + 12, blob.size - MAGIC.size - 12)
    }

    companion object {
        /** "VSENC" + version 1 + two zero bytes: cannot be the start of a UTF-8 text file a person wrote. */
        val MAGIC = byteArrayOf(0x56, 0x53, 0x45, 0x4E, 0x43, 0x01, 0x00, 0x00)

        fun isEncrypted(blob: ByteArray): Boolean = blob.size >= MAGIC.size && MAGIC.indices.all { blob[it] == MAGIC[it] }
    }
}

/** An encrypted file exists but cannot be read now (key lost or Keystore not answering). Its bytes are left untouched. */
class ProtectedFileUnreadableException(message: String) : IOException(message)

/**
 * Reads and writes protected files. Plaintext files written by older versions are still read, and [protectInPlace] converts
 * them. Writes never fall back to plaintext: with no key they fail instead.
 */
class ProtectedFiles(private val cipher: () -> FileCipher?) {
    private fun tmpFor(f: File) = File(f.parentFile, "." + f.name + ".tmp")

    fun readBytes(f: File, purpose: String): ByteArray? {
        if (!f.isFile) return null
        val raw = f.readBytes()
        if (!FileCipher.isEncrypted(raw)) return raw // written before encryption existed; converted by protectInPlace
        val c = cipher() ?: throw ProtectedFileUnreadableException("storage key unavailable")
        return try { c.decrypt(raw, purpose) } catch (e: Exception) { throw ProtectedFileUnreadableException("cannot decrypt") }
    }

    fun readText(f: File, purpose: String): String? = readBytes(f, purpose)?.toString(Charsets.UTF_8)

    /** Replaces [f] atomically (temporary file, then move). */
    fun writeBytes(f: File, purpose: String, data: ByteArray) {
        val c = cipher() ?: throw ProtectedFileUnreadableException("storage key unavailable")
        f.parentFile?.mkdirs()
        val tmp = tmpFor(f)
        try {
            tmp.writeBytes(c.encrypt(data, purpose))
            Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { tmp.delete() }
    }

    fun writeText(f: File, purpose: String, text: String) = writeBytes(f, purpose, text.toByteArray(Charsets.UTF_8))

    /** Creates [f] only if it does not exist yet, in one filesystem step. @throws java.nio.file.FileAlreadyExistsException */
    fun writeNew(f: File, purpose: String, data: ByteArray) {
        val c = cipher() ?: throw ProtectedFileUnreadableException("storage key unavailable")
        f.parentFile?.mkdirs()
        Files.write(f.toPath(), c.encrypt(data, purpose), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
    }

    /**
     * Encrypts a plaintext file in place: writes the encrypted copy, checks it decrypts to the same bytes, then moves it over
     * the original. Returns false (and changes nothing) when the file is missing, already encrypted, or no key is available.
     */
    fun protectInPlace(f: File, purpose: String): Boolean {
        if (!f.isFile) return false
        val raw = f.readBytes()
        if (FileCipher.isEncrypted(raw)) return false
        val c = cipher() ?: return false
        val enc = c.encrypt(raw, purpose)
        if (!c.decrypt(enc, purpose).contentEquals(raw)) return false
        val tmp = tmpFor(f)
        return try {
            tmp.writeBytes(enc)
            Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            true
        } catch (_: IOException) { false } finally { tmp.delete() }
    }
}
