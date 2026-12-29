package com.victorious.comms

/**
 * Rules for a draft reply that a paired peer offers back to this phone (Victorious Continuity). Pure Kotlin.
 *
 * An offer is tied to one conversation, one request ID and one expiry. It is kept only when the peer holds a grant
 * and the conversation is in the scope the owner allowed for that peer. A stale, duplicate, revoked, out-of-scope or
 * mismatched offer is dropped with a reason. The owner's local edit is kept when the same offer arrives again.
 * Declining only forgets the offer. Nothing here reads, changes or sends a message: the final recipient, SIM and
 * content review stay on the sending phone, so an accepted offer is only text waiting for the owner.
 */
class DraftOffers(private val maxLifetimeMs: Long = MAX_LIFETIME_MS, private val maxPending: Int = MAX_PENDING) {
    data class Offer(
        val peerId: String,
        val conversationKey: String,
        val requestId: String,
        val issuedAtMs: Long,
        val expiresAtMs: Long,
        val text: String,
    )

    /** What this phone sent to the peer: the request the peer may answer once. */
    data class Request(val peerId: String, val conversationKey: String, val requestId: String, val expiresAtMs: Long)

    enum class Drop { NO_REQUEST, WRONG_PEER, WRONG_CONVERSATION, NO_GRANT, OUT_OF_SCOPE, EXPIRED, BAD_EXPIRY, EMPTY, TOO_LONG, DUPLICATE, REVOKED, FULL }

    sealed class Result {
        object Kept : Result()
        data class Dropped(val reason: Drop) : Result()
    }

    private class Pending(val offer: Offer, var text: String)

    private val requests = HashMap<String, Request>()
    private val pending = LinkedHashMap<String, Pending>()
    private val seen = HashSet<String>()
    private val revokedPeers = HashSet<String>()

    /** Record a request this phone made. A second request with the same ID is ignored, so an ID is never reused. */
    fun open(request: Request): Boolean {
        require(request.requestId.isNotBlank() && request.peerId.isNotBlank() && request.conversationKey.isNotBlank())
        if (request.requestId in requests || request.requestId in seen) return false
        requests[request.requestId] = request
        return true
    }

    /** The peer's grant is withdrawn. Its open requests and waiting offers are dropped, and later offers are refused. */
    fun revoke(peerId: String) {
        revokedPeers += peerId
        requests.values.removeAll { it.peerId == peerId }
        pending.values.removeAll { it.offer.peerId == peerId }
    }

    /**
     * Take an offer. [grantedPeers] and [scope] (conversation keys the owner allowed for that peer) come from the
     * caller's current settings, so a grant removed after the request is honoured. Each request ID is answered at
     * most once; an exact repeat is a duplicate and never overwrites a local edit.
     */
    fun receive(offer: Offer, nowMs: Long, grantedPeers: Set<String>, scope: Map<String, Set<String>>): Result {
        fun drop(why: Drop): Result = Result.Dropped(why)
        if (offer.peerId in revokedPeers) return drop(Drop.REVOKED)
        val req = requests[offer.requestId]
        if (req == null) return drop(if (offer.requestId in seen) Drop.DUPLICATE else Drop.NO_REQUEST)
        if (req.peerId != offer.peerId) return drop(Drop.WRONG_PEER)
        if (req.conversationKey != offer.conversationKey) return drop(Drop.WRONG_CONVERSATION)
        if (offer.peerId !in grantedPeers) return drop(Drop.NO_GRANT)
        if (offer.conversationKey !in (scope[offer.peerId] ?: emptySet())) return drop(Drop.OUT_OF_SCOPE)
        if (nowMs >= req.expiresAtMs || nowMs >= offer.expiresAtMs) return drop(Drop.EXPIRED)
        if (offer.expiresAtMs > req.expiresAtMs || offer.expiresAtMs - nowMs > maxLifetimeMs) return drop(Drop.BAD_EXPIRY)
        if (offer.text.isBlank()) return drop(Drop.EMPTY)
        if (offer.text.length > MAX_CHARS) return drop(Drop.TOO_LONG)
        if (pending.size >= maxPending) return drop(Drop.FULL)
        requests.remove(offer.requestId)
        seen += offer.requestId
        pending[offer.requestId] = Pending(offer, offer.text)
        return Result.Kept
    }

    /** Forget requests and offers whose time has run out. Returns how many offers were dropped. */
    fun sweep(nowMs: Long): Int {
        requests.values.removeAll { nowMs >= it.expiresAtMs }
        val before = pending.size
        pending.values.removeAll { nowMs >= it.offer.expiresAtMs }
        return before - pending.size
    }

    /** The owner's edit. Returns false when the offer is gone or expired. */
    fun edit(requestId: String, newText: String, nowMs: Long): Boolean {
        val p = live(requestId, nowMs) ?: return false
        p.text = newText
        return true
    }

    /** The text to show for [requestId] in [conversationKey], with local edits kept; null when stale, revoked or bound elsewhere. */
    fun textFor(requestId: String, conversationKey: String, nowMs: Long): String? {
        val p = live(requestId, nowMs) ?: return null
        return if (p.offer.conversationKey == conversationKey) p.text else null
    }

    /** The owner says no. The offer is forgotten and its ID stays used. Nothing else changes. */
    fun decline(requestId: String): Boolean = pending.remove(requestId) != null

    /** Request IDs of offers waiting for the owner, oldest first. */
    fun waiting(nowMs: Long): List<String> = pending.filterValues { nowMs < it.offer.expiresAtMs && it.offer.peerId !in revokedPeers }.keys.toList()

    private fun live(requestId: String, nowMs: Long): Pending? {
        val p = pending[requestId] ?: return null
        if (nowMs >= p.offer.expiresAtMs || p.offer.peerId in revokedPeers) { pending.remove(requestId); return null }
        return p
    }

    companion object {
        const val MAX_LIFETIME_MS = 15 * 60 * 1000L
        const val MAX_PENDING = 20
        const val MAX_CHARS = 1600
    }
}
