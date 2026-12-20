package com.victorious.sms.mail

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.victorious.sms.archive.ArchiveDbEngine
import com.victorious.sms.archive.ArchiveDbOpener
import com.victorious.sms.archive.ArchiveRuntime
import com.victorious.sms.archive.DbUnreadableException
import com.victorious.sms.archive.SqlCipherEngine
import com.victorious.sms.atrest.AtRest
import net.zetetic.database.sqlcipher.SQLiteDatabase as CipherDatabase
import java.io.File

/**
 * Opens the mail cache (accounts, cached mail, drafts, outbox, sync cursors) encrypted with SQLCipher, like the archive and the
 * send journals: a random 256-bit key wrapped by the Android Keystore key ([AtRest]), in its own key file.
 *
 * Migration of a plaintext victor_mail.db from an older version follows [ArchiveDbOpener]: export to a temporary encrypted file,
 * compare row counts and schema version, atomic rename, open the final encrypted file, and only then delete the plaintext file.
 * A key that can no longer be unwrapped moves the unreadable file aside (never deletes it). A Keystore that does not answer
 * locks the mail cache for this run (a temporary in-memory database) and the next start tries again; nothing on disk is touched.
 *
 * Robolectric has no SQLCipher native library, so JVM tests use the plaintext platform database unless a test installs
 * [engineOverride].
 */
object MailStore {
    const val PLAIN_NAME = "victor_mail.db"
    const val ENCRYPTED_NAME = "victor_mail-encrypted.db"
    const val KEY_FILE = "mail_db.key"
    private const val QUARANTINE_DIR = "unreadable_mail"
    private const val KEPT_MARKER = "mail_unreadable_kept"

    internal class Opened(internal val db: MailSql, val status: ArchiveRuntime.Status, val close: () -> Unit)

    /** Tests may run the real open path with a double, or with real SQLCipher on an emulator. */
    @Volatile internal var engineOverride: ArchiveDbEngine? = null

    @Volatile var status: ArchiveRuntime.Status? = null
        private set

    @Synchronized internal fun open(context: Context): Opened {
        val app = context.applicationContext
        val opened = openNow(app)
        status = opened.status
        return opened
    }

    /** Opens the mail cache if needed and reports how it is stored (for Settings). */
    fun protection(context: Context): ArchiveRuntime.Status { open(context).close(); return status!! }

    private fun dbDir(app: Context): File = app.getDatabasePath(PLAIN_NAME).parentFile!!.also { it.mkdirs() }

    private fun keptMarker(app: Context) = File(AtRest.keyDir(app), KEPT_MARKER)

    fun fileFor(app: Context, name: String) = File(dbDir(app), name)

    private fun ensureSchema(db: MailSql) {
        val v = db.version
        if (v == 0) { MailDb.createSchema(db); setVersion(db, MailDb.VERSION) }
        else if (v < MailDb.VERSION) { MailDb.upgradeSchema(db, v, MailDb.VERSION); setVersion(db, MailDb.VERSION) }
    }

    private fun setVersion(db: MailSql, v: Int) = db.execSQL("PRAGMA user_version = " + v)

    private fun plain(file: File, protection: ArchiveRuntime.Protection, reason: String?, kept: Boolean): Opened {
        file.parentFile?.mkdirs()
        val db = SQLiteDatabase.openOrCreateDatabase(file, null)
        val sql = PlatformMailSql(db)
        ensureSchema(sql)
        return Opened(sql, ArchiveRuntime.Status(protection, reason, kept), { db.close() })
    }

    private fun cipher(file: File?, key: ByteArray?, protection: ArchiveRuntime.Protection, reason: String?, kept: Boolean): Opened {
        SqlCipherEngine.loadNative()
        // The key bytes stay alive until close: SQLCipher may open more connections later (see SqlCipherEngine.open).
        val pass = if (key == null) ByteArray(0) else SqlCipherEngine.rawKey(key)
        val db = try {
            if (file == null) CipherDatabase.create(null) else CipherDatabase.openOrCreateDatabase(file, pass, null, null, null)
        } catch (e: Exception) { pass.fill(0); throw e }
        try {
            db.rawQuery("SELECT count(*) FROM sqlite_master", arrayOf<String>()).use { it.moveToFirst() }
        } catch (e: Exception) {
            runCatching { db.close() }; pass.fill(0)
            if (e is net.zetetic.database.sqlcipher.SQLiteNotADatabaseException || e.message.orEmpty().contains("not a database")) throw DbUnreadableException("not readable with this key", e)
            throw e
        }
        val sql = CipherMailSql(db)
        ensureSchema(sql)
        return Opened(sql, ArchiveRuntime.Status(protection, reason, kept), { try { db.close() } finally { pass.fill(0) } })
    }

    private fun openNow(app: Context): Opened {
        val engine = engineOverride
        val kept = keptMarker(app).exists()
        if (engine == null && AtRest.isRobolectric) {
            return plain(File(dbDir(app), PLAIN_NAME), ArchiveRuntime.Protection.TEST_PLAINTEXT, null, kept)
        }
        val dir = dbDir(app)
        val opener = ArchiveDbOpener(dir, File(AtRest.keyDir(app), QUARANTINE_DIR), engine ?: SqlCipherEngine(), AtRest.keyVault(app, KEY_FILE), PLAIN_NAME, ENCRYPTED_NAME)
        val outcome = try {
            opener.open()
        } catch (t: Throwable) {
            // For example the native library failed to load. Never touch the files.
            if (opener.encrypted.exists()) ArchiveDbOpener.Outcome.Unavailable("the encrypted mail cache could not be opened")
            else ArchiveDbOpener.Outcome.Unavailable("encryption could not start")
        }
        return when (outcome) {
            is ArchiveDbOpener.Outcome.Encrypted -> {
                runCatching { outcome.db.close() } // the opener hands back its own handle; MailDb opens the same file itself
                if (outcome.keptUnreadable != null) runCatching { keptMarker(app).writeText(System.currentTimeMillis().toString()) }
                val vault = AtRest.keyVault(app, KEY_FILE)
                val key = try { vault.load() } catch (e: Exception) { null }
                if (key == null) cipher(null, null, ArchiveRuntime.Protection.LOCKED, "the mail key could not be read", keptMarker(app).exists())
                else if (engine != null && AtRest.isRobolectric) {
                    // JVM tests: the engine double stores plain SQLite, and SQLCipher cannot load here.
                    plain(opener.encrypted, ArchiveRuntime.Protection.ENCRYPTED, null, keptMarker(app).exists())
                } else try {
                    try { cipher(opener.encrypted, key, ArchiveRuntime.Protection.ENCRYPTED, null, keptMarker(app).exists()) } finally { key.fill(0) }
                } catch (e: Exception) {
                    cipher(null, null, ArchiveRuntime.Protection.LOCKED, "the encrypted mail cache could not be opened", keptMarker(app).exists())
                }
            }
            is ArchiveDbOpener.Outcome.Plain -> {
                runCatching { outcome.db.close() }
                plain(opener.plain, ArchiveRuntime.Protection.NOT_YET_ENCRYPTED, outcome.reason, kept)
            }
            is ArchiveDbOpener.Outcome.Unavailable ->
                if (engine != null && AtRest.isRobolectric) plain(File.createTempFile("mail-locked", ".db", app.cacheDir).also { it.deleteOnExit() }, ArchiveRuntime.Protection.LOCKED, outcome.reason, kept)
                else cipher(null, null, ArchiveRuntime.Protection.LOCKED, outcome.reason, kept)
        }
    }

    /** Tests only. */
    internal fun resetForTests() { status = null; engineOverride = null }
}
