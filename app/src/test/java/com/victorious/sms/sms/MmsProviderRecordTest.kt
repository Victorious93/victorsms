package com.victorious.sms.sms

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.Telephony
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowTelephony.ShadowSms
import java.io.File

/** Sent-MMS provider record (review bug 9) and the private incoming-MMS alert. Robolectric; no carrier, no device. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MmsProviderRecordTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val manager get() = app.getSystemService(NotificationManager::class.java)
    private lateinit var mms: InMemoryMmsProvider
    private val key = "0123456789abcdef0123456789abcdef"
    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1, 2, 3)
    private val amr = "#!AMR\n".toByteArray(Charsets.US_ASCII) + byteArrayOf(9, 9)

    @Before fun setup() {
        ShadowSms.setDefaultSmsPackage(app.packageName)
        shadowOf(app).grantPermissions(Manifest.permission.READ_SMS, Manifest.permission.POST_NOTIFICATIONS)
        mms = Robolectric.buildContentProvider(InMemoryMmsProvider::class.java).create(ProviderInfo().apply { authority = "mms" }).get()
        Robolectric.buildContentProvider(ThreadIdProvider::class.java).create(ProviderInfo().apply { authority = "mms-sms" }).get()
    }

    @After fun close() {
        mms.db.close()
        CarrierMms.resetForTests()
        app.getDatabasePath("carrier_mms.db").delete()
    }

    private fun parts() = MmsSendPdu.parts("caption ✓", listOf(MmsSendPdu.Media("image/png", png), MmsSendPdu.Media("audio/amr", amr)))

    @Test fun sentMmsIsRecordedInTheOutboxWithItsSimPartsAndAddresses() {
        val id = MmsStore.insertOutgoing(app, key, "+15550100000", 3, parts(), nowMs = 1_700_000_000_000)!!
        mms.db.rawQuery("SELECT msg_box, m_type, tr_id, sub_id, read, thread_id, date FROM pdu WHERE _id=?", arrayOf("$id")).use {
            assertTrue(it.moveToFirst())
            assertEquals(Telephony.Mms.MESSAGE_BOX_OUTBOX, it.getInt(0))
            assertEquals(128, it.getInt(1))
            assertEquals(key, it.getString(2))
            assertEquals(3, it.getInt(3))
            assertEquals(1, it.getInt(4))
            assertEquals(77L, it.getLong(5))
            assertEquals(1_700_000_000L, it.getLong(6))
        }
        val partRows = mms.db.rawQuery("SELECT ct, name, text, _id FROM part WHERE mid=? ORDER BY seq", arrayOf("$id")).use { c ->
            buildList { while (c.moveToNext()) add(listOf(c.getString(0), c.getString(1), c.getString(2), c.getString(3))) }
        }
        assertEquals(listOf("text/plain", "image/png", "audio/amr"), partRows.map { it[0] })
        assertEquals(listOf("caption.txt", "image-1.png", "audio-2.amr"), partRows.map { it[1] })
        assertEquals("caption ✓", partRows[0][2])
        assertTrue(png.contentEquals(mms.partFile(partRows[1][3].toLong()).readBytes()))
        assertTrue(amr.contentEquals(mms.partFile(partRows[2][3].toLong()).readBytes()))
        val addrs = mms.db.rawQuery("SELECT address, type FROM addr WHERE msg_id=? ORDER BY type", arrayOf("$id")).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0) to c.getInt(1)) }
        }
        assertEquals(listOf("insert-address-token" to 137, "+15550100000" to 151), addrs)
    }

    @Test fun anExistingRowWithTheSameTransactionIsReusedNotDuplicated() {
        val first = MmsStore.insertOutgoing(app, key, "+15550100000", 1, parts())
        val second = MmsStore.insertOutgoing(app, key, "+15550100000", 1, parts())
        assertEquals(first, second)
        assertEquals(1L, android.database.DatabaseUtils.queryNumEntries(mms.db, "pdu"))
    }

    @Test fun notTheDefaultSmsAppWritesNothingBecauseAndroidSavesItThen() {
        ShadowSms.setDefaultSmsPackage("com.example.other")
        assertNull(MmsStore.insertOutgoing(app, key, "+15550100000", 1, parts()))
        assertEquals(0L, android.database.DatabaseUtils.queryNumEntries(mms.db, "pdu"))
        assertFalse(MmsStore.finishOutgoing(app, 1, true))
    }

    @Test fun theSendResultMovesTheRowOnceToSentOrFailed() {
        val ok = MmsStore.insertOutgoing(app, key, "+15550100000", 1, parts())!!
        assertTrue(MmsStore.finishOutgoing(app, ok, success = true))
        assertFalse("a second callback changes nothing", MmsStore.finishOutgoing(app, ok, success = false))
        assertEquals(Telephony.Mms.MESSAGE_BOX_SENT, box(ok))
        val bad = MmsStore.insertOutgoing(app, "f".repeat(32), "+15550100000", 1, parts())!!
        assertTrue(MmsStore.finishOutgoing(app, bad, success = false))
        assertEquals(Telephony.Mms.MESSAGE_BOX_FAILED, box(bad))
    }

    @Test fun carrierCallbackUpdatesTheRecordedRowAndARepeatIsIgnored() {
        val journal = CarrierMms.journal(app)
        val prepared = CarrierMms.Prepared(key, "+15550100000", SmsSim(2, "SIM 2"), byteArrayOf(1), parts())
        journal.claim(key, prepared.address, prepared.sim, "digest", 1L)
        CarrierMms.recordOutgoing(app, journal, prepared)
        CarrierMms.recordOutgoing(app, journal, prepared)
        assertEquals(1L, android.database.DatabaseUtils.queryNumEntries(mms.db, "pdu"))
        val row = journal.providerId(key)!!
        val callback = Intent(CarrierMms.ACTION_SENT).setData(Uri.parse("victorsms://mms-send/$key"))
        CarrierMms.complete(app, callback, 7)
        assertEquals(Telephony.Mms.MESSAGE_BOX_FAILED, box(row))
        CarrierMms.complete(app, callback, Activity.RESULT_OK)
        assertEquals("the first result stands", Telephony.Mms.MESSAGE_BOX_FAILED, box(row))
    }

    @Test fun incomingMmsAlertShowsNoSenderOrContentAndOpensTheExactRow() {
        val id = seedInbox(thread = 10)
        IncomingSmsNotifications.postForStoredMms(app, id)
        val alert = manager.activeNotifications.single { it.tag.endsWith(":10") }.notification
        assertEquals(Notification.VISIBILITY_PRIVATE, alert.visibility)
        assertEquals("New SMS", alert.extras.getCharSequence(Notification.EXTRA_TITLE))
        assertEquals("Open the conversation to read and reply.", alert.extras.getCharSequence(Notification.EXTRA_TEXT))
        assertNull(alert.publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT))
        assertTrue(alert.actions.single().isAuthenticationRequired)
        assertTrue(alert.contentIntent.isImmutable)
        val text = alert.extras.toString()
        assertFalse(text.contains("+15550100000"))
        val target = shadowOf(alert.contentIntent).savedIntent.data
        assertEquals("incoming-mms", target?.authority)
        val entry = IncomingSmsNotifications.resolveTarget(app, target)!!
        assertEquals(id, entry.id); assertTrue(entry.mms); assertEquals(10L, entry.threadId)
        assertNull("an SMS id is never resolved as MMS", IncomingSmsNotifications.resolveTarget(app,
            target!!.buildUpon().authority("incoming-sms").build()))
    }

    @Test fun readAndSilencedMmsDoNotAlert() {
        IncomingSmsNotifications.postForStoredMms(app, seedInbox(thread = 11, read = true))
        assertTrue(manager.activeNotifications.isEmpty())
    }

    @Test fun markReadClearsOnlyOlderMmsAndKeepsTheAlertWhileNewerOnesAreUnread() {
        val first = seedInbox(thread = 10)
        IncomingSmsNotifications.postForStoredMms(app, first)
        val newest = seedInbox(thread = 10)
        val other = seedInbox(thread = 20)
        val repo = SmsRepository(app)
        IncomingSmsNotifications.markRead(app, repo.mmsInboxEntry(first)!!)
        assertEquals(false, repo.mmsInboxEntry(first)?.unread)
        assertEquals(true, repo.mmsInboxEntry(newest)?.unread)
        assertEquals(true, repo.mmsInboxEntry(other)?.unread)
        assertEquals(1, manager.activeNotifications.size)
        IncomingSmsNotifications.markRead(app, repo.mmsInboxEntry(newest)!!)
        assertTrue(manager.activeNotifications.isEmpty())
    }

    private fun box(id: Long) = mms.db.rawQuery("SELECT msg_box FROM pdu WHERE _id=?", arrayOf("$id")).use { it.moveToFirst(); it.getInt(0) }

    private fun seedInbox(thread: Long, read: Boolean = false): Long {
        val id = mms.db.insertOrThrow("pdu", null, ContentValues().apply {
            put("thread_id", thread); put("msg_box", 1); put("date", 2_000L); put("read", if (read) 1 else 0); put("m_type", 132)
        })
        mms.db.insertOrThrow("addr", null, ContentValues().apply { put("msg_id", id); put("address", "+15550100000"); put("type", 137) })
        return id
    }

    class ThreadIdProvider : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor =
            MatrixCursor(arrayOf("_id")).apply { addRow(arrayOf(77L)) }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
    }

    /** Just enough of Android's MMS provider: messages (pdu), parts with files, and addresses. */
    class InMemoryMmsProvider : ContentProvider() {
        lateinit var db: SQLiteDatabase
        private lateinit var dir: File

        override fun onCreate(): Boolean {
            db = SQLiteDatabase.create(null)
            db.execSQL("CREATE TABLE pdu (_id INTEGER PRIMARY KEY, thread_id INTEGER, msg_box INTEGER, m_type INTEGER, date INTEGER, " +
                "read INTEGER, seen INTEGER, tr_id TEXT, sub_id INTEGER)")
            db.execSQL("CREATE TABLE part (_id INTEGER PRIMARY KEY, mid INTEGER, seq INTEGER, ct TEXT, name TEXT, text TEXT)")
            db.execSQL("CREATE TABLE addr (_id INTEGER PRIMARY KEY, msg_id INTEGER, address TEXT, type INTEGER)")
            dir = File(System.getProperty("java.io.tmpdir"), "mms-parts-" + System.nanoTime()).apply { mkdirs() }
            return true
        }

        fun partFile(id: Long) = File(dir, "$id.bin")

        private fun table(name: String, values: ContentValues): ContentValues {
            val cols = db.rawQuery("PRAGMA table_info($name)", null).use { c -> buildSet { while (c.moveToNext()) add(c.getString(1)) } }
            values.keySet().filter { it !in cols }.forEach { db.execSQL("ALTER TABLE $name ADD COLUMN $it") }
            return values
        }

        private fun box(uri: Uri): Int? = when (uri.pathSegments.firstOrNull()) { "inbox" -> 1; "sent" -> 2; "outbox" -> 4; else -> null }

        override fun insert(uri: Uri, values: ContentValues?): Uri? {
            val v = ContentValues(values ?: ContentValues())
            val seg = uri.pathSegments
            return when {
                seg.size == 1 && box(uri) != null -> {
                    v.put("msg_box", box(uri)); Uri.parse("content://mms/" + db.insertOrThrow("pdu", null, table("pdu", v)))
                }
                seg.size == 2 && seg[1] == "part" -> {
                    v.put("mid", seg[0].toLong()); Uri.parse("content://mms/part/" + db.insertOrThrow("part", null, table("part", v)))
                }
                seg.size == 2 && seg[1] == "addr" -> {
                    v.put("msg_id", seg[0].toLong()); Uri.parse("content://mms/${seg[0]}/addr/" + db.insertOrThrow("addr", null, table("addr", v)))
                }
                else -> error("Unexpected insert $uri")
            }
        }

        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sortOrder: String?): Cursor {
            val seg = uri.pathSegments
            if (seg.size == 2 && seg[1] == "addr") {
                return db.query("addr", projection, "msg_id = ${seg[0].toLong()}" + (selection?.let { " AND ($it)" } ?: ""), args, null, null, sortOrder)
            }
            if (seg.size == 2 && seg[1] == "part") {
                return db.query("part", projection, "mid = ${seg[0].toLong()}" + (selection?.let { " AND ($it)" } ?: ""), args, null, null, sortOrder)
            }
            val where = listOfNotNull(box(uri)?.let { "msg_box = $it" }, selection?.let { "($it)" }).joinToString(" AND ").ifEmpty { null }
            return db.query("pdu", projection, where, args, null, null, sortOrder)
        }

        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int {
            val seg = uri.pathSegments
            val id = seg.singleOrNull()?.toLongOrNull()
            val where = listOfNotNull(id?.let { "_id = $it" }, box(uri)?.let { "msg_box = $it" }, selection?.let { "($it)" }).joinToString(" AND ")
            return db.update("pdu", values, where.ifEmpty { null }, args)
        }

        override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int =
            db.delete("pdu", "_id = ?", arrayOf(uri.lastPathSegment))

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val file = partFile(uri.lastPathSegment!!.toLong())
            file.createNewFile()
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))
        }

        override fun getType(uri: Uri): String? = null
    }
}
