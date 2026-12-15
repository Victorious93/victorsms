package com.victorious.sms.archive

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.victorious.comms.Archive
import com.victorious.comms.ImportEngine
import com.victorious.sms.atrest.AtRest
import java.io.File

/**
 * Victorious Framework: the one archive of this install. The database is encrypted with SQLCipher (key: random 256 bits,
 * wrapped by the Android Keystore, see [AtRest]); a plaintext archive from an older version is migrated on first open by
 * [ArchiveDbOpener]. Original export files are kept content-addressed under `files/originals`, AES-GCM encrypted.
 * Backup is off (allowBackup=false) and the data-extraction rules exclude these files from device transfer.
 */
object ArchiveRuntime {
    class Handle(val archive: Archive, val engine: ImportEngine)

    enum class Protection {
        /** The archive database is SQLCipher-encrypted. */
        ENCRYPTED,
        /** A plaintext archive is open because migration did not finish; it is retried at the next start. */
        NOT_YET_ENCRYPTED,
        /** The Keystore did not answer and the archive is encrypted: a temporary empty in-memory archive is open, nothing on disk was touched. */
        LOCKED,
        /** Robolectric only: plain SQLite, because SQLCipher's native library cannot load on the JVM. */
        TEST_PLAINTEXT,
    }

    /** [reason] is a fixed phrase (never data). [keptUnreadable]: an older archive that could not be unlocked was set aside. */
    data class Status(val protection: Protection, val reason: String?, val keptUnreadable: Boolean)

    @Volatile private var instance: Handle? = null
    @Volatile var status: Status? = null
        private set

    /** Tests may run the real open path with a double instead of SQLCipher. */
    @Volatile internal var engineOverride: ArchiveDbEngine? = null

    fun get(context: Context): Handle = instance ?: synchronized(this) {
        instance ?: open(context.applicationContext).also { instance = it }
    }

    /** Opens the archive if needed and reports how it is stored. */
    fun protection(context: Context): Status { get(context); return status!! }

    /** True when an archive exists on disk (plaintext or encrypted), without opening it. */
    fun exists(context: Context): Boolean {
        val dir = context.applicationContext.getDatabasePath(DB_NAME).parentFile ?: return false
        return File(dir, ArchiveDbOpener.PLAIN_NAME).exists() || File(dir, ArchiveDbOpener.ENCRYPTED_NAME).exists()
    }

    /** While locked, writes would go to a temporary archive and be lost; live recording checks this and skips. */
    fun isLocked(): Boolean = status?.protection == Protection.LOCKED

    private fun open(app: Context): Handle {
        val originals = EncryptedOriginalStore(File(app.filesDir, "originals"), AtRest.protectedFiles(app))
        val dbFile = app.getDatabasePath(DB_NAME)
        val dir = dbFile.parentFile!!.also { it.mkdirs() }
        val keptMarker = File(AtRest.keyDir(app), KEPT_MARKER)
        val engine = engineOverride
        if (engine == null && AtRest.isRobolectric) {
            val db = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
            db.enableWriteAheadLogging()
            status = Status(Protection.TEST_PLAINTEXT, null, false)
            return handle(Archive(AndroidSqlDb(db), originals))
        }
        val opener = ArchiveDbOpener(dir, File(AtRest.keyDir(app), QUARANTINE_DIR), engine ?: SqlCipherEngine(), AtRest.dbKeys(app))
        val outcome = try {
            opener.open()
        } catch (t: Throwable) {
            // For example the native library failed to load. Never touch the files; keep a plaintext archive usable.
            if (opener.encrypted.exists()) ArchiveDbOpener.Outcome.Unavailable("the encrypted archive could not be opened")
            else ArchiveDbOpener.Outcome.Plain((engine ?: SqlCipherEngine()).openPlain(opener.plain), "encryption could not start")
        }
        return when (outcome) {
            is ArchiveDbOpener.Outcome.Encrypted -> {
                if (outcome.keptUnreadable != null) runCatching { keptMarker.parentFile?.mkdirs(); keptMarker.writeText(System.currentTimeMillis().toString()) }
                status = Status(Protection.ENCRYPTED, null, keptMarker.exists())
                handle(Archive(outcome.db.sql, originals))
            }
            is ArchiveDbOpener.Outcome.Plain -> {
                status = Status(Protection.NOT_YET_ENCRYPTED, outcome.reason, keptMarker.exists())
                handle(Archive(outcome.db.sql, originals))
            }
            is ArchiveDbOpener.Outcome.Unavailable -> {
                status = Status(Protection.LOCKED, outcome.reason, keptMarker.exists())
                handle(Archive(AndroidSqlDb(SQLiteDatabase.create(null)), originals))
            }
        }
    }

    private fun handle(archive: Archive) = Handle(archive, ImportEngine(archive))

    /** Tests only: forget the open archive so each test starts clean. */
    internal fun resetForTests() { synchronized(this) { instance = null; status = null } }

    /** The plaintext name older versions used; the encrypted archive is [ArchiveDbOpener.ENCRYPTED_NAME] in the same folder. */
    const val DB_NAME = ArchiveDbOpener.PLAIN_NAME
    private const val QUARANTINE_DIR = "unreadable_archive"
    private const val KEPT_MARKER = "archive_unreadable_kept"
}
