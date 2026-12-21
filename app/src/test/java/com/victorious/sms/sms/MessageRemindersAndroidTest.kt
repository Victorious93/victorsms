package com.victorious.sms.sms

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.victorious.comms.Archive
import com.victorious.comms.Direction
import com.victorious.comms.FollowKind
import com.victorious.comms.FollowState
import com.victorious.comms.FollowUps
import com.victorious.comms.LiveIngest
import com.victorious.sms.MainActivity
import com.victorious.sms.archive.AndroidSqlDb
import com.victorious.sms.ui.screens.messageReminderChoices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Message reminders on Android (Robolectric). A real alarm, notification or reboot is not exercised. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MessageRemindersAndroidTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private var now = System.currentTimeMillis()
    private val sqlDb = AndroidSqlDb(SQLiteDatabase.create(null))
    private val archive = Archive(sqlDb, clock = { now })
    private val followUps = FollowUps(archive)
    private val nm = ctx.getSystemService(NotificationManager::class.java)
    private val hour = 3_600_000L

    private fun conversation(): Long {
        LiveIngest(archive).record("Sam Example", "please call the dentist tomorrow", now - hour, Direction.IN)
        return archive.conversations().first { it.title == "Sam Example" }.id
    }
    private fun run() = FollowUpReminders.runDue(ctx, followUps) { archive.conversation(it)?.title.orEmpty() }
    private fun shown(uid: String) = shadowOf(nm).getNotification(FollowUpNotifications.tag(uid), 3)

    @Test fun aDueMessageReminderNotifiesEvenAfterAReplyAndOpensTheMessage() {
        val c = conversation()
        val m = archive.messages(c).first().id
        val r = followUps.addAtTime(c, m, now + hour)
        LiveIngest(archive).record("Sam Example", "ok", now, Direction.IN)
        now += 2 * hour
        assertEquals(1, run())
        val n = shown(r.uid)!!
        assertEquals("Message reminder", n.extras.getString(Notification.EXTRA_TITLE))
        val text = n.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
        assertTrue(text, text.contains("Sam Example") && text.contains("please call the dentist tomorrow"))
        assertEquals(Notification.VISIBILITY_PRIVATE, n.visibility)
        assertNull(n.publicVersion!!.extras.getCharSequence(Notification.EXTRA_TEXT))
        val open = shadowOf(n.contentIntent).savedIntent
        assertEquals(c, open.getLongExtra(MainActivity.EXTRA_OPEN_SAVED_CONVERSATION, -1))
        assertEquals(m, open.getLongExtra(MainActivity.EXTRA_OPEN_SAVED_MESSAGE, -1))
        assertEquals(FollowState.NOTIFIED, followUps.get(r.uid)!!.state)
        assertEquals(0, run())
    }

    @Test fun aReminderWhoseMessageIsGoneSaysSoAndOpensTheConversation() {
        val c = conversation()
        val m = archive.messages(c).first().id
        val r = followUps.addAtTime(c, m, now + hour)
        sqlDb.update("DELETE FROM messages WHERE id=?", m)
        now += 2 * hour
        assertEquals(1, run())
        val n = shown(r.uid)!!
        assertTrue(n.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains("Message no longer on this phone"))
        val open = shadowOf(n.contentIntent).savedIntent
        assertEquals(c, open.getLongExtra(MainActivity.EXTRA_OPEN_SAVED_CONVERSATION, -1))
        assertEquals(-1L, open.getLongExtra(MainActivity.EXTRA_OPEN_SAVED_MESSAGE, -1))
    }

    @Test fun aMessageReminderArmsTheSharedAlarmAndCancellingItClearsTheAlarm() {
        val alarms = shadowOf(ctx.getSystemService(AlarmManager::class.java))
        val c = conversation()
        val r = followUps.addAtTime(c, archive.messages(c).first().id, now + 3 * hour)
        FollowUpReminders.arm(ctx, followUps)
        assertEquals(now + 3 * hour, alarms.nextScheduledAlarm!!.triggerAtTime)
        followUps.dismiss(r.uid)
        FollowUpReminders.arm(ctx, followUps)
        assertNull(alarms.nextScheduledAlarm)
        assertNotNull(r)
    }

    @Test fun noReplyRemindersKeepTheirOwnNotification() {
        val c = conversation()
        LiveIngest(archive).record("Sam Example", "mine", now - hour / 2, Direction.OUT)
        val r = followUps.add(c, now + hour)
        now += 2 * hour
        assertEquals(1, run())
        assertEquals("Follow-up reminder", shown(r.uid)!!.extras.getString(Notification.EXTRA_TITLE))
        assertEquals(FollowKind.NO_REPLY, followUps.get(r.uid)!!.kind)
    }

    @Test fun timeChoicesAreInTheFutureAndTonightIsOnlyOfferedBeforeSixPm() {
        val cal = java.util.Calendar.getInstance().apply { set(java.util.Calendar.HOUR_OF_DAY, 10); set(java.util.Calendar.MINUTE, 0) }
        val morning = messageReminderChoices(cal.timeInMillis)
        assertTrue(morning.any { it.first == "Tonight 6 PM" })
        cal.set(java.util.Calendar.HOUR_OF_DAY, 20)
        val evening = messageReminderChoices(cal.timeInMillis)
        assertTrue(evening.none { it.first == "Tonight 6 PM" })
        (morning + evening).forEach { assertTrue(it.first, it.second > cal.timeInMillis - 11 * hour) }
        morning.forEach { assertTrue(it.first, it.second > cal.timeInMillis - 11 * hour) }
        assertEquals(listOf("In 1 hour", "Tomorrow 8 AM", "Next week"), evening.map { it.first })
    }
}
