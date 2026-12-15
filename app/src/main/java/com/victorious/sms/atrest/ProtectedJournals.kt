package com.victorious.sms.atrest

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.victorious.comms.SqlDb
import com.victorious.sms.archive.AndroidSqlDb
import com.victorious.sms.archive.ArchiveDbEngine
import com.victorious.sms.archive.ArchiveDbOpener
import com.victorious.sms.archive.ArchiveRuntime
import com.victorious.sms.archive.SqlCipherEngine
import java.io.File

/**
 * Victorious Framework: the SMS and MMS send journals (carrier_sms.db, carrier_mms.db: recipient numbers and message text) are
 * SQLCipher databases like the archive, each with its own random key wrapped by the same Keystore key ([AtRest]). Opening,
 * the verified migration of an older plaintext journal, key loss (the unreadable file is moved aside, never deleted) and a
 * Keystore that does not answer all follow [ArchiveDbOpener], with one difference that suits a journal: while LOCKED the journal
 * is a temporary in-memory database for this run, so sending and status callbacks still work, nothing on disk is touched,
 * and the next start tries again. Send history made during a locked run is not kept.
 */
object ProtectedJournals {
    enum class Kind(val plainName: String, val encryptedName: String, val keyFile: String, val quarantineDir: String, val keptMarker: String) {
        SMS("carrier_sms.db", "carrier_sms-encrypted.db", "sms_journal_db.key", "unreadable_sms_journal", "sms_journal_unreadable_kept"),
        MMS("carrier_mms.db", "carrier_mms-encrypted.db", "mms_journal_db.key", "unreadable_mms_journal", "mms_journal_unreadable_kept"),
    }

    class Opened(val sql: SqlDb, val status: ArchiveRuntime.Status)

    /** Tests may run the real open path with a double instead of SQLCipher. */
    @Volatile internal var engineOverride: ArchiveDbEngine? = null

    private val opened = HashMap<Kind, Opened>()

    /** Opens the journal (once per process) and reports how it is stored. */
    @Synchronized fun open(context: Context, kind: Kind): Opened = opened.getOrPut(kind) { openNow(context.applicationContext, kind) }

    /** True when a journal of this kind exists on disk, without opening it. */
    fun exists(context: Context, kind: Kind): Boolean {
        val dir = context.applicationContext.getDatabasePath(kind.plainName).parentFile ?: return false
        return File(dir, kind.plainName).exists() || File(dir, kind.encryptedName).exists()
    }

    private fun openNow(app: Context, kind: Kind): Opened {
        val dbFile = app.getDatabasePath(kind.plainName)
        val dir = dbFile.parentFile!!.also { it.mkdirs() }
        val marker = File(AtRest.keyDir(app), kind.keptMarker)
        val engine = engineOverride
        if (engine == null && AtRest.isRobolectric) {
            val db = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
            db.enableWriteAheadLogging()
            return Opened(AndroidSqlDb(db), ArchiveRuntime.Status(ArchiveRuntime.Protection.TEST_PLAINTEXT, null, false))
        }
        val opener = ArchiveDbOpener(
            dir, File(AtRest.keyDir(app), kind.quarantineDir), engine ?: SqlCipherEngine(), AtRest.keyVault(app, kind.keyFile),
            kind.plainName, kind.encryptedName,
        )
        val outcome = try {
            opener.open()
        } catch (t: Throwable) {
            // For example the native library failed to load. Never touch the files; keep a plaintext journal usable.
            if (opener.encrypted.exists()) ArchiveDbOpener.Outcome.Unavailable("the encrypted journal could not be opened")
            else ArchiveDbOpener.Outcome.Plain((engine ?: SqlCipherEngine()).openPlain(opener.plain), "encryption could not start")
        }
        return when (outcome) {
            is ArchiveDbOpener.Outcome.Encrypted -> {
                if (outcome.keptUnreadable != null) runCatching { marker.parentFile?.mkdirs(); marker.writeText(System.currentTimeMillis().toString()) }
                Opened(outcome.db.sql, ArchiveRuntime.Status(ArchiveRuntime.Protection.ENCRYPTED, null, marker.exists()))
            }
            is ArchiveDbOpener.Outcome.Plain ->
                Opened(outcome.db.sql, ArchiveRuntime.Status(ArchiveRuntime.Protection.NOT_YET_ENCRYPTED, outcome.reason, marker.exists()))
            is ArchiveDbOpener.Outcome.Unavailable ->
                Opened(AndroidSqlDb(SQLiteDatabase.create(null)), ArchiveRuntime.Status(ArchiveRuntime.Protection.LOCKED, outcome.reason, marker.exists()))
        }
    }

    /** Tests only. */
    @Synchronized internal fun resetForTests() { opened.clear() }
}
