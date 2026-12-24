package com.victorious.sms.sms

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class IncomingSmsNotificationsTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val manager get() = app.getSystemService(NotificationManager::class.java)
    private lateinit var provider: InMemorySmsProvider

    @Before fun setup() {
        ShadowSms.setDefaultSmsPackage(app.packageName)
        shadowOf(app).grantPermissions(Manifest.permission.READ_SMS, Manifest.permission.POST_NOTIFICATIONS)
        provider = Robolectric.buildContentProvider(InMemorySmsProvider::class.java)
            .create(ProviderInfo().apply { authority = "sms" }).get()
    }

    @After fun close() { provider.db.close() }

    @Test fun alertsReplaceWithinAThreadAndOpenAnExactStoredMessageWithoutPreviews() {
        post(seed(thread = 10))
        val latest = seed(thread = 10)
        post(latest)
        post(seed(thread = 20))
        post(seed(thread = 30, read = true))

        assertEquals(2, manager.activeNotifications.size)
        val alert = manager.activeNotifications.single { it.tag.endsWith(":10") }.notification
        assertEquals(Notification.VISIBILITY_PRIVATE, alert.visibility)
        assertEquals("New SMS", alert.extras.getCharSequence(Notification.EXTRA_TITLE))
        assertEquals("Open the conversation to read and reply.", alert.extras.getCharSequence(Notification.EXTRA_TEXT))
        assertNull(alert.publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT))
        assertNull(alert.publicVersion.actions)
        assertTrue(alert.contentIntent.isImmutable)
        assertTrue(alert.actions.single().actionIntent.isImmutable)
        assertTrue(alert.actions.single().isAuthenticationRequired)
        val intent = shadowOf(alert.contentIntent).savedIntent
        assertEquals(IncomingSmsConversationActivity::class.java.name, intent.component?.className)
        assertEquals(latest, IncomingSmsNotifications.resolveTarget(app, intent.data)?.id)
        assertEquals(10L, IncomingSmsNotifications.resolveTarget(app, intent.data)?.threadId)

        provider.db.update("sms", ContentValues().apply { put("date", 99_000L) }, "_id = ?", arrayOf(latest.toString()))
        assertNull(IncomingSmsNotifications.resolveTarget(app, intent.data))
    }

    @Test fun optInDetailsNameTheSenderShowTheTextAndOfferALockedReply() {
        SmsAlertDetails.setEnabled(app, true)
        try {
            post(seed(thread = 40))
            val alert = manager.activeNotifications.single { it.tag.endsWith(":40") }.notification
            assertEquals("+15550100000", alert.extras.getCharSequence(Notification.EXTRA_TITLE))
            assertEquals("private message body", alert.extras.getCharSequence(Notification.EXTRA_TEXT))
            // The lock screen still shows only the generic title, with no text and no actions.
            assertEquals("New SMS", alert.publicVersion.extras.getCharSequence(Notification.EXTRA_TITLE))
            assertNull(alert.publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT))
            assertNull(alert.publicVersion.actions)
            val reply = alert.actions.single { it.remoteInputs?.isNotEmpty() == true }
            assertTrue(reply.isAuthenticationRequired)
            assertFalse(reply.allowGeneratedReplies)
            assertEquals(IncomingSmsReplyReceiver::class.java.name, shadowOf(reply.actionIntent).savedIntent.component?.className)
            assertTrue(alert.actions.all { it.isAuthenticationRequired })
        } finally {
            SmsAlertDetails.setEnabled(app, false)
        }
    }

    @Test fun aVerificationTextOffersCopyCodeOnlyWithOptInDetails() {
        post(seed(thread = 50, body = "Your verification code is 482913"))
        val plain = manager.activeNotifications.single { it.tag.endsWith(":50") }.notification
        assertTrue(plain.actions.none { it.title.toString() == "Copy code" })

        SmsAlertDetails.setEnabled(app, true)
        try {
            post(seed(thread = 60, body = "Your verification code is 482913"))
            val alert = manager.activeNotifications.single { it.tag.endsWith(":60") }.notification
            val copy = alert.actions.single { it.title.toString() == "Copy code" }
            assertTrue(copy.isAuthenticationRequired)
            assertTrue(copy.actionIntent.isImmutable)
            val sent = shadowOf(copy.actionIntent).savedIntent
            assertEquals(OneTimeCodeCopyReceiver::class.java.name, sent.component?.className)
            // The code itself is never carried in the intent.
            assertTrue(sent.extras == null || sent.extras!!.keySet().isEmpty())
            assertNull(alert.publicVersion.actions)

            post(seed(thread = 70))
            val ordinary = manager.activeNotifications.single { it.tag.endsWith(":70") }.notification
            assertTrue(ordinary.actions.none { it.title.toString() == "Copy code" })
        } finally {
            SmsAlertDetails.setEnabled(app, false)
        }
    }

    @Test fun aMutedChatPostsNoAlertUntilUnmuted() {
        MutedChats.mute(app, "sms:80", MutedChats.ALWAYS)
        try {
            post(seed(thread = 80))
            assertTrue(manager.activeNotifications.none { it.tag.endsWith(":80") })
            // A mute that has ended no longer silences the chat.
            MutedChats.mute(app, "sms:80", System.currentTimeMillis() - 1)
            post(seed(thread = 80))
            assertEquals(1, manager.activeNotifications.count { it.tag.endsWith(":80") })
        } finally {
            MutedChats.unmute(app, "sms:80")
        }
    }

    @Test fun olderReadActionPreservesNewerMessagesOtherThreadsAndOutgoingRows() {
        val first = seed(thread = 10)
        post(first)
        val other = seed(thread = 20)
        post(other)
        val newest = seed(thread = 10)
        post(newest)
        val outgoing = seed(thread = 10, type = Telephony.Sms.MESSAGE_TYPE_SENT)
        val repo = SmsRepository(app)
        assertTrue(repo.threads().single { it.threadId == 10L }.unread)

        IncomingSmsNotifications.markRead(app, 10, first)
        assertEquals(false, repo.inboxEntry(first)?.unread)
        assertEquals(true, repo.inboxEntry(newest)?.unread)
        assertEquals(true, repo.inboxEntry(other)?.unread)
        assertEquals(2, manager.activeNotifications.size)

        IncomingSmsNotifications.markRead(app, 10, outgoing)
        assertFalse(repo.threads().single { it.threadId == 10L }.unread)
        assertEquals(1, manager.activeNotifications.size)
        provider.db.query("sms", arrayOf("read"), "_id=?", arrayOf(outgoing.toString()), null, null, null).use {
            assertTrue(it.moveToFirst())
            assertEquals(0, it.getInt(0))
        }
    }

    private fun seed(thread: Long, read: Boolean = false, type: Int = Telephony.Sms.MESSAGE_TYPE_INBOX, body: String = "private message body"): Long =
        provider.db.insertOrThrow("sms", null, ContentValues().apply {
            put("thread_id", thread)
            put("address", "+15550100000")
            put("body", body)
            put("date", 2_000L)
            put("read", if (read) 1 else 0)
            put("type", type)
        })

    private fun post(id: Long) {
        IncomingSmsNotifications.postForStoredMessage(app, ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, id))
    }

    class InMemorySmsProvider : ContentProvider() {
        lateinit var db: SQLiteDatabase

        override fun onCreate(): Boolean {
            db = SQLiteDatabase.create(null)
            db.execSQL("CREATE TABLE sms (_id INTEGER PRIMARY KEY, thread_id INTEGER, address TEXT, body TEXT, " +
                "date INTEGER, read INTEGER, seen INTEGER, type INTEGER)")
            return true
        }

        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sortOrder: String?): Cursor {
            val where = if (uri == Telephony.Sms.Inbox.CONTENT_URI) "type = 1 AND ($selection)" else selection
            return db.query("sms", projection, where, args, null, null, sortOrder)
        }

        // Match Android's SMS update behavior, which requires the caller to constrain the row type.
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int =
            db.update("sms", values, selection, args)

        override fun getType(uri: Uri): String? = null
        override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int = error("Unexpected delete")
        override fun insert(uri: Uri, values: ContentValues?): Uri? = error("Unexpected insert")
    }
}
