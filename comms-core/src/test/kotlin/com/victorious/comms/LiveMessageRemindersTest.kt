package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Reminders set from the SMS thread and Matrix room screens (roadmap 7b): kept outside any saved conversation, only remind. */
class LiveMessageRemindersTest {
    private var now = Fx.BASE
    private val pair = newArchive(clock = { now })
    private val a: Archive = pair.first
    private val f = FollowUps(a)
    private val hour = 3_600_000L
    private val thread = ReminderPlace.SmsThread(12, "+1 555 010 0101")
    private val room = ReminderPlace.MatrixRoom("@me:example.org", "!abc:example.org")
    private fun rejects(work: () -> Unit): String = try { work(); fail("expected refusal"); "" } catch (e: IllegalArgumentException) { e.message!! }

    @Test fun anSmsReminderKeepsItsChatAndPreviewAndFiresOnce() {
        val r = f.addForLiveMessage(MessageRef.SmsProviderMessage(901), thread, "+1 555 010 0101", "Pick up   the\ncake at 5", now + 2 * hour, "  call back ")
        assertEquals(FollowKind.AT_TIME, r.kind)
        assertEquals(FollowUps.OUTSIDE_ARCHIVE, r.conversation)
        assertEquals("sms:901", r.messageRef)
        assertNull("not a saved message", r.archiveMessageId)
        assertEquals(thread, ReminderPlace.parse(r.place))
        assertEquals("Pick up the cake at 5", r.preview)
        assertEquals("call back", r.note)
        assertTrue(r.outsideArchive)
        assertTrue("cannot be checked here, so treated as present", f.messagePresent(r))
        assertEquals("Pick up the cake at 5", f.snippet(r))
        assertEquals(listOf(r.uid), f.openForPlace(thread).map { it.uid })
        assertTrue(f.openForPlace(room).isEmpty())
        now += 2 * hour
        assertEquals(listOf(r.uid), f.claimDue().map { it.uid })
        assertTrue(f.claimDue().isEmpty())
        assertTrue("a fired reminder stays open until dismissed", f.openForPlace(thread).isNotEmpty())
        assertTrue(f.dismiss(r.uid))
        assertTrue(f.openForPlace(thread).isEmpty())
    }

    @Test fun mmsAndMatrixRemindersUseTheirOwnForms() {
        val mms = f.addForLiveMessage(MessageRef.MmsProviderMessage(7), thread, "Alex", "", now + hour)
        assertEquals("mms:7", mms.messageRef)
        assertNull("a picture with no text has no preview", f.snippet(mms))
        val ev = MessageRef.MatrixEvent("!abc:example.org", "\$e1:example.org")
        val mx = f.addForLiveMessage(ev, room, "Team room", "x".repeat(200), now + hour)
        assertEquals(ev, MessageRef.parse(mx.messageRef))
        assertEquals(60, mx.preview.length)
        assertEquals(listOf(mx.uid), f.openForPlace(room).map { it.uid })
    }

    @Test fun mismatchedChatsAndSavedMessagesAreRefused() {
        assertTrue(rejects { f.addForLiveMessage(MessageRef.SmsProviderMessage(1), room, "t", "p", now + hour) }.contains("SMS thread"))
        assertTrue(rejects { f.addForLiveMessage(MessageRef.MatrixEvent("!abc:example.org", "\$e"), thread, "t", "p", now + hour) }.contains("own room"))
        assertTrue(rejects { f.addForLiveMessage(MessageRef.MatrixEvent("!other:example.org", "\$e"), room, "t", "p", now + hour) }.contains("own room"))
        assertTrue(rejects { f.addForLiveMessage(MessageRef.ArchiveMessage(1), thread, "t", "p", now + hour) }.contains("addAtTime"))
        assertTrue(rejects { f.addForLiveMessage(MessageRef.SmsProviderMessage(1), ReminderPlace.SmsThread(1, "a|b"), "t", "p", now + hour) }.contains("cannot be stored"))
        rejects { f.addForLiveMessage(MessageRef.SmsProviderMessage(1), thread, "t", "p", now + 1_000) }
        rejects { f.addForLiveMessage(MessageRef.SmsProviderMessage(1), thread, "t", "p", now + FollowUps.MAX_AHEAD_MS + hour) }
        assertTrue(f.list().isEmpty())
    }

    @Test fun deletingASavedConversationLeavesLiveRemindersAlone() {
        val r = f.addForLiveMessage(MessageRef.SmsProviderMessage(3), thread, "t", "p", now + hour)
        LiveIngest(a).record("+1 555 010 0202", "hello", now - hour, Direction.OUT)
        a.deleteConversation(a.conversations().first().id)
        assertEquals(FollowState.WAITING, f.get(r.uid)!!.state)
    }

    @Test fun theV9StepIsAdditiveAndSafeToRepeat() {
        val db = pair.second
        db.exec("ALTER TABLE followups DROP COLUMN place")
        db.exec("ALTER TABLE followups DROP COLUMN title")
        db.exec("ALTER TABLE followups DROP COLUMN preview")
        db.exec("PRAGMA user_version = 8")
        Schema.migrate(db)
        assertEquals("9", db.rows("PRAGMA user_version")[0]["user_version"])
        Schema.migrateV9(db) // columns present: nothing to do, no "duplicate column" failure
        assertEquals(FollowKind.AT_TIME, f.addForLiveMessage(MessageRef.SmsProviderMessage(4), thread, "t", "p", now + hour).kind)
    }
}

class ReminderPlaceTest {
    @Test fun roundTrips() {
        for (p in listOf(ReminderPlace.SmsThread(1, "+1 555 010 0101"), ReminderPlace.SmsThread(99, "alex@example.org"), ReminderPlace.MatrixRoom("@me:ex.org", "!r:ex.org"))) {
            assertEquals(p, ReminderPlace.parse(p.encode()))
        }
    }

    @Test fun badFormsAreRefused() {
        for (t in listOf(
            null, "", "smsthread:", "smsthread:0|+1", "smsthread:-1|+1", "smsthread:1|", "smsthread:1| +1", "smsthread:1|a|b", "smsthread:x|+1",
            "smsthread:1|+1\n", "matrixroom:", "matrixroom:me|!r", "matrixroom:@me|r", "matrixroom:@me|!r|x", "matrixroom:@m e|!r", "room:@me|!r",
            "smsthread:1|" + "5".repeat(121), "matrixroom:@me|!" + "r".repeat(ReminderPlace.MAX_LENGTH),
        )) assertNull(t, ReminderPlace.parse(t))
    }
}
