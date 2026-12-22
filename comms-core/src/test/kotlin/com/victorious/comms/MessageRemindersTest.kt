package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Reminders on single messages (roadmap 7b): they always fire at their time and only remind. */
class MessageRemindersTest {
    private var now = Fx.BASE
    private val a: Archive = newArchive(clock = { now }).first
    private val f = FollowUps(a)
    private val live = LiveIngest(a)
    private val min = 60_000L
    private val hour = 60 * min

    private fun conv(address: String = "+1 555 010 0101"): Long {
        live.record(address, "hello there", now - hour, Direction.OUT)
        return a.conversations().first { it.title == address }.id
    }
    private fun firstMessage(c: Long) = a.messages(c).first().id
    private fun rejects(work: () -> Unit): String = try { work(); fail("expected refusal"); "" } catch (e: IllegalArgumentException) { e.message!! }

    @Test fun aMessageReminderAlwaysFiresEvenWhenAReplyArrived() {
        val c = conv()
        val r = f.addAtTime(c, firstMessage(c), now + 2 * hour)
        assertEquals(FollowKind.AT_TIME, r.kind)
        assertEquals(firstMessage(c), r.archiveMessageId)
        assertEquals(now + 2 * hour, f.nextDue())
        now += hour
        live.record("+1 555 010 0101", "reply", now, Direction.IN)
        assertTrue(f.claimDue().isEmpty())
        now += 2 * hour
        val due = f.claimDue()
        assertEquals(listOf(r.uid), due.map { it.uid })
        assertEquals(FollowState.NOTIFIED, f.get(r.uid)!!.state)
        assertTrue("handed out once", f.claimDue().isEmpty())
        assertNull(f.nextDue())
        assertTrue(f.dismiss(r.uid))
        assertEquals(FollowState.DISMISSED, f.get(r.uid)!!.state)
    }

    @Test fun severalMessageRemindersPerConversationButStillOneNoReplyReminder() {
        val c = conv()
        val m = firstMessage(c)
        val a1 = f.addAtTime(c, m, now + hour)
        val a2 = f.addAtTime(c, m, now + 2 * hour)
        val n = f.add(c, now + 3 * hour)
        assertEquals(listOf(a1.uid, a2.uid), f.openForMessages(c).map { it.uid })
        assertEquals(n.uid, f.open(c)!!.uid)
        assertTrue(rejects { f.add(c, now + 4 * hour) }.contains("already has a reminder"))
        // Cancelling the message reminders leaves the no-reply one alone.
        assertTrue(f.dismiss(a1.uid))
        assertEquals(n.uid, f.open(c)!!.uid)
    }

    @Test fun theOverallOpenCapCoversBothKinds() {
        val c = conv()
        val m = firstMessage(c)
        repeat(FollowUps.MAX_OPEN.toInt()) { i -> f.addAtTime(c, m, now + hour + i) }
        assertTrue(rejects { f.addAtTime(c, m, now + 5 * hour) }.contains("Too many open reminders"))
        assertTrue(rejects { f.add(c, now + 5 * hour) }.contains("Too many open reminders"))
    }

    @Test fun badTimesAndForeignMessagesAreRefused() {
        val c = conv()
        val other = conv("+1 555 010 0202")
        assertTrue(rejects { f.addAtTime(c, firstMessage(c), now) }.contains("at least"))
        assertTrue(rejects { f.addAtTime(c, firstMessage(c), now + 400L * 24 * hour) }.contains("one year"))
        assertTrue(rejects { f.addAtTime(c, firstMessage(other), now + hour) }.contains("no longer saved"))
        assertTrue(rejects { f.addAtTime(c, 999_999L, now + hour) }.contains("no longer saved"))
    }

    @Test fun cancellingBeforeTheTimeMeansNothingFires() {
        val c = conv()
        val r = f.addAtTime(c, firstMessage(c), now + hour)
        assertTrue(f.dismiss(r.uid))
        assertNull(f.nextDue())
        now += 2 * hour
        assertTrue(f.claimDue().isEmpty())
        assertFalse(f.dismiss(r.uid))
    }

    @Test fun aDeletedMessageLeavesTheReminderWhichStillFires() {
        val c = conv()
        val m = firstMessage(c)
        val r = f.addAtTime(c, m, now + hour)
        assertEquals("hello there", f.snippet(f.get(r.uid)!!))
        a.db.update("DELETE FROM messages WHERE id=?", m)
        assertFalse(f.messagePresent(f.get(r.uid)!!))
        assertNull(f.snippet(f.get(r.uid)!!))
        now += 2 * hour
        assertEquals(listOf(r.uid), f.claimDue().map { it.uid })
    }

