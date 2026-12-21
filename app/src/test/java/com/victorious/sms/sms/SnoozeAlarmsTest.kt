package com.victorious.sms.sms

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.app.Application
import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
import android.Manifest
import android.content.ContentProvider
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.provider.Telephony
import androidx.test.core.app.ApplicationProvider
import org.robolectric.Robolectric
import org.robolectric.shadows.ShadowTelephony.ShadowSms
import com.victorious.comms.Snoozes
import com.victorious.sms.archive.ArchiveRuntime
import com.victorious.sms.ui.screens.snoozeChoices
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Android side of chat snooze (Robolectric). Real alarms, notifications and reboots are not exercised. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SnoozeAlarmsTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val hour = 3_600_000L

    private lateinit var provider: IncomingSmsNotificationsTest.InMemorySmsProvider

    @Before fun setUp() {
        clean()
        ShadowSms.setDefaultSmsPackage(ctx.packageName)
        shadowOf(ctx as Application).grantPermissions(Manifest.permission.READ_SMS, Manifest.permission.POST_NOTIFICATIONS)
        provider = Robolectric.buildContentProvider(IncomingSmsNotificationsTest.InMemorySmsProvider::class.java)
            .create(ProviderInfo().apply { authority = "sms" }).get()
    }
    @After fun clean() { ArchiveRuntime.resetForTests() }

    private fun rawArchive(sql: String, args: Array<String>? = null): Long {
        val db = SQLiteDatabase.openDatabase(ctx.getDatabasePath("archive.db").path, null, SQLiteDatabase.OPEN_READWRITE)
        try {
            if (sql.startsWith("SELECT")) return db.rawQuery(sql, args).use { it.moveToFirst(); it.getLong(0) }
            db.execSQL(sql, args ?: emptyArray<String>())
            return 0
        } finally { db.close() }
    }


    @Test fun snoozingPersistsAndUnsnoozingRemovesIt() {
        val until = System.currentTimeMillis() + 2 * hour
        SnoozeAlarms.snooze(ctx, "sms:11", until)
        assertTrue(SnoozeAlarms.isSnoozed(ctx, "sms:11"))
        assertEquals(setOf("sms:11"), SnoozeAlarms.activeKeys(ctx))
        ArchiveRuntime.resetForTests()
        assertTrue("still snoozed after reopening the archive", SnoozeAlarms.isSnoozed(ctx, "sms:11"))
        assertTrue(SnoozeAlarms.unsnooze(ctx, "sms:11"))
        assertFalse(SnoozeAlarms.isSnoozed(ctx, "sms:11"))
    }

    @Test fun anEndedSnoozeIsNoLongerActiveAndWakeRemovesIt() {
        ArchiveRuntime.get(ctx)
        rawArchive("INSERT INTO snoozes(inbox_key,until_ms,created_ms) VALUES('sms:12'," + (System.currentTimeMillis() - 1000) + ",1)")
        assertFalse(SnoozeAlarms.isSnoozed(ctx, "sms:12"))
        assertTrue(SnoozeAlarms.activeKeys(ctx).isEmpty())
        SnoozeAlarms.wake(ctx)
        assertEquals(0L, rawArchive("SELECT COUNT(*) FROM snoozes"))
    }

    @Test fun snoozingArmsOneAlarmForTheSoonestEndAndUnsnoozingTheLastClearsIt() {
        val alarms = shadowOf(ctx.getSystemService(AlarmManager::class.java))
        val base = System.currentTimeMillis()
        SnoozeAlarms.snooze(ctx, "sms:1", base + 5 * hour)
        SnoozeAlarms.snooze(ctx, "sms:2", base + 2 * hour)
        val alarm = alarms.scheduledAlarms.last()
        assertEquals(AlarmManager.RTC_WAKEUP, alarm.type)
        assertEquals(base + 2 * hour, alarm.triggerAtTime)
        SnoozeAlarms.unsnooze(ctx, "sms:1")
        SnoozeAlarms.unsnooze(ctx, "sms:2")
        SnoozeAlarms.arm(ctx)
        assertTrue(alarms.scheduledAlarms.none { shadowOf(it.operation).savedIntent.action == SnoozeAlarms.ACTION_WAKE })
    }

    @Test fun aSnoozedSmsThreadGetsNoNotificationWhileOthersStillDo() {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        fun seed(thread: Long): Long = provider.db.insertOrThrow("sms", null, ContentValues().apply {
            put("thread_id", thread); put("address", "+15550100000"); put("body", "private message body"); put("date", 2_000L); put("read", 0); put("type", Telephony.Sms.MESSAGE_TYPE_INBOX)
        })
        fun post(id: Long) = IncomingSmsNotifications.postForStoredMessage(ctx, ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, id))
        fun shown(thread: Long) = shadowOf(nm).allNotifications.any { shadowOf(nm).getNotification("incoming_sms:" + thread, 1) != null } ||
            nm.activeNotifications.any { it.tag == "incoming_sms:" + thread }
        val a = seed(10); val b = seed(20)
        SnoozeAlarms.snooze(ctx, "sms:10", System.currentTimeMillis() + hour)
        post(a)
        assertFalse("snoozed thread stays quiet", shown(10))
        post(b)
        assertTrue("other threads still alert", shown(20))
        SnoozeAlarms.unsnooze(ctx, "sms:10")
        post(a)
        assertTrue("after unsnoozing it alerts again", shown(10))
    }

    @Test fun aLockedArchiveRefusesSnoozeChangesAndHidesNoChat() {
        val engine = com.victorious.sms.atrest.FakeCipherEngine()
        val wrapper = com.victorious.sms.atrest.FakeKeyWrapper()
        com.victorious.sms.atrest.AtRest.wrapperOverride = wrapper
        ArchiveRuntime.engineOverride = engine
        try {
            ArchiveRuntime.resetForTests()
            SnoozeAlarms.snooze(ctx, "sms:31", System.currentTimeMillis() + hour)
            engine.closeAll(); ArchiveRuntime.resetForTests()
            wrapper.mode = com.victorious.sms.atrest.FakeKeyWrapper.Mode.DOWN
            ArchiveRuntime.protection(ctx)
            assertTrue(ArchiveRuntime.isLocked())
            assertTrue(runCatching { SnoozeAlarms.snooze(ctx, "sms:32", System.currentTimeMillis() + hour) }.exceptionOrNull() is SnoozeAlarms.StoreLockedException)
            assertTrue(runCatching { SnoozeAlarms.unsnooze(ctx, "sms:31") }.exceptionOrNull() is SnoozeAlarms.StoreLockedException)
            assertTrue("nothing hidden while locked", SnoozeAlarms.activeKeys(ctx).isEmpty())
            assertFalse(SnoozeAlarms.isSnoozed(ctx, "sms:31"))
            // Once the key store answers again, the earlier snooze is still there.
            wrapper.mode = com.victorious.sms.atrest.FakeKeyWrapper.Mode.OK
            engine.closeAll(); ArchiveRuntime.resetForTests()
            assertTrue(SnoozeAlarms.isSnoozed(ctx, "sms:31"))
            assertFalse(SnoozeAlarms.isSnoozed(ctx, "sms:32"))
        } finally {
            engine.closeAll()
            ArchiveRuntime.engineOverride = null
            com.victorious.sms.atrest.AtRest.wrapperOverride = null
            com.victorious.sms.atrest.AtRest.resetForTests()
        }
    }

    @Test fun theReceiverIgnoresUnknownIntents() {
        SnoozeReceiver().onReceive(ctx, Intent("com.example.UNRELATED"))
        assertTrue(SnoozeAlarms.activeKeys(ctx).isEmpty())
    }

    @Test fun choicesAreAheadAndTonightOnlyBeforeSixPm() {
        val cal = java.util.Calendar.getInstance().apply { set(java.util.Calendar.HOUR_OF_DAY, 9); set(java.util.Calendar.MINUTE, 0) }
        val morning = snoozeChoices(cal.timeInMillis)
        assertEquals(listOf("1 hour", "Tonight 6 PM", "Tomorrow 8 AM", "Next week"), morning.map { it.first })
        morning.forEach { assertTrue(it.second > cal.timeInMillis) }
        cal.set(java.util.Calendar.HOUR_OF_DAY, 21)
        assertEquals(listOf("1 hour", "Tomorrow 8 AM", "Next week"), snoozeChoices(cal.timeInMillis).map { it.first })
    }
}
