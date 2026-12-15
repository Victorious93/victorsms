package com.victorious.sms.atrest

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import java.security.SecureRandom
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Victorious Framework: at-rest keys. A data key (random 256 bits) is wrapped by a non-exportable AES-GCM key that lives in
 * the Android Keystore, and only the wrapped form is written to disk (app-private no-backup storage).
 *
 * The Keystore key is NOT tied to user authentication, so receivers that run with the screen locked (SMS intake, alarms)
 * still open the archive. That is a deliberate trade-off: this protects against copying the files off the phone (backups,
 * device transfer, a forensic image of app storage), not against someone who already controls the unlocked app.
 * Keys are never logged and never exported.
 */
interface KeyWrapper {
    /** Encrypts [plain] with the Keystore key, creating that key on first use. */
    fun wrap(plain: ByteArray): ByteArray

    /** @throws KeyLostException when the Keystore key is gone or the blob does not belong to it (permanent). */
    fun unwrap(blob: ByteArray): ByteArray
}

/** The wrapping key is gone or no longer matches (Keystore reset, app data restored onto another phone). Permanent. */
class KeyLostException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The Keystore did not answer this time. May work on the next attempt; never treated as data loss. */
class KeyUnavailableException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** AES-256-GCM in the Android Keystore. Blob: version byte 1, IV length, IV, ciphertext with tag. */
class KeystoreKeyWrapper(private val alias: String) : KeyWrapper {
    private fun keyStore(): KeyStore = try {
        KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    } catch (e: Exception) { throw KeyUnavailableException("keystore", e) }

    private fun existingKey(): SecretKey? = try {
        keyStore().getKey(alias, null) as SecretKey?
    } catch (e: UnrecoverableKeyException) { throw KeyLostException("wrapping key unrecoverable", e) }
    catch (e: KeyUnavailableException) { throw e }
    catch (e: Exception) { throw KeyUnavailableException("keystore", e) }

    private fun createKey(): SecretKey = try {
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE).apply {
            init(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setKeySize(256)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setUserAuthenticationRequired(false) // background receivers must work while the phone is locked
                    .setRandomizedEncryptionRequired(true)
                    .build(),
            )
        }.generateKey()
    } catch (e: Exception) { throw KeyUnavailableException("keystore keygen", e) }

    override fun wrap(plain: ByteArray): ByteArray {
        val key = existingKey() ?: createKey()
        return try {
            val c = Cipher.getInstance(TRANSFORM)
            c.init(Cipher.ENCRYPT_MODE, key)
            WrappedBlob.encode(c.iv, c.doFinal(plain))
        } catch (e: KeyPermanentlyInvalidatedException) { throw KeyLostException("wrapping key invalidated", e) }
        catch (e: GeneralSecurityException) { throw KeyUnavailableException("wrap", e) }
        catch (e: ProviderException) { throw KeyUnavailableException("wrap", e) }
    }

    override fun unwrap(blob: ByteArray): ByteArray {
        val (iv, body) = WrappedBlob.decode(blob)
        val key = existingKey() ?: throw KeyLostException("wrapping key missing")
        return try {
            val c = Cipher.getInstance(TRANSFORM)
            c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            c.doFinal(body)
        } catch (e: AEADBadTagException) { throw KeyLostException("wrapped key does not match", e) }
        catch (e: KeyPermanentlyInvalidatedException) { throw KeyLostException("wrapping key invalidated", e) }
        catch (e: GeneralSecurityException) { throw KeyUnavailableException("unwrap", e) }
        catch (e: ProviderException) { throw KeyUnavailableException("unwrap", e) }
    }

    companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORM = "AES/GCM/NoPadding"
    }
}

/** The on-disk shape of a wrapped key. A malformed blob is treated as a lost key, never as an empty one. */
internal object WrappedBlob {
    private const val VERSION: Byte = 1

    fun encode(iv: ByteArray, body: ByteArray): ByteArray {
        require(iv.size in 12..16)
        return byteArrayOf(VERSION, iv.size.toByte()) + iv + body
    }

    fun decode(blob: ByteArray): Pair<ByteArray, ByteArray> {
        if (blob.size < 2 + 12 + 16 + 1 || blob[0] != VERSION) throw KeyLostException("wrapped key unreadable")
        val n = blob[1].toInt()
        if (n !in 12..16 || blob.size < 2 + n + 17) throw KeyLostException("wrapped key unreadable")
        return blob.copyOfRange(2, 2 + n) to blob.copyOfRange(2 + n, blob.size)
    }
}

/** One wrapped data key stored in [file]. */
class KeyVault(private val file: File, private val wrapper: KeyWrapper) {
    /** The data key, or null when none was ever stored. */
    fun load(): ByteArray? {
        if (!file.isFile) return null
        val blob = try { file.readBytes() } catch (e: IOException) { throw KeyUnavailableException("key file", e) }
        val key = wrapper.unwrap(blob)
        if (key.size != KEY_BYTES) throw KeyLostException("wrong key size")
        return key
    }

    /** Makes and stores a new random data key (written to a temporary file, then moved into place). */
    fun create(): ByteArray {
        val key = ByteArray(KEY_BYTES).also { SecureRandom().nextBytes(it) }
        val blob = wrapper.wrap(key)
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        try {
            tmp.writeBytes(blob)
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (e: IOException) {
            tmp.delete()
            throw KeyUnavailableException("key file", e)
        }
        return key
    }

    fun exists(): Boolean = file.isFile

    /** Removes the stored wrapped key. Only called when it can no longer be unwrapped. */
    fun discard() { file.delete() }

    companion object { const val KEY_BYTES = 32 }
}