    @Test fun theSnippetIsOneLineAndAtMostSixtyCharacters() {
        val c = conv()
        live.record("+1 555 010 0101", "line one\nline two " + "x".repeat(100), now - min, Direction.IN)
        val m = a.messages(c).first { it.body.startsWith("line one") }.id
        val r = f.addAtTime(c, m, now + hour)
        val s = f.snippet(r)!!
        assertEquals(60, s.length)
        assertFalse(s.contains("\n"))
        assertTrue(s.startsWith("line one line two"))
    }

    @Test fun deletingTheConversationRemovesItsMessageReminders() {
        val c = conv()
        val r = f.addAtTime(c, firstMessage(c), now + hour)
        a.deleteConversation(c)
        assertNull(f.get(r.uid))
    }
}

/** Schema v6 to v7 keeps every existing follow-up reminder and reads it as a no-reply reminder. */
class MessageReminderMigrationTest {
    private fun version(db: SqlDb) = db.one("PRAGMA user_version")?.get("user_version")?.toIntOrNull() ?: -1

    @Test fun v6FollowUpsSurviveTheV7Migration() {
        val db = JdbcSqlDb()
        (Schema.v1() + Schema.v2() + Schema.v3()).forEach(db::exec)
        db.exec("ALTER TABLE scheduled ADD COLUMN sms_address")
        db.exec("ALTER TABLE scheduled ADD COLUMN sms_subscription_id INTEGER")
        Schema.v5().forEach(db::exec)
        Schema.v6().forEach(db::exec)
        db.exec("PRAGMA user_version = 6")
        val a = Archive(db, clock = { Fx.BASE })
        LiveIngest(a).record("+1 555 010 0303", "hello", Fx.BASE - 3_600_000L, Direction.OUT)
        val c = a.conversations().first().id
        db.exec("INSERT INTO followups(uid,conversation,note,due_at,state,created,updated) VALUES('old1'," + c + ",'keep me'," + (Fx.BASE + 3_600_000L) + ",'WAITING'," + Fx.BASE + "," + Fx.BASE + ")")
        db.exec("INSERT INTO followups(uid,conversation,note,due_at,state,created,updated) VALUES('old2'," + c + ",''," + (Fx.BASE - 3_600_000L) + ",'NOTIFIED'," + (Fx.BASE - 7_200_000L) + "," + Fx.BASE + ")")
        Schema.migrate(db)
        assertEquals(9, version(db))
        assertEquals(Schema.VERSION, version(db))
        val f = FollowUps(a)
        val old1 = f.get("old1")!!
        assertEquals(FollowKind.NO_REPLY, old1.kind)
        assertNull(old1.messageRef)
        assertEquals("keep me", old1.note)
        assertEquals(FollowState.WAITING, old1.state)
        assertEquals("old2", f.open(c)!!.uid)
        assertEquals(2, f.list().size)
        // And a message reminder can be added afterwards.
        val m = a.messages(c).first().id
        assertEquals(FollowKind.AT_TIME, f.addAtTime(c, m, Fx.BASE + 7_200_000L).kind)
    }

    private class CrashInV7(val inner: JdbcSqlDb) : SqlDb by inner {
        var armed = true
        override fun exec(sql: String) {
            if (armed && sql.startsWith("ALTER TABLE followups ADD COLUMN message_ref")) throw IllegalStateException("killed")
            inner.exec(sql)
        }
    }

    @Test fun crashDuringV7RollsBackTheWholeStepAndTheNextStartFinishes() {
        val db = CrashInV7(JdbcSqlDb())
        (Schema.v1() + Schema.v2() + Schema.v3()).forEach(db::exec)
        db.exec("ALTER TABLE scheduled ADD COLUMN sms_address")
        db.exec("ALTER TABLE scheduled ADD COLUMN sms_subscription_id INTEGER")
        Schema.v5().forEach(db::exec)
        Schema.v6().forEach(db::exec)
        db.exec("PRAGMA user_version = 6")
        assertTrue(runCatching { Schema.migrate(db) }.isFailure)
        assertEquals(6, version(db))
        assertTrue("the first ALTER was rolled back with the step", db.rows("PRAGMA table_info(followups)").none { it["name"] == "kind" })
        db.armed = false
        Schema.migrate(db)
        assertEquals(9, version(db))
    }
}
