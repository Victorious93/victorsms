package com.victorious.sms.matrix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unread Matrix threads (plain JVM; no homeserver). */
class ThreadReadsTest {
    @Test fun aNewerReplyFromSomeoneElseIsUnread() {
        assertTrue(ThreadReads.unread(latestMs = 200, latestIsMine = false, lastSeenMs = 100, baselineMs = 50))
        assertTrue(ThreadReads.unread(latestMs = 200, latestIsMine = false, lastSeenMs = null, baselineMs = 50))
    }

    @Test fun yourOwnReplySeenRepliesAndOldThreadsAreNotUnread() {
        assertFalse(ThreadReads.unread(200, latestIsMine = true, lastSeenMs = 100, baselineMs = 50))
        assertFalse(ThreadReads.unread(200, latestIsMine = false, lastSeenMs = 200, baselineMs = 50))
        assertFalse("threads from before the feature was first used stay quiet", ThreadReads.unread(40, false, null, baselineMs = 50))
    }

    @Test fun pruningKeepsTheNewestMarks() {
        val marks = (1L..5L).associate { "k$it" to it }
        assertEquals(setOf("k4", "k5"), ThreadReads.prune(marks, max = 2).keys)
        assertEquals(marks, ThreadReads.prune(marks, max = 5))
    }

    @Test fun keysSeparateAccountsRoomsAndThreads() {
        assertEquals("a|!r:x|\$e", ThreadReads.key("a", "!r:x", "\$e"))
    }
}
