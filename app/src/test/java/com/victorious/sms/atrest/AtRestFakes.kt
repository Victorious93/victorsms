package com.victorious.sms.atrest

import android.database.sqlite.SQLiteDatabase
import com.victorious.sms.archive.AndroidSqlDb
import com.victorious.sms.archive.ArchiveDbEngine
import com.victorious.sms.archive.DbInventory
import com.victorious.sms.archive.DbUnreadableException
import com.victorious.sms.archive.OpenDb
import com.victorious.sms.archive.SqlCipherEngine
import java.io.File
import java.io.IOException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Test double for the Android Keystore (Robolectric has none). [mode] simulates a lost key or a Keystore that does not answer. */
class FakeKeyWrapper : KeyWrapper {
    enum class Mode { OK, LOST, DOWN }
    var mode = Mode.OK
    var wraps = 0
    private var key = SecretKeySpec(ByteArray(32).also { SecureRandom().nextBytes(it) }, "AES")

    /** Like a Keystore reset: the old wrapping key is gone and a new one will be made on the next wrap. */
    fun reset() { key = SecretKeySpec(ByteArray(32).also { SecureRandom().nextBytes(it) }, "AES") }

    override fun wrap(plain: ByteArray): ByteArray {
        if (mode == Mode.DOWN) throw KeyUnavailableException("down")
        wraps++
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        return WrappedBlob.encode(iv, c.doFinal(plain))
    }

    override fun unwrap(blob: ByteArray): ByteArray {
        when (mode) {
            Mode.DOWN -> throw KeyUnavailableException("down")
            Mode.LOST -> throw KeyLostException("lost")
            Mode.OK -> Unit
        }
        val (iv, body) = WrappedBlob.decode(blob)
        return try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            c.doFinal(body)
        } catch (e: javax.crypto.AEADBadTagException) { throw KeyLostException("mismatch", e) }
    }
}

/**
 * Stands in for SQLCipher on the JVM, where its native library cannot load. Files are plain SQLite with a marker table holding
 * the key's fingerprint, so a wrong key, or a plaintext file opened as encrypted, fails like SQLCipher's "not a database".
 * It proves the migration ORDER and failure handling; real encryption is covered by the instrumented test on an emulator.
 */
class FakeCipherEngine : ArchiveDbEngine {
    var failExport = false
    var dropRowAfterExport = false
    val opened = ArrayList<SQLiteDatabase>()

    private fun fp(key: ByteArray) = key.joinToString("") { "%02x".format(it) }.take(16)

    private fun marker(db: SQLiteDatabase): String? = runCatching {
        db.rawQuery("SELECT k FROM __fake_cipher", null).use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()

    override fun open(file: File, key: ByteArray): OpenDb {
        val existed = file.exists()
        val db = SQLiteDatabase.openOrCreateDatabase(file, null)
        if (existed) {
            val m = marker(db)
            if (m != fp(key)) { db.close(); throw DbUnreadableException("not a database") }
        } else {
            db.execSQL("CREATE TABLE __fake_cipher(k TEXT)")
            db.execSQL("INSERT INTO __fake_cipher(k) VALUES('" + fp(key) + "')")
        }
        opened.add(db)
        return OpenDb(AndroidSqlDb(db)) { db.close() }
    }

    override fun openPlain(file: File): OpenDb {
        val db = SQLiteDatabase.openOrCreateDatabase(file, null)
        opened.add(db)
        return OpenDb(AndroidSqlDb(db)) { db.close() }
    }

    override fun export(plain: File, dest: File, key: ByteArray) {
        if (failExport) throw IOException("simulated export failure")
        val src = SQLiteDatabase.openDatabase(plain.path, null, SQLiteDatabase.OPEN_READWRITE)
        try { src.execSQL("VACUUM INTO '" + dest.path.replace("'", "''") + "'") } finally { src.close() }
        val d = SQLiteDatabase.openDatabase(dest.path, null, SQLiteDatabase.OPEN_READWRITE)
        try {
            d.execSQL("CREATE TABLE __fake_cipher(k TEXT)")
            d.execSQL("INSERT INTO __fake_cipher(k) VALUES('" + fp(key) + "')")
            if (dropRowAfterExport) d.execSQL("DELETE FROM messages WHERE id = (SELECT min(id) FROM messages)")
        } finally { d.close() }
    }

    override fun inventory(file: File, key: ByteArray?): DbInventory {
        val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE)
        try {
            if (key != null && marker(db) != fp(key)) throw DbUnreadableException("not a database")
            val inv = SqlCipherEngine.countAll(
                { sql -> db.rawQuery(sql, null).use { c -> val o = ArrayList<String>(); while (c.moveToNext()) o.add(c.getString(0)); o } },
                { sql -> db.rawQuery(sql, null).use { c -> c.moveToFirst(); c.getLong(0) } },
            )
            return inv.copy(counts = inv.counts - "__fake_cipher")
        } finally { db.close() }
    }

    fun closeAll() { opened.forEach { runCatching { it.close() } }; opened.clear() }
}
