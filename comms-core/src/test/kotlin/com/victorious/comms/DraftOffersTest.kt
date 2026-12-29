package com.victorious.comms

import com.victorious.comms.DraftOffers.Drop
import com.victorious.comms.DraftOffers.Offer
import com.victorious.comms.DraftOffers.Request
import com.victorious.comms.DraftOffers.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Made-up peers, chats and texts only. */
class DraftOffersTest {
    private val now = 1_000_000L
    private val req = Request("peer-a", "chat-1", "req-1", expiresAtMs = now + 60_000)
    private val grants = setOf("peer-a")
    private val scope = mapOf("peer-a" to setOf("chat-1"))

    private fun offer(
        peer: String = "peer-a", chat: String = "chat-1", id: String = "req-1",
        exp: Long = now + 30_000, text: String = "Sounds good, see you at six.",
    ) = Offer(peer, chat, id, now, exp, text)

    private fun fresh() = DraftOffers().also { it.open(req) }
    private fun dropped(r: Result) = (r as Result.Dropped).reason

    @Test fun matchingOfferIsKeptAndShownForItsConversationOnly() {
        val d = fresh()
        assertEquals(Result.Kept, d.receive(offer(), now, grants, scope))
        assertEquals("Sounds good, see you at six.", d.textFor("req-1", "chat-1", now))
        assertNull(d.textFor("req-1", "chat-2", now))
        assertEquals(listOf("req-1"), d.waiting(now))
    }

    @Test fun offerWithNoRequestIsDropped() {
        assertEquals(Drop.NO_REQUEST, dropped(DraftOffers().receive(offer(), now, grants, scope)))
    }

    @Test fun offerBoundToAnotherPeerOrConversationIsDropped() {
        val d = fresh()
        assertEquals(Drop.WRONG_PEER, dropped(d.receive(offer(peer = "peer-b"), now, grants + "peer-b", scope + ("peer-b" to setOf("chat-1")))))
        assertEquals(Drop.WRONG_CONVERSATION, dropped(d.receive(offer(chat = "chat-2"), now, grants, scope + ("peer-a" to setOf("chat-1", "chat-2")))))
        assertTrue(d.waiting(now).isEmpty())
    }

    @Test fun missingGrantOrScopeDropsTheOffer() {
        val d = fresh()
        assertEquals(Drop.NO_GRANT, dropped(d.receive(offer(), now, emptySet(), scope)))
        assertEquals(Drop.OUT_OF_SCOPE, dropped(d.receive(offer(), now, grants, mapOf("peer-a" to setOf("chat-9")))))
        assertEquals(Drop.OUT_OF_SCOPE, dropped(d.receive(offer(), now, grants, emptyMap())))
        // The request stays open, so a correct offer can still arrive.
        assertEquals(Result.Kept, d.receive(offer(), now, grants, scope))
    }

    @Test fun staleOfferIsDropped() {
        assertEquals(Drop.EXPIRED, dropped(fresh().receive(offer(exp = now), now, grants, scope)))
        assertEquals(Drop.EXPIRED, dropped(fresh().receive(offer(), now + 60_000, grants, scope)))
    }

    @Test fun expiryBeyondTheRequestOrTheCapIsDropped() {
        assertEquals(Drop.BAD_EXPIRY, dropped(fresh().receive(offer(exp = now + 60_001), now, grants, scope)))
        val long = DraftOffers()
        long.open(Request("peer-a", "chat-1", "req-1", now + 3_600_000))
        assertEquals(Drop.BAD_EXPIRY, dropped(long.receive(offer(exp = now + DraftOffers.MAX_LIFETIME_MS + 1), now, grants, scope)))
    }

    @Test fun emptyOrOversizedTextIsDropped() {
        assertEquals(Drop.EMPTY, dropped(fresh().receive(offer(text = "   "), now, grants, scope)))
        assertEquals(Drop.TOO_LONG, dropped(fresh().receive(offer(text = "x".repeat(DraftOffers.MAX_CHARS + 1)), now, grants, scope)))
    }

