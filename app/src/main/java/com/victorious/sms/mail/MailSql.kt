package com.victorious.sms.mail

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase as PlatformDatabase
import net.zetetic.database.sqlcipher.SQLiteDatabase as CipherDatabase

/**
 * The small part of the SQLite API that [MailDb] uses, so the same mail code runs on the platform database
 * (Robolectric tests, and a plaintext mail cache that could not be migrated yet) and on SQLCipher (phones).
 */
internal interface MailSql {
    val version: Int
    fun execSQL(sql: String)
    fun execSQL(sql: String, args: Array<out Any?>)
    fun query(table: String, columns: Array<String>?, selection: String?, args: Array<String>?, groupBy: String?, having: String?, orderBy: String?): Cursor
    fun insertWithOnConflict(table: String, nullColumnHack: String?, values: ContentValues, conflict: Int): Long
    fun delete(table: String, where: String?, args: Array<String>?): Int
    fun beginTransaction()
    fun setTransactionSuccessful()
    fun endTransaction()
    fun close()
}

internal class PlatformMailSql(private val db: PlatformDatabase) : MailSql {
    override val version: Int get() = db.version
    override fun execSQL(sql: String) = db.execSQL(sql)
    override fun execSQL(sql: String, args: Array<out Any?>) = db.execSQL(sql, args)
    override fun query(table: String, columns: Array<String>?, selection: String?, args: Array<String>?, groupBy: String?, having: String?, orderBy: String?): Cursor =
        db.query(table, columns, selection, args, groupBy, having, orderBy)
    override fun insertWithOnConflict(table: String, nullColumnHack: String?, values: ContentValues, conflict: Int): Long =
        db.insertWithOnConflict(table, nullColumnHack, values, conflict)
    override fun delete(table: String, where: String?, args: Array<String>?): Int = db.delete(table, where, args)
    override fun beginTransaction() = db.beginTransaction()
    override fun setTransactionSuccessful() = db.setTransactionSuccessful()
    override fun endTransaction() = db.endTransaction()
    override fun close() = db.close()
}

internal class CipherMailSql(private val db: CipherDatabase) : MailSql {
    override val version: Int get() = db.version
    override fun execSQL(sql: String) = db.execSQL(sql)
    override fun execSQL(sql: String, args: Array<out Any?>) = db.execSQL(sql, args)
    override fun query(table: String, columns: Array<String>?, selection: String?, args: Array<String>?, groupBy: String?, having: String?, orderBy: String?): Cursor =
        db.query(table, columns, selection, args, groupBy, having, orderBy)
    override fun insertWithOnConflict(table: String, nullColumnHack: String?, values: ContentValues, conflict: Int): Long =
        db.insertWithOnConflict(table, nullColumnHack, values, conflict)
    override fun delete(table: String, where: String?, args: Array<String>?): Int = db.delete(table, where, args)
    override fun beginTransaction() = db.beginTransaction()
    override fun setTransactionSuccessful() = db.setTransactionSuccessful()
    override fun endTransaction() = db.endTransaction()
    override fun close() = db.close()
}

/** The same values as android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE (identical in SQLCipher). */
internal const val MAIL_CONFLICT_REPLACE = 5
