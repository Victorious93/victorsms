package com.victorious.sms.archive

import android.database.sqlite.SQLiteDatabase as PlatformDatabase
import com.victorious.comms.Row
import com.victorious.comms.SqlDb
import net.zetetic.database.sqlcipher.SQLiteDatabase
import net.zetetic.database.sqlcipher.SQLiteNotADatabaseException
import net.zetetic.database.sqlcipher.SQLiteStatement
import java.io.File

/**
 * SQLCipher for Android (Zetetic, BSD-style Community Edition licence; see docs/MANUAL.md "Licences"). The 256-bit data key is
 * passed as a raw key (x'…' form), so no passphrase derivation runs on every open and receivers stay fast.
 */
class SqlCipherEngine : ArchiveDbEngine {
    override fun open(file: File, key: ByteArray): OpenDb {
        loadNative()
        file.parentFile?.mkdirs()
        // The database keeps a reference to this array (not a copy) and uses it again whenever it opens another
        // connection, for example when WAL is switched on below. Zeroing it early makes those connections fail with
        // "file is not a database" (found by the emulator test), so it is zeroed when the database is closed instead.
        val pass = rawKey(key)
        val db = try {
            SQLiteDatabase.openOrCreateDatabase(file, pass, null, null, null)
        } catch (e: Exception) {
            pass.fill(0)
            if (e is SQLiteNotADatabaseException) throw DbUnreadableException("not readable with this key", e)
            throw e
        }
        try {
            db.rawQuery("SELECT count(*) FROM sqlite_master", arrayOf<String>()).use { it.moveToFirst() }
            db.enableWriteAheadLogging()
        } catch (e: Exception) {
            runCatching { db.close() }
            pass.fill(0)
            if (e is SQLiteNotADatabaseException || e.message.orEmpty().contains("not a database")) throw DbUnreadableException("not readable with this key", e)
            throw e
        }
        return OpenDb(CipherSqlDb(db)) { try { db.close() } finally { pass.fill(0) } }
    }

    override fun openPlain(file: File): OpenDb {
        file.parentFile?.mkdirs()
        val db = PlatformDatabase.openOrCreateDatabase(file, null)
        db.enableWriteAheadLogging()
        return OpenDb(AndroidSqlDb(db)) { db.close() }
    }

    override fun export(plain: File, dest: File, key: ByteArray) {
        loadNative()
        // CREATE_IF_NECESSARY matters: ATTACH inherits the open flags, and without it SQLite cannot create the new
        // encrypted file ("unable to open database", found by the emulator test). The plain file always exists here.
        val db = SQLiteDatabase.openDatabase(plain.path, ByteArray(0), null, SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.CREATE_IF_NECESSARY, null, null)
        try {
            val version = db.rawQuery("PRAGMA user_version", arrayOf<String>()).use { c -> c.moveToFirst(); c.getInt(0) }
            val hex = key.joinToString("") { "%02x".format(it) }
            db.rawExecSQL("ATTACH DATABASE '" + dest.path.replace("'", "''") + "' AS victor_enc KEY \"x'" + hex + "'\"")
            try {
                // Same connection as the ATTACH above (a rawQuery may be served by another pooled connection, which
                // does not know the attached name: "invalid target database"). This is the documented SQLCipher form.
                db.rawExecSQL("SELECT sqlcipher_export('victor_enc')")
                db.rawExecSQL("PRAGMA victor_enc.user_version = " + version)
            } finally {
                db.rawExecSQL("DETACH DATABASE victor_enc")
            }
        } finally { db.close() }
    }

