package com.victorious.sms.archive

import com.victorious.comms.SqlDb
import java.io.File

/** An open database and how to close it. */
class OpenDb(val sql: SqlDb, val close: () -> Unit)

/** Table row counts and schema version, compared before and after a migration. Counts only: no row content. */
data class DbInventory(val userVersion: Int, val counts: Map<String, Long>)

/** The database file can be opened as a file but not read with this key (wrong or lost key, or a damaged file). */
class DbUnreadableException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** How the archive database file is opened. SQLCipher on phones; a plain-SQLite double in JVM tests. */
interface ArchiveDbEngine {
    /** Opens or creates the encrypted database. @throws DbUnreadableException when the key does not open it. */
    fun open(file: File, key: ByteArray): OpenDb

    /** Opens or creates a plaintext database (only used to keep an unmigrated archive working). */
    fun openPlain(file: File): OpenDb

    /** Copies the whole plaintext database, every table including the full-text index, into a new encrypted file. */
    fun export(plain: File, dest: File, key: ByteArray)

    /** Row counts for every table (the full-text index and its shadow tables included) and user_version. */
    fun inventory(file: File, key: ByteArray?): DbInventory
}

internal object DbFiles {
    /** The database itself plus the files SQLite keeps next to it. */
    fun withSidecars(f: File): List<File> = listOf(f, File(f.path + "-wal"), File(f.path + "-shm"), File(f.path + "-journal"))

    fun deleteAll(f: File): Boolean = withSidecars(f).map { !it.exists() || it.delete() }.all { it }

    fun anyExists(f: File): Boolean = withSidecars(f).any { it.exists() }
}
