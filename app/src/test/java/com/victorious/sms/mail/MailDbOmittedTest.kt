
package com.victorious.sms.mail

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.victorious.mail.MailMessage
import com.victorious.mail.SyncState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The mail cache keeps the names of attachments left out for size, and upgrading an older cache keeps every row. Synthetic mail only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MailDbOmittedTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Before fun fresh() { ctx.deleteDatabase("victor_mail.db") }
    @After fun clean() { ctx.deleteDatabase("victor_mail.db") }

    private fun msg(uid: Long, omitted: List<String> = emptyList()) = MailMessage(
        "acct", "INBOX", uid, "<m" + uid + "@example.test>", null, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(),
        "synthetic subject", 1000L + uid, "synthetic body", null, emptyList(), false, omitted,
    )

    private fun sync(db: MailDb, vararg m: MailMessage) = db.storeSync(SyncState("acct", "INBOX", 1L, 99L), m.toList(), false)

    @Test fun omittedNamesSurviveARoundTripAndAnEmptyListStaysEmpty() {
        val db = MailDb(ctx)
        sync(db, msg(1), msg(2, listOf("big.bin", "huge.zip")))
        val back = db.messages("acct").associateBy { it.uid }
        assertEquals(emptyList<String>(), back.getValue(1).omittedAttachments)
        assertEquals(listOf("big.bin", "huge.zip"), back.getValue(2).omittedAttachments)
        db.close()
        assertEquals(listOf("big.bin", "huge.zip"), MailDb(ctx).messages("acct").first { it.uid == 2L }.omittedAttachments)
    }

    @Test fun namesAreCleanedBeforeTheyAreStored() {
        val db = MailDb(ctx)
        sync(db, msg(3, listOf("a\u0000b\n.bin", "", "x".repeat(400))))
        val names = db.messages("acct").single().omittedAttachments
        assertEquals("ab .bin", names[0])
        assertEquals("attachment", names[1])
        assertEquals(120, names[2].length)
    }

    @Test fun upgradingAnOlderCacheKeepsEveryRowAndReadsAnEmptyList() {
        // A version 1 cache, as an earlier app version left it: message JSON without the "omitted" key.
        val path = ctx.getDatabasePath("victor_mail.db").also { it.parentFile?.mkdirs() }
        val old = SQLiteDatabase.openOrCreateDatabase(path, null)
        old.execSQL("CREATE TABLE accounts(id TEXT PRIMARY KEY, json TEXT NOT NULL)")
        old.execSQL("CREATE TABLE messages(account_id TEXT, folder TEXT, uid INTEGER, thread_key TEXT, date_ms INTEGER, seen INTEGER, json TEXT NOT NULL, PRIMARY KEY(account_id, folder, uid))")
        old.execSQL("CREATE INDEX messages_thread ON messages(account_id, thread_key)")
        old.execSQL("CREATE TABLE sync(account_id TEXT, folder TEXT, uidvalidity INTEGER, lastuid INTEGER, PRIMARY KEY(account_id, folder))")
        old.execSQL("CREATE TABLE outbox(draft_id TEXT PRIMARY KEY, account_id TEXT, state TEXT, detail TEXT, attempts INTEGER, updated_ms INTEGER, json TEXT NOT NULL)")
        old.execSQL("CREATE TABLE drafts(draft_id TEXT PRIMARY KEY, account_id TEXT, updated_ms INTEGER, json TEXT NOT NULL)")
        for (uid in 1..3) {
            val json = "{\"mid\":null,\"irt\":null,\"refs\":[],\"from\":[],\"rt\":[],\"to\":[],\"cc\":[],\"subject\":\"old " + uid + "\",\"text\":\"body\",\"html\":null,\"atts\":[],\"date\":" + (1000 + uid) + ",\"account\":\"acct\",\"folder\":\"INBOX\",\"uid\":" + uid + "}"
            old.execSQL("INSERT INTO messages VALUES('acct','INBOX',?,'k',?,0,?)", arrayOf<Any>(uid, 1000 + uid, json))
        }
        old.version = 1
        old.close()

        val db = MailDb(ctx)
        val rows = db.messages("acct")
        assertEquals(3, rows.size)
        assertEquals(listOf("old 1", "old 2", "old 3"), rows.map { it.subject })
        assertTrue(rows.all { it.omittedAttachments.isEmpty() })
        assertEquals(2, db.readableDatabase.version)
        sync(db, msg(4, listOf("later.bin")))
        assertEquals(listOf("later.bin"), db.messages("acct").first { it.uid == 4L }.omittedAttachments)
        assertEquals(4, db.messages("acct").size)
    }

    @Test fun anOddOmittedValueDoesNotLoseTheMessage() {
        val db = MailDb(ctx)
        sync(db, msg(5))
        db.writableDatabase.execSQL("UPDATE messages SET json = replace(json, '\"omitted\":[]', '\"omitted\":[1, null, \"ok.bin\"]') WHERE uid=5")
        assertEquals(listOf("ok.bin"), db.messages("acct").single().omittedAttachments)
    }
}