    override fun inventory(file: File, key: ByteArray?): DbInventory {
        loadNative()
        val pass = if (key == null) ByteArray(0) else rawKey(key)
        val db = try {
            SQLiteDatabase.openDatabase(file.path, pass, null, SQLiteDatabase.OPEN_READWRITE, null, null)
        } catch (e: Exception) { pass.fill(0); throw e }
        try {
            return countAll(
                { sql -> db.rawQuery(sql, arrayOf<String>()).use { c -> val out = ArrayList<String>(); while (c.moveToNext()) out.add(c.getString(0)); out } },
                { sql -> db.rawQuery(sql, arrayOf<String>()).use { c -> c.moveToFirst(); c.getLong(0) } },
            )
        } finally { try { db.close() } finally { pass.fill(0) } }
    }

    companion object {
        @Volatile private var loaded = false

        fun loadNative() {
            if (!loaded) synchronized(this) { if (!loaded) { System.loadLibrary("sqlcipher"); loaded = true } }
        }

        /** "x'<64 hex>'": SQLCipher's raw-key form. The caller zeroes the returned array after use. */
        internal fun rawKey(key: ByteArray): ByteArray {
            require(key.size == 32)
            val hex = "0123456789abcdef"
            val out = ByteArray(3 + 64)
            out[0] = 'x'.code.toByte(); out[1] = '\''.code.toByte(); out[out.size - 1] = '\''.code.toByte()
            key.forEachIndexed { i, b ->
                val v = b.toInt() and 0xff
                out[2 + 2 * i] = hex[v ushr 4].code.toByte(); out[3 + 2 * i] = hex[v and 0xf].code.toByte()
            }
            return out
        }

        /** Counts every table (virtual and shadow tables of the full-text index included). Names are quoted, never trusted. */
        internal fun countAll(list: (String) -> List<String>, count: (String) -> Long): DbInventory {
            val names = list("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' ORDER BY name")
            val counts = names.associateWith { n -> count("SELECT count(*) FROM \"" + n.replace("\"", "\"\"") + "\"") }
            val version = count("PRAGMA user_version").toInt()
            return DbInventory(version, counts)
        }
    }
}

/** [SqlDb] over SQLCipher's database class; the same rules as [AndroidSqlDb]. */
class CipherSqlDb(private val db: SQLiteDatabase) : SqlDb {
    override fun rows(sql: String, vararg args: Any?): List<Row> {
        val strings = Array(args.size) { i ->
            when (val v = args[i]) {
                null -> throw IllegalArgumentException("rows() cannot bind NULL (argument " + (i + 1) + "); use a literal IS NULL.")
                is Boolean -> if (v) "1" else "0"
                else -> v.toString()
            }
        }
        db.rawQuery(sql, strings).use { c ->
            val names = c.columnNames
            val out = ArrayList<Row>()
            while (c.moveToNext()) {
                val m = LinkedHashMap<String, String>()
                for (i in names.indices) if (!c.isNull(i)) m[names[i]] = c.getString(i)
                out.add(m)
            }
            return out
        }
    }

    override fun insert(sql: String, vararg args: Any?): Long = statement(sql).use { st -> bind(st, args); st.executeInsert() }

    override fun update(sql: String, vararg args: Any?): Int = statement(sql).use { st -> bind(st, args); st.executeUpdateDelete() }

    override fun exec(sql: String) = db.execSQL(sql)

    override fun <T> tx(work: () -> T): T {
        if (db.inTransaction()) return work()
        db.beginTransactionNonExclusive()
        try {
            val r = work()
            db.setTransactionSuccessful()
            return r
        } finally {
            db.endTransaction()
        }
    }

    private fun statement(sql: String): SQLiteStatement = db.compileStatement(sql)

    private fun bind(st: SQLiteStatement, args: Array<out Any?>) {
        args.forEachIndexed { i, v ->
            val n = i + 1
            when (v) {
                null -> st.bindNull(n)
                is Long -> st.bindLong(n, v)
                is Int -> st.bindLong(n, v.toLong())
                is Boolean -> st.bindLong(n, if (v) 1 else 0)
                is Double -> st.bindDouble(n, v)
                is ByteArray -> st.bindBlob(n, v)
                else -> st.bindString(n, v.toString())
            }
        }
    }
}
