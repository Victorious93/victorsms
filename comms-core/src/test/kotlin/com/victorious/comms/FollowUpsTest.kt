package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Follow-up reminders: they remind the owner if nobody replied, and nothing else. */
class FollowUpsTest {
    private var now = Fx.BASE
    private val a: Archive = newArchive(clock = { now }).first
    private val f = FollowUps(a)
    private val live = LiveIngest(a)
    private val min = 60_000L
    private val hour = 60 * min

    private fun conv(address: String = "+1 555 010 0101"): Long {
        live.record(address, "hello", now - hour, Direction.OUT)
        return a.conversations().first { it.title == address }.id
    }
    private fun rejects(work: () -> Unit): String = try { work(); fail("expected refusal"); "" } catch (e: IllegalArgumentException) { e.message!! }

    @Test fun aReminderWaitsAndNothingFiresBeforeItsTime() {
        val c = conv()
        val r = f.add(c, now + 4 * hour, "  ask about the quote ")
        assertEquals(FollowState.WAITING, r.state)
        assertEquals("ask about the quote", r.note)
        assertEquals(now + 4 * hour, f.nextDue())
        assertTrue(f.claimDue().isEmpty())
        now += 3 * hour
        assertTrue(f.claimDue().isEmpty())
        assertEquals(FollowState.WAITING, f.get(r.uid)!!.state)
    }

    @Test fun withNoReplyItFiresOnceAndStaysVisibleUntilDismissed() {
        val c = conv()
        val r = f.add(c, now + hour)
        now += 2 * hour
        val due = f.claimDue()
        assertEquals(listOf(r.uid), due.map { it.uid })
        assertEquals(FollowState.NOTIFIED, due[0].state)
        assertTrue("handed out once", f.claimDue().isEmpty())
        assertEquals(r.uid, f.open(c)!!.uid)
        assertNull("nothing waiting, so no more alarms", f.nextDue())
        assertTrue(f.dismiss(r.uid))
        assertNull(f.open(c))
        assertFalse(f.dismiss(r.uid))
    }

    @Test fun aReplyThatArrivedMeanwhileMakesItAnsweredAndSilent() {
        val c = conv()
        val r = f.add(c, now + 2 * hour)
        now += hour
        live.record("+1 555 010 0101", "sorry, yes!", now, Direction.IN)
        assertTrue(f.hasReply(f.get(r.uid)!!))
        now += 2 * hour
        assertTrue("nothing to show", f.claimDue().isEmpty())
        assertEquals(FollowState.ANSWERED, f.get(r.uid)!!.state)
    }

    @Test fun onlyMessagesReceivedAfterTheReminderWasSetCountAsAReply() {
        val c = conv()
        live.record("+1 555 010 0101", "an old incoming text", now - 30 * min, Direction.IN)
        val r = f.add(c, now + hour)
        assertFalse(f.hasReply(r))
        live.record("+1 555 010 0101", "my own later text", now + 10 * min, Direction.OUT)
        assertFalse("my own messages are not replies", f.hasReply(f.get(r.uid)!!))
        now += 2 * hour
        assertEquals(1, f.claimDue().size)
    }

    @Test fun aLateReminderIsStillShown() {
        val c = conv()
        f.add(c, now + hour)
        now += 5 * 24 * hour // the phone was off for days
        assertEquals(1, f.claimDue().size)
    }

    @Test fun oneOpenReminderPerConversationAndTimesAreChecked() {
        val c = conv()
        val r = f.add(c, now + hour)
        assertTrue(rejects { f.add(c, now + 2 * hour) }.contains("already has a reminder"))
        f.dismiss(r.uid)
        f.add(c, now + 2 * hour)
        val d = conv("+1 555 010 0102")
        assertTrue(rejects { f.add(d, now + 1_000) }.contains("at least"))
        assertTrue(rejects { f.add(d, now - hour) }.contains("at least"))
        assertTrue(rejects { f.add(d, now + FollowUps.MAX_AHEAD_MS + hour) }.contains("one year"))
        assertTrue(rejects { f.add(9999, now + hour) }.contains("does not exist"))
    }

    @Test fun theNoteIsCappedAndOnlyTheOwnersTextIsKept() {
        val c = conv()
        val r = f.add(c, now + hour, "x".repeat(1000))
        assertEquals(FollowUps.MAX_NOTE, r.note.length)
    }

    @Test fun theNumberOfOpenRemindersIsLimited() {
        for (i in 0 until FollowUps.MAX_OPEN.toInt()) f.add(conv("+1 555 020 %04d".format(i)), now + hour)
        assertTrue(rejects { f.add(conv("+1 555 030 0000"), now + hour) }.contains("Too many"))
    }

    @Test fun listShowsOpenOnesFirstSoonestFirstThenFinished() {
        val c1 = conv("+1 555 010 0201"); val c2 = conv("+1 555 010 0202"); val c3 = conv("+1 555 010 0203")
        val late = f.add(c1, now + 5 * hour); val soon = f.add(c2, now + hour); val gone = f.add(c3, now + 2 * hour)
        f.dismiss(gone.uid)
        assertEquals(listOf(soon.uid, late.uid, gone.uid), f.list().map { it.uid })
    }

    @Test fun finishedRemindersAreTrimmed() {
        val c = conv()
        repeat(FollowUps.KEEP_FINISHED + 10) { val r = f.add(c, now + hour); f.dismiss(r.uid) }
        val kept = f.list(500).size
        assertTrue("trimmed to about the limit, was " + kept, kept in FollowUps.KEEP_FINISHED..FollowUps.KEEP_FINISHED + 1)
    }

    @Test fun deletingTheConversationDeletesItsReminders() {
        val c = conv()
        val r = f.add(c, now + hour)
        a.deleteConversation(c)
        assertNull(f.get(r.uid))
        assertNull(f.nextDue())
    }

    @Test fun anOldArchiveGainsTheTableWithoutLosingAnything() {
        val db = JdbcSqlDb()
        (Schema.v1() + Schema.v2() + Schema.v3()).forEach(db::exec)
        db.exec("ALTER TABLE scheduled ADD COLUMN sms_address TEXT")
        db.exec("ALTER TABLE scheduled ADD COLUMN sms_subscription_id INTEGER")
        db.exec("PRAGMA user_version = 4")
        db.exec("""INSERT INTO scheduled(uid,conversation,body,send_at,state,created,updated) VALUES('q',1,'kept',2000,'PENDING',1000,1000)""")
        val arc = Archive(db, clock = { 5000 })
        assertEquals(Schema.VERSION.toString(), db.rows("PRAGMA user_version")[0]["user_version"])
        assertEquals("kept", Scheduler(arc).get("q")!!.body)
        assertTrue(FollowUps(arc).list().isEmpty())
    }
}
