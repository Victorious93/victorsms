package com.victorious.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The owner's Outbox decisions (discard, "it arrived"). No network: items are put straight into the store. */
class OutboxDecisionsTest {
    private val store = InMemoryOutboxStore()
    private val outbox = Outbox(store, { null }, clock = { 42L })

    private fun put(state: OutState, detail: String? = null): String {
        val draft = Draft(id = "d-$state", accountId = "a", to = listOf(Addr("bob@example.test")), subject = "s", body = "t")
        store.put(OutboxItem(draft, state, detail, 1, 0L))
        return draft.id
    }

    @Test fun discardedItemsLeaveTheOutboxButKeepTheirRecord() {
        for (state in listOf(OutState.QUEUED, OutState.UNCERTAIN, OutState.FAILED)) {
            val id = put(state)
            assertTrue(store.get(id)!!.showInOutbox)
            outbox.discard(id)
            val item = store.get(id)!!
            assertEquals(OutState.FAILED, item.state)
            assertTrue(item.isDiscarded)
            assertFalse(item.showInOutbox)
        }
        assertTrue(outbox.flush().isEmpty())
        assertNull(outbox.resendAnyway("d-UNCERTAIN")?.takeIf { it.state == OutState.SENT })
    }

    @Test fun aSentOrSendingMessageCannotBeDiscarded() {
        for (state in listOf(OutState.SENT, OutState.SENDING)) {
            val id = put(state)
            outbox.discard(id)
            assertEquals(state, store.get(id)!!.state)
            assertFalse(store.get(id)!!.isDiscarded)
        }
        assertFalse(store.get("d-SENT")!!.showInOutbox)
        assertTrue(store.get("d-SENDING")!!.showInOutbox)
    }

    @Test fun anOrdinaryFailureStaysVisible() {
        put(OutState.FAILED, "550 no")
        assertTrue(store.get("d-FAILED")!!.showInOutbox)
    }

    @Test fun itArrivedOnlyAppliesToAnUncertainMessage() {
        val uncertain = put(OutState.UNCERTAIN)
        val failed = put(OutState.FAILED, "550 no")
        outbox.markSent(uncertain)
        outbox.markSent(failed)
        assertEquals(OutState.SENT, store.get(uncertain)!!.state)
        assertEquals(OutState.FAILED, store.get(failed)!!.state)
    }
}
