package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Chat snooze (roadmap 7a): storage, expiry and limits. */
class SnoozesTest {
    private var now = Fx.BASE
    private val a: Archive = newArchive(clock = { now }).first
    private val s = Snoozes(a)
    private val hour = 3_600_000L

    private fun rejects(work: () -> Unit): String = try { work(); fail("expected refusal"); "" } catch (e: IllegalArgumentException) { e.message!! }

    @Test fun aSnoozeHidesTheChatUntilItsTimeAndThenExpires() {
        s.snooze("sms:5", now + 2 * hour)
        assertTrue(s.isSnoozed("sms:5"))
        assertEquals(setOf("sms:5"), s.activeKeys())
        assertEquals(now + 2 * hour, s.nextWake())
        now += hour
        assertTrue(s.isSnoozed("sms:5"))
        now += hour
        assertFalse(s.isSnoozed("sms:5"))
        assertTrue(s.activeKeys().isEmpty())
        assertNull(s.nextWake())
        assertEquals(1, s.expire())
        assertEquals(0, s.expire())
    }

    @Test fun unsnoozingBringsTheChatBackEarly() {
        s.snooze("mx:acct:!room", now + hour)
        assertTrue(s.unsnooze("mx:acct:!room"))
        assertFalse(s.isSnoozed("mx:acct:!room"))
        assertFalse(s.unsnooze("mx:acct:!room"))
    }

    @Test fun snoozingAgainReplacesTheEarlierTime() {
        s.snooze("sms:1", now + hour)
        s.snooze("sms:1", now + 5 * hour)
        assertEquals(1, s.active().size)
        assertEquals(now + 5 * hour, s.active().single().untilMs)
        assertEquals(now + 5 * hour, s.nextWake())
    }

    @Test fun nextWakeIsTheSoonestEnd() {
        s.snooze("sms:1", now + 5 * hour)
        s.snooze("sms:2", now + 2 * hour)
        s.snooze("mail:3", now + 9 * hour)
        assertEquals(now + 2 * hour, s.nextWake())
        assertEquals(listOf("sms:2", "sms:1", "mail:3"), s.active().map { it.key })
    }

    @Test fun badTimesBotsAndTheRowCapAreRefused() {
        assertTrue(rejects { s.snooze("sms:1", now) }.contains("at least"))
        assertTrue(rejects { s.snooze("sms:1", now + 400L * 24 * hour) }.contains("one year"))
        assertTrue(rejects { s.snooze("bot:fleet", now + hour) }.contains("cannot be snoozed"))
        assertTrue(rejects { s.snooze("", now + hour) }.contains("cannot be snoozed"))
        repeat(Snoozes.MAX_ROWS.toInt()) { i -> s.snooze("sms:" + i, now + hour) }
        assertTrue(rejects { s.snooze("sms:new", now + hour) }.contains("Too many snoozed chats"))
        // Replacing an existing snooze is still allowed at the cap, and expired rows free space.
        s.snooze("sms:0", now + 2 * hour)
        now += 3 * hour
        s.snooze("sms:new", now + hour)
    }

    @Test fun snoozesSurviveReopeningTheArchive() {
        s.snooze("sms:7", now + hour)
        val again = Snoozes(a)
        assertTrue(again.isSnoozed("sms:7"))
    }
}

/** Schema v7 to v8 adds the snoozes table and keeps existing reminders. */
class SnoozeMigrationTest {
    private fun version(db: SqlDb) = db.one("PRAGMA user_version")?.get("user_version")?.toIntOrNull() ?: -1

    private fun v7Db(): JdbcSqlDb {
        val db = JdbcSqlDb()
        Schema.migrate(db)
        db.exec("DROP TABLE snoozes")
        db.exec("PRAGMA user_version = 7")
        return db
    }

    @Test fun v7ArchiveGainsTheSnoozesTableAndKeepsItsReminders() {
        val db = v7Db()
        val a = Archive(db, clock = { Fx.BASE })
        LiveIngest(a).record("+1 555 010 0404", "hello", Fx.BASE - 3_600_000L, Direction.OUT)
        val c = a.conversations().first().id
        db.exec("INSERT INTO followups(uid,conversation,note,due_at,state,created,updated) VALUES('old1'," + c + ",'keep'," + (Fx.BASE + 3_600_000L) + ",'WAITING'," + Fx.BASE + "," + Fx.BASE + ")")
        Schema.migrate(db)
        assertEquals(8, version(db))
        assertEquals("old1", FollowUps(a).get("old1")!!.uid)
        Snoozes(a).snooze("sms:1", Fx.BASE + 3_600_000L)
        assertTrue(Snoozes(a).isSnoozed("sms:1"))
    }

    @Test fun repeatingTheV8StepIsHarmless() {
        val db = JdbcSqlDb()
        Schema.migrate(db)
        Snoozes(Archive(db, clock = { Fx.BASE })).snooze("sms:2", Fx.BASE + 3_600_000L)
        db.exec("PRAGMA user_version = 7")
        Schema.migrate(db)
        assertEquals(8, version(db))
        assertEquals(1L, db.count("SELECT COUNT(*) n FROM snoozes"))
    }
}
