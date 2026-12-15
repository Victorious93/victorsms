package com.victorious.sms.sms

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.victorious.comms.Archive
import com.victorious.comms.Direction
import com.victorious.comms.FollowState
import com.victorious.comms.FollowUps
import com.victorious.comms.LiveIngest
import com.victorious.sms.archive.AndroidSqlDb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The Android side of follow-up reminders, on Android's SQLite under Robolectric. A real alarm firing, a real notification on a
 * screen and a reboot are NOT exercised: the alarm and the notification are only inspected through Robolectric's shadows.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FollowUpRemindersTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private var now = System.currentTimeMillis()
    private val archive = Archive(AndroidSqlDb(SQLiteDatabase.create(null)), clock = { now })
    private val followUps = FollowUps(archive)
    private val nm = ctx.getSystemService(NotificationManager::class.java)
    private val hour = 3_600_000L

    private fun conversation(address: String = "Sam Example"): Long {
        LiveIngest(archive).record(address, "hello", now - hour, Direction.OUT)
        return archive.conversations().first { it.title == address }.id
    }
    private fun run() = FollowUpReminders.runDue(ctx, followUps) { archive.conversation(it)?.title.orEmpty() }
    private fun shown(uid: String) = shadowOf(nm).getNotification(FollowUpNotifications.tag(uid), 3)

    @Test fun aDueUnansweredReminderRaisesOneNotificationThatHidesItsContentOnTheLockScreen() {
        val r = followUps.add(conversation(), now + hour, "ask about the quote")
        now += 2 * hour
        assertEquals(1, run())
        val n = shown(r.uid)!!
        assertEquals("Follow-up reminder", n.extras.getString(Notification.EXTRA_TITLE))
        val text = n.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
        assertTrue(text, text.contains("Sam Example") && text.contains("ask about the quote"))
        assertEquals(Notification.VISIBILITY_PRIVATE, n.visibility)
        val pub = n.publicVersion!!
        assertEquals("Follow-up reminder", pub.extras.getString(Notification.EXTRA_TITLE))
        assertNull("the lock-screen version names nobody and repeats no note", pub.extras.getCharSequence(Notification.EXTRA_TEXT))
        assertEquals(FollowState.NOTIFIED, followUps.get(r.uid)!!.state)
        assertEquals("a second run shows nothing again", 0, run())
    }

    @Test fun anAnsweredReminderShowsNothing() {
        val c = conversation()
        val r = followUps.add(c, now + 2 * hour)
        now += hour
        LiveIngest(archive).record("Sam Example", "yes!", now, Direction.IN)
        now += 2 * hour
        assertEquals(0, run())
        assertNull(shown(r.uid))
        assertEquals(FollowState.ANSWERED, followUps.get(r.uid)!!.state)
    }

    @Test fun beforeItsTimeNothingIsShown() {
        val r = followUps.add(conversation(), now + 3 * hour)
        now += hour
        assertEquals(0, run())
        assertNull(shown(r.uid))
    }

    @Test fun withNotificationsOffTheReminderIsStillRecordedAsFiredSoTheScreenCanShowIt() {
        shadowOf(nm).setNotificationsEnabled(false)
        val c = conversation()
        val r = followUps.add(c, now + hour)
        now += 2 * hour
        assertEquals(1, run())
        assertNull(shown(r.uid))
        assertEquals(FollowState.NOTIFIED, followUps.open(c)!!.state)
    }

    @Test fun aWaitingReminderArmsOneInexactWakeupAlarmAndDismissingItClearsTheAlarm() {
        val alarms = shadowOf(ctx.getSystemService(AlarmManager::class.java))
        val r = followUps.add(conversation(), now + 5 * hour)
        FollowUpReminders.arm(ctx, followUps)
        val alarm = alarms.nextScheduledAlarm!!
        assertEquals(AlarmManager.RTC_WAKEUP, alarm.type)
        assertEquals(now + 5 * hour, alarm.triggerAtTime)
        followUps.dismiss(r.uid)
        FollowUpReminders.arm(ctx, followUps)
        assertNull(alarms.nextScheduledAlarm)
    }

    @Test fun theReceiverIgnoresIntentsItDoesNotKnow() {
        FollowUpReceiver().onReceive(ctx, Intent("com.example.UNRELATED"))
        FollowUpReceiver().onReceive(ctx, Intent())
        assertFalse(shadowOf(nm).allNotifications.any { it.extras.getString(Notification.EXTRA_TITLE) == "Follow-up reminder" })
        assertNotNull(nm)
    }
}
