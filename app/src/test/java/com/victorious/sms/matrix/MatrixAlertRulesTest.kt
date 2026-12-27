package com.victorious.sms.matrix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a Matrix chat alerts (plain JVM; no homeserver, no notification posted). */
class MatrixAlertRulesTest {
    private val acc = "@alex:example.org"
    private fun room(id: String, unread: Int, name: String = id) = RoomUnread(acc, id, name, unread)

    @Test fun theFirstLookOnlyRecordsTheBacklog() {
        assertTrue(MatrixAlertRules.newArrivals(null, listOf(room("!a:x", 5)), null).isEmpty())
    }

    @Test fun aRoomAlertsWhenItsUnreadCountGoesUp() {
        val before = MatrixAlertRules.counts(listOf(room("!a:x", 1), room("!b:x", 0)))
        val alerts = MatrixAlertRules.newArrivals(before, listOf(room("!a:x", 3, "Alex"), room("!b:x", 0), room("!c:x", 1)), null)
        assertEquals(listOf("Alex" to 3, "!c:x" to 1), alerts.map { it.roomName to it.unread })
        assertEquals("$acc|!a:x", alerts[0].key)
    }

    @Test fun noAlertWhenTheCountStaysOrFallsOrTheChatIsOpen() {
        val before = MatrixAlertRules.counts(listOf(room("!a:x", 2), room("!b:x", 2)))
        assertTrue(MatrixAlertRules.newArrivals(before, listOf(room("!a:x", 2), room("!b:x", 0)), null).isEmpty())
        assertTrue(MatrixAlertRules.newArrivals(before, listOf(room("!a:x", 4)), MatrixAlertRules.key(acc, "!a:x")).isEmpty())
    }
}
