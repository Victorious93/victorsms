package com.victorious.sms.archive

import com.victorious.sms.atrest.KeyLostException
import com.victorious.sms.atrest.KeyUnavailableException
import com.victorious.sms.atrest.KeyVault
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Victorious Framework: opens the archive database encrypted, migrating a plaintext one first.
 *
 * Order of a migration (each step must succeed before the next):
 * 1. export the plaintext database into a temporary encrypted file;
 * 2. compare row counts of every table (the full-text index included) and user_version between the two;
 * 3. move the temporary file to its final name in one atomic rename. From here on the encrypted file is the archive;
 * 4. open the encrypted file at its final path; only then delete the plaintext file and its sidecars.
 * A failure in 1 to 3 deletes only the temporary file and opens the plaintext archive as before; the next launch tries again.
 * A crash after 3 leaves plaintext leftovers, which the next launch deletes once the encrypted file has opened.
 *
 * If the key can no longer be unwrapped while an encrypted file exists, that file is moved (never deleted) into [quarantineDir]
 * and a new empty encrypted archive is started, and the outcome says so. Nothing is ever deleted that has not been copied and
 * verified, or moved aside.
 */
class ArchiveDbOpener(
    private val dbDir: File,
    private val quarantineDir: File,
    private val engine: ArchiveDbEngine,
    private val keys: KeyVault,
    plainName: String = PLAIN_NAME,
    encryptedName: String = ENCRYPTED_NAME,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    val plain = File(dbDir, plainName)
    val encrypted = File(dbDir, encryptedName)
    val temporary = File(dbDir, encryptedName + ".tmp")

    sealed class Outcome {
        /** The archive is encrypted. [migrated]: a plaintext archive was converted now. [keptUnreadable]: an older encrypted copy that could not be unlocked was moved here. */
        data class Encrypted(val db: OpenDb, val migrated: Boolean, val keptUnreadable: File?) : Outcome()

        /** Migration did not finish; the plaintext archive is open and unchanged and will be tried again next launch. [reason] is a fixed phrase, never data. */
        data class Plain(val db: OpenDb, val reason: String) : Outcome()

        /** The Keystore did not answer and only an encrypted archive exists: nothing can be opened this time. Nothing was moved or deleted. */
        data class Unavailable(val reason: String) : Outcome()
    }

    fun open(): Outcome {
        dbDir.mkdirs()
        var kept: File? = null
        val key: ByteArray = try {
            keys.load() ?: run {
                if (encrypted.exists()) kept = quarantine() ?: return Outcome.Unavailable("could not set the unreadable archive aside")
                keys.create()
            }
        } catch (e: KeyLostException) {
            if (encrypted.exists()) kept = quarantine() ?: return Outcome.Unavailable("could not set the unreadable archive aside")
            try { keys.discard(); keys.create() } catch (e2: KeyUnavailableException) { return keystoreDown() }
        } catch (e: KeyUnavailableException) {
            return keystoreDown()
        }
        try {
            if (encrypted.exists()) {
                val db = try { engine.open(encrypted, key) } catch (e: DbUnreadableException) { null }
                if (db != null) {
                    // A previous migration finished its rename but not the cleanup: the encrypted file is the archive.
                    if (DbFiles.anyExists(plain)) DbFiles.deleteAll(plain)
                    if (DbFiles.anyExists(temporary)) DbFiles.deleteAll(temporary)
                    return Outcome.Encrypted(db, false, kept)
                }
                kept = quarantine() ?: return Outcome.Unavailable("could not set the unreadable archive aside")
            }
            if (plain.exists()) return migrate(key, kept)
            if (DbFiles.anyExists(temporary)) DbFiles.deleteAll(temporary)
            return Outcome.Encrypted(engine.open(encrypted, key), false, kept)
        } finally {
            key.fill(0)
        }
    }

    private fun keystoreDown(): Outcome =
        if (!encrypted.exists()) Outcome.Plain(engine.openPlain(plain), "the key store did not answer")
        else Outcome.Unavailable("the key store did not answer")

    private fun migrate(key: ByteArray, kept: File?): Outcome {
        try {
            DbFiles.deleteAll(temporary)
            val before = engine.inventory(plain, null)
            engine.export(plain, temporary, key)
            val after = engine.inventory(temporary, key)
            if (after != before) throw MigrationCheckFailed()
            File(temporary.path + "-journal").delete()
            if (DbFiles.withSidecars(temporary).drop(1).any { it.exists() }) throw MigrationCheckFailed()
            Files.move(temporary.toPath(), encrypted.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (e: Exception) {
            DbFiles.deleteAll(temporary)
            // encrypted did not exist when the migration started, so it only exists now if the rename itself went through.
            if (!encrypted.exists()) {
                val reason = if (e is MigrationCheckFailed) "the copy did not match" else "the copy could not be made"
                return Outcome.Plain(engine.openPlain(plain), reason)
            }
        }
        val verifiedDb = engine.open(encrypted, key)
        DbFiles.deleteAll(plain) // if this fails, the next launch removes the leftovers after opening the encrypted file
        return Outcome.Encrypted(verifiedDb, true, kept)
    }

    /** Moves an encrypted archive that cannot be unlocked into [quarantineDir]; null if it could not be moved. */
    private fun quarantine(): File? {
        quarantineDir.mkdirs()
        val stamp = clock()
        var n = 0
        var target = File(quarantineDir, "archive-unreadable-" + stamp + ".db")
        while (DbFiles.anyExists(target)) target = File(quarantineDir, "archive-unreadable-" + stamp + "-" + (++n) + ".db")
        DbFiles.withSidecars(encrypted).forEachIndexed { i, f ->
            if (!f.exists()) return@forEachIndexed
            val dest = DbFiles.withSidecars(target)[i]
            try { Files.move(f.toPath(), dest.toPath()) } catch (e: Exception) { return null }
        }
        return target
    }

    private class MigrationCheckFailed : Exception("inventory mismatch")

    companion object {
        const val PLAIN_NAME = "archive.db"
        const val ENCRYPTED_NAME = "archive-encrypted.db"
    }
}
