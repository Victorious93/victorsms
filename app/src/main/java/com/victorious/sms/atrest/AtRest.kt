package com.victorious.sms.atrest

import android.content.Context
import android.os.Build
import java.io.File
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Victorious Framework: where at-rest keys come from. Wrapped keys live in [Context.getNoBackupFilesDir], which Android never
 * backs up or transfers; the wrapping key never leaves the Android Keystore.
 */
object AtRest {
    const val WRAP_ALIAS = "victorsms_at_rest_wrap_v1"
    const val DB_KEY_FILE = "archive_db.key"
    const val FILES_KEY_FILE = "files.key"
    private const val FILES_KEY_REPLACED = "files_key_replaced"

    /** Robolectric has no Android Keystore; tests get [TestOnlyKeyWrapper]. Never true on a phone. */
    internal val isRobolectric: Boolean get() = Build.FINGERPRINT == "robolectric"

    /** Tests may install their own wrapper (a double that fails on purpose, for example). */
    @Volatile internal var wrapperOverride: KeyWrapper? = null

    fun wrapper(): KeyWrapper = wrapperOverride ?: if (isRobolectric) TestOnlyKeyWrapper else KeystoreKeyWrapper(WRAP_ALIAS)

    fun keyDir(context: Context): File = context.applicationContext.noBackupFilesDir

    fun dbKeys(context: Context) = keyVault(context, DB_KEY_FILE)

    /** A wrapped random key kept in [keyDir] under [fileName]; each protected database has its own. */
    fun keyVault(context: Context, fileName: String) = KeyVault(File(keyDir(context), fileName), wrapper())

    @Volatile private var fileCipher: FileCipher? = null

    /**
     * The cipher for protected files, or null when the Keystore does not answer (then reads of encrypted files and all
     * protected writes fail, and plaintext is never written instead). If the stored key can no longer be unwrapped, a new key
     * is made and [filesKeyWasReplaced] turns true: files encrypted with the old key stay on disk unread.
     */
    fun files(context: Context): FileCipher? = fileCipher ?: synchronized(this) {
        fileCipher ?: run {
            val vault = KeyVault(File(keyDir(context), FILES_KEY_FILE), wrapper())
            val key = try {
                vault.load() ?: vault.create()
            } catch (e: KeyLostException) {
                try {
                    vault.discard()
                    File(keyDir(context), FILES_KEY_REPLACED).writeText(System.currentTimeMillis().toString())
                    vault.create()
                } catch (e2: KeyUnavailableException) { null }
            } catch (e: KeyUnavailableException) { null }
            key?.let { FileCipher(it).also { _ -> it.fill(0) } }?.also { fileCipher = it }
        }
    }

    fun protectedFiles(context: Context): ProtectedFiles {
        val app = context.applicationContext
        return ProtectedFiles { files(app) }
    }

    fun filesKeyWasReplaced(context: Context): Boolean = File(keyDir(context), FILES_KEY_REPLACED).exists()

    /** Encrypts plaintext files left by older versions. Safe to run more than once; skips anything it cannot convert. */
    fun protectLegacyFiles(context: Context) {
        val app = context.applicationContext
        val pf = protectedFiles(app)
        if (files(app) == null) return
        pf.protectInPlace(File(app.filesDir, "persona.txt"), Purpose.PERSONA)
        File(app.filesDir, "personas").listFiles()?.filter { it.isFile && !it.name.startsWith(".") }?.forEach { pf.protectInPlace(it, Purpose.PERSONA_LIBRARY) }
        pf.protectInPlace(File(app.filesDir, "voices.json"), Purpose.VOICES)
        pf.protectInPlace(File(app.filesDir, "spam_sms.json"), Purpose.SPAM)
        File(app.filesDir, "mms").listFiles()?.filter { it.isFile && it.name.endsWith(".pdu") }?.forEach { pf.protectInPlace(it, Purpose.MMS_RECOVERY) }
        File(app.filesDir, "voice_notes").listFiles()?.filter { it.isFile && !it.name.startsWith(".") }?.forEach { pf.protectInPlace(it, Purpose.VOICE_NOTES) }
        File(app.filesDir, "originals").listFiles()?.filter { it.isFile && !it.name.startsWith(".") }?.forEach { pf.protectInPlace(it, Purpose.ORIGINALS) }
    }

    /** Tests only. */
    internal fun resetForTests() { synchronized(this) { fileCipher = null; wrapperOverride = null } }

    object Purpose {
        const val PERSONA = "persona"
        const val PERSONA_LIBRARY = "persona-library"
        const val VOICES = "voices"
        const val ORIGINALS = "originals"
        const val SPAM = "spam-folder"
        const val MMS_RECOVERY = "mms-recovery"
        const val VOICE_NOTES = "voice-notes"
        const val CHAT_DRAFTS = "chat-drafts"
    }
}

/**
 * Robolectric only (no Android Keystore there): an AES-GCM key held in memory for the test JVM. [AtRest.wrapper] selects it
 * only when the build fingerprint is "robolectric", which no phone reports.
 */
internal object TestOnlyKeyWrapper : KeyWrapper {
    private val key = SecretKeySpec(ByteArray(32).also { SecureRandom().nextBytes(it) }, "AES")

    override fun wrap(plain: ByteArray): ByteArray {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        return WrappedBlob.encode(iv, c.doFinal(plain))
    }

    override fun unwrap(blob: ByteArray): ByteArray {
        val (iv, body) = WrappedBlob.decode(blob)
        return try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            c.doFinal(body)
        } catch (e: javax.crypto.AEADBadTagException) { throw KeyLostException("wrapped key does not match", e) }
    }
}