    @Test fun duplicateNeverOverwritesALocalEdit() {
        val d = fresh()
        d.receive(offer(), now, grants, scope)
        assertTrue(d.edit("req-1", "Make it seven.", now + 1))
        assertEquals(Drop.DUPLICATE, dropped(d.receive(offer(text = "Something else"), now + 2, grants, scope)))
        assertEquals("Make it seven.", d.textFor("req-1", "chat-1", now + 3))
    }

    @Test fun declinedOfferStaysGoneAndItsIdCannotBeReused() {
        val d = fresh()
        d.receive(offer(), now, grants, scope)
        assertTrue(d.decline("req-1"))
        assertFalse(d.decline("req-1"))
        assertNull(d.textFor("req-1", "chat-1", now))
        assertEquals(Drop.DUPLICATE, dropped(d.receive(offer(), now, grants, scope)))
        assertFalse(d.open(req))
    }

    @Test fun revokingAPeerDropsItsWaitingOffersAndRefusesLaterOnes() {
        val d = fresh()
        d.open(Request("peer-a", "chat-2", "req-2", now + 60_000))
        d.receive(offer(), now, grants, scope)
        d.revoke("peer-a")
        assertNull(d.textFor("req-1", "chat-1", now))
        assertTrue(d.waiting(now).isEmpty())
        assertEquals(Drop.REVOKED, dropped(d.receive(offer(id = "req-2", chat = "chat-2"), now, grants, scope + ("peer-a" to setOf("chat-2")))))
    }

    @Test fun revokingOnePeerLeavesAnotherPeersOfferAlone() {
        val d = fresh()
        d.open(Request("peer-b", "chat-3", "req-3", now + 60_000))
        d.receive(offer(), now, grants, scope)
        d.receive(offer(peer = "peer-b", chat = "chat-3", id = "req-3"), now, grants + "peer-b", scope + ("peer-b" to setOf("chat-3")))
        d.revoke("peer-b")
        assertEquals(listOf("req-1"), d.waiting(now))
    }

    @Test fun expiredOfferCannotBeEditedOrShown() {
        val d = fresh()
        d.receive(offer(), now, grants, scope)
        assertFalse(d.edit("req-1", "late", now + 30_000))
        assertNull(d.textFor("req-1", "chat-1", now + 30_000))
    }

    @Test fun sweepForgetsExpiredOffersAndRequests() {
        val d = fresh()
        d.open(Request("peer-a", "chat-1", "req-9", now + 10_000))
        d.receive(offer(), now, grants, scope)
        assertEquals(1, d.sweep(now + 30_000))
        assertEquals(Drop.NO_REQUEST, dropped(d.receive(offer(id = "req-9", exp = now + 9_000), now, grants, scope)))
    }

    @Test fun waitingOffersAreCapped() {
        val d = DraftOffers(maxPending = 2)
        for (i in 1..3) d.open(Request("peer-a", "chat-1", "r$i", now + 60_000))
        assertEquals(Result.Kept, d.receive(offer(id = "r1"), now, grants, scope))
        assertEquals(Result.Kept, d.receive(offer(id = "r2"), now, grants, scope))
        assertEquals(Drop.FULL, dropped(d.receive(offer(id = "r3"), now, grants, scope)))
    }

    @Test fun reusedRequestIdIsRefusedAtOpen() {
        val d = fresh()
        assertFalse(d.open(Request("peer-b", "chat-1", "req-1", now + 1)))
    }

    @Test fun noSendPathExists() {
        // The type has no send, deliver or reply member: an offer can only become text waiting for the owner.
        val names = DraftOffers::class.java.methods.map { it.name.lowercase() }
        assertTrue(names.none { it.contains("send") || it.contains("deliver") || it.contains("reply") })
    }
}
