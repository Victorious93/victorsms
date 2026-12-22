package com.victorious.sms.sms

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.victorious.comms.Archive
import com.victorious.comms.FollowUps
import com.victorious.comms.MessageRef
import com.victorious.comms.ReminderPlace
import com.victorious.sms.MainActivity
import com.victorious.sms.archive.AndroidSqlDb
import com.victorious.sms.ui.screens.reminderMarks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Reminders set from the SMS thread and Matrix rooms (roadmap 7b), on Android (Robolectric). No real alarm or device. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LiveMessageRemindersAndroidTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private var now = System.currentTimeMillis()
    private val archive = Archive(AndroidSqlDb(SQLiteDatabase.create(null)), clock = { now })
    private val followUps = FollowUps(archive)
    private val nm = ctx.getSystemService(NotificationManager::class.java)
    private val hour = 3_600_000L
    private val thread = ReminderPlace.SmsThread(41, "+1 555 010 0199")
    private val room = ReminderPlace.MatrixRoom("@me:example.org", "!team:example.org")

    // The archive title lookup must not be used for these reminders: it would find nothing.
    private fun run() = FollowUpReminders.runDue(ctx, followUps) { "" }
    private fun shown(uid: String) = shadowOf(nm).getNotification(FollowUpNotifications.tag(uid), 3)

    @Test fun anSmsReminderNamesTheThreadShowsThePreviewAndOpensTheThread() {
        val r = followUps.addForLiveMessage(MessageRef.SmsProviderMessage(77), thread, "+1 555 010 0199", "bring the charger", now + hour)
        now += 2 * hour
        assertEquals(1, run())
        val n = shown(r.uid)!!
        val text = n.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
        assertTrue(text, text.contains("+1 555 010 0199") && text.contains("bring the charger"))
        assertTrue("not called missing", !text.contains("no longer on this phone"))
        assertNull(n.publicVersion!!.extras.getCharSequence(Notification.EXTRA_TEXT))
        val open = shadowOf(n.contentIntent).savedIntent
        assertEquals(thread.encode(), open.getStringExtra(MainActivity.EXTRA_OPEN_REMINDER_PLACE))
        assertEquals(-1L, open.getLongExtra(MainActivity.EXTRA_OPEN_SAVED_CONVERSATION, -1))
        assertEquals("sms/41/%2B1%20555%20010%200199", MainActivity.reminderRoute(open.getStringExtra(MainActivity.EXTRA_OPEN_REMINDER_PLACE), matrixReady = false))
    }

    @Test fun aMatrixReminderOpensItsRoomOnlyOnceMatrixIsReady() {
        val r = followUps.addForLiveMessage(MessageRef.MatrixEvent(room.roomId, "\$ev:example.org"), room, "Team", "standup notes", now + hour)
        now += 2 * hour
        assertEquals(1, run())
        val place = shadowOf(shown(r.uid)!!.contentIntent).savedIntent.getStringExtra(MainActivity.EXTRA_OPEN_REMINDER_PLACE)
        assertEquals("room/%40me%3Aexample.org/!team%3Aexample.org", MainActivity.reminderRoute(place, matrixReady = true))
        assertNull(MainActivity.reminderRoute(place, matrixReady = false))
    }

    @Test fun badPlacesOpenNothing() {
        for (p in listOf(null, "", "saved:1", "smsthread:0|+1", "matrixroom:me|!r")) assertNull(p, MainActivity.reminderRoute(p, matrixReady = true))
    }

    @Test fun marksKeepTheEarliestTimePerMessage() {
        val a = followUps.addForLiveMessage(MessageRef.SmsProviderMessage(5), thread, "t", "p", now + 3 * hour)
        val b = followUps.addForLiveMessage(MessageRef.SmsProviderMessage(5), thread, "t", "p", now + hour)
        val c = followUps.addForLiveMessage(MessageRef.MmsProviderMessage(5), thread, "t", "", now + 2 * hour)
        assertEquals(mapOf("sms:5" to b.dueAt, "mms:5" to c.dueAt), reminderMarks(followUps.openForPlace(thread)))
        assertTrue(a.dueAt > b.dueAt)
    }
}
