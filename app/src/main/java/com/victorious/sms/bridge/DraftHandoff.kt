package com.victorious.sms.bridge

import com.victorious.comms.Archive
import com.victorious.comms.Providers
import com.victorious.sms.sms.MmsSendPdu
import java.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

object DraftCapability {
    const val OP_DELIVER = "message.draft.deliver"
    const val OP_FROM_ARCHIVE = "message.draft.from_archive"
    const val OP_STATUS = "message.draft.status"
    const val OP_MEDIA_TARGET = "message.draft.media_target"
    val deliver = CapabilityDescriptor(OP_DELIVER, kind = "action", remoteAllowed = true, requiresConfirm = true)
    val fromArchive = CapabilityDescriptor(OP_FROM_ARCHIVE, kind = "action", remoteAllowed = true, requiresConfirm = true)
    val status = CapabilityDescriptor(OP_STATUS, kind = "read", remoteAllowed = true, requiresConfirm = false)
}

enum class DraftState { RECEIVED, DECLINED, SUBMITTED, FAILED, UNKNOWN }

data class IncomingDraft(
    val draftId: String, val caller: CallerIdentity, val channel: String, val to: List<String>, val cc: List<String>, val bcc: List<String>,
    val subject: String, val body: String, val accountHint: String?, val attachments: List<Triple<String, String, String>>,    // name, mime, base64
    val contentHash: String, val origin: String, val expiresAtMs: Long, @Volatile var state: DraftState = DraftState.RECEIVED, @Volatile var detail: String? = null,
    val conversation: String? = null,
)

/**
 * Desktop-prepared drafts (VictorLinux → DroidCommand → here). DELIVERY NEVER SENDS: a draft just appears for review. Only the owner's
 * Send action ([approve]) submits it, at most once per draft id (state machine under a lock); an identical retry for the same draft id
 * returns the current state; Decline sends nothing. Mail credentials never leave this phone and the sending identity is the
 * owner's choice at review time. Persisted encrypted so a pending review survives process death.
 */
object DraftHandoff {
    private val drafts = ConcurrentHashMap<String, IncomingDraft>()
    @Volatile private var store: PendingStore? = null
    const val MAX_TTL_MS = 24L * 3600 * 1000
    private const val IN_FLIGHT = "sending"
    internal const val OWNER_DECLINED_DETAIL = "Declined by the owner."
    internal const val EXPIRED_DETAIL = "Expired without a decision."
    private const val UNKNOWN_DETAIL = "Submission was interrupted. Check your conversation before sending again."
    private val changes = MutableStateFlow(0L)
    val revisions = changes.asStateFlow()

    @Synchronized fun attachStore(st: PendingStore, nowMs: Long = System.currentTimeMillis()) {
        drafts.clear()
        st.loadAll().forEach { (id, json) ->
            val d = decode(json)
            if (d == null || key(d.caller, d.draftId) != id || nowMs > d.expiresAtMs + MAX_TTL_MS) {
                st.remove(id)
            } else {
                if (d.state == DraftState.RECEIVED && d.detail == IN_FLIGHT) {
                    d.state = DraftState.UNKNOWN
                    d.detail = UNKNOWN_DETAIL
                    st.put(id, encode(d))
                }
                drafts[id] = d
            }
        }
        store = st
        changes.update { it + 1 }
    }

    internal fun key(caller: CallerIdentity, id: String) = caller.packageName + "|" + id

    sealed class Result { data class Accepted(val draftId: String, val state: DraftState) : Result(); data class Rejected(val code: String) : Result() }

    /** Only an identical draft may reuse a (caller, draftId). A retry never re-notifies or extends the original review. */
    @Synchronized fun deliver(
        caller: CallerIdentity, p: JSONObject, nowMs: Long, conversation: String? = null,
        notify: (IncomingDraft) -> Unit,
    ): Result {
        val id = p.optString("draftId")
        if (id.isBlank() || !Regex("^[A-Za-z0-9._:-]{1,96}$").matches(id)) return Result.Rejected("invalid_parameters")
        val existing = drafts[key(caller, id)]
        if (existing != null && (existing.caller != caller || existing.conversation != conversation)) {
            return Result.Rejected("not_found")
        }
        val channel = p.optString("channel"); if (channel !in setOf("sms", "email", "mms") || (channel == "mms" && conversation == null)) return Result.Rejected("invalid_parameters")
        fun list(k: String): List<String>? {
            if (!p.has(k)) return emptyList()
            val a = p.optJSONArray(k) ?: return null
            if (a.length() > 50) return null
            val values = ArrayList<String>(a.length())
            for (i in 0 until a.length()) values.add(a.opt(i) as? String ?: return null)
            return values
        }
        val to = list("to")?.takeIf { it.isNotEmpty() } ?: return Result.Rejected("invalid_parameters")
        val cc = list("cc") ?: return Result.Rejected("invalid_parameters")
        val bcc = list("bcc") ?: return Result.Rejected("invalid_parameters")
        if ((to + cc + bcc).any { it.length > 320 || it.contains('\n') || it.contains('\r') }) return Result.Rejected("invalid_parameters")
        val body = p.optString("body"); if (body.length > 100_000 || (channel == "sms" && body.isBlank())) return Result.Rejected("invalid_parameters")
        val subject = p.optString("subject"); if (subject.length > 998 || subject.contains('\n') || subject.contains('\r')) return Result.Rejected("invalid_parameters")
        val rawAtts = p.optJSONArray("attachments")
        if (p.has("attachments") && rawAtts == null || (rawAtts?.length() ?: 0) > 8) return Result.Rejected("invalid_parameters")
        val atts = runCatching {
            rawAtts?.let { a -> (0 until a.length()).map { a.getJSONObject(it).let { x -> Triple(x.getString("name"), x.getString("mime"), x.getString("data_b64")) } } } ?: emptyList()
        }.getOrElse { return Result.Rejected("invalid_parameters") }
        if (atts.size > 8 || atts.any { !Regex("^[A-Za-z0-9._ -]{1,128}$").matches(it.first) || it.first == ".." }) return Result.Rejected("invalid_parameters")
        if (channel == "sms" && (atts.isNotEmpty() || cc.isNotEmpty() || bcc.isNotEmpty())) return Result.Rejected("invalid_parameters")
        if (channel == "mms" && (to.size != 1 || cc.isNotEmpty() || bcc.isNotEmpty() || subject.isNotEmpty() || !validMmsAttachments(atts, body))) return Result.Rejected("invalid_parameters")
        val accountHint = p.optString("accountHint").takeIf { it.isNotBlank() }
        val contentHash = p.optString("contentHash")
        val origin = p.optString("origin").take(128)
        if (existing != null) {
            val sameDraft = existing.channel == channel && existing.to == to && existing.cc == cc &&
                existing.bcc == bcc && existing.subject == subject && existing.body == body &&
                existing.accountHint == accountHint && existing.attachments == atts &&
                existing.contentHash == contentHash && existing.origin == origin
            if (!sameDraft) return Result.Rejected("request_id_reused")
            return Result.Accepted(id, checkNotNull(status(caller, id, nowMs)))
        }
        val exp = minOf(p.optLong("expiresMs", nowMs + MAX_TTL_MS), nowMs + MAX_TTL_MS); if (exp <= nowMs) return Result.Rejected("expired")
        val d = IncomingDraft(id, caller, channel, to, cc, bcc, subject, body, accountHint, atts, contentHash, origin, exp, conversation = conversation)
        persist(d)
        drafts[key(caller, id)] = d
        changes.update { it + 1 }
        runCatching { notify(d) }
        return Result.Accepted(id, d.state)
    }

    /** Resolve the current destination for a paired Drafts + Archive read caller; never resolve an unshared conversation. */
    internal fun mediaTarget(archive: Archive, uid: String): String? {
        if (!Regex("[a-f0-9]{32}").matches(uid)) return null
        val conversation = archive.conversationByUid(uid)?.takeIf { it.assistantAccess } ?: return null
        return archive.smsRecipient(conversation.id)
    }

    /** The conversation UID selects a recipient locally. Call only after checking both Drafts and Archive read. */
    fun deliverArchive(
        archive: Archive, caller: CallerIdentity, p: JSONObject, nowMs: Long, notify: (IncomingDraft) -> Unit,
    ): Result {
        val uid = p.opt("conversation") as? String ?: return Result.Rejected("invalid_parameters")
        val body = p.opt("body") as? String ?: return Result.Rejected("invalid_parameters")
        val channel = if (p.has("channel")) p.opt("channel") as? String ?: return Result.Rejected("invalid_parameters") else "sms"
        if (!Regex("[a-f0-9]{32}").matches(uid) || channel !in setOf("sms", "mms") ||
            (channel == "sms" && Providers.refusal("sms", body) != null) || body.length > 1600 ||
            (channel == "sms" && p.has("attachments")) || (channel == "mms" && (p.has("to") || p.has("cc") || p.has("bcc")))) {
            return Result.Rejected("invalid_parameters")
        }
        val conversation = archive.conversationByUid(uid)?.takeIf { it.assistantAccess }
            ?: return Result.Rejected("not_found")
        val to = archive.smsRecipient(conversation.id) ?: return Result.Rejected("no_sms_recipient")
        if (channel == "mms" && (p.opt("expected_recipient") as? String) != to) return Result.Rejected("recipient_changed")
        return deliver(caller, JSONObject()
            .put("draftId", p.opt("draftId"))
            .put("channel", channel)
            .put("to", JSONArray(listOf(to)))
            .put("body", body)
            .put("attachments", if (channel == "mms") p.optJSONArray("attachments") ?: return Result.Rejected("invalid_parameters") else JSONArray())
            .put("origin", "Assistant reply"), nowMs, uid, notify)
    }

    // Keep inline media well below Android Binder's shared transaction buffer. Large media requires a future scoped URI transport.
    internal const val MAX_INLINE_MEDIA = 128 * 1024
    private const val MAX_INLINE_BASE64 = ((MAX_INLINE_MEDIA + 2) / 3) * 4 + 32

    internal fun decodeMmsAttachments(atts: List<Triple<String, String, String>>): List<MmsSendPdu.Media> {
        require(atts.size in 1..MmsSendPdu.MAX_ATTACHMENTS)
        require(atts.sumOf { it.third.length.toLong() } <= MAX_INLINE_BASE64)
        val decoded = atts.map { (name, mime, encoded) ->
            require(name != "." && name != ".." && mime in MmsSendPdu.supportedTypes)
            MmsSendPdu.Media(mime, Base64.getDecoder().decode(encoded))
        }
        require(decoded.sumOf { it.bytes.size.toLong() } <= MAX_INLINE_MEDIA)
        return decoded
    }

    private fun validMmsAttachments(atts: List<Triple<String, String, String>>, body: String): Boolean = runCatching {
        require(body.length <= 1600)
        // The real SIM's carrier limit is checked again by CarrierMms before owner-approved dispatch.
        MmsSendPdu.encodeMedia("12345", "validate", body, decodeMmsAttachments(atts), MmsSendPdu.MAX_PACKET_BYTES)
    }.isSuccess

    fun status(caller: CallerIdentity, id: String, nowMs: Long = System.currentTimeMillis()): DraftState? = get(caller, id)?.let { d ->
        synchronized(d) {
            if (d.state == DraftState.RECEIVED && d.detail != IN_FLIGHT && nowMs >= d.expiresAtMs) {
                d.state = DraftState.DECLINED
                d.detail = EXPIRED_DETAIL
                persist(d)
                changes.update { it + 1 }
            }
            d.state
        }
    }

    fun get(caller: CallerIdentity, id: String): IncomingDraft? =
        drafts[key(caller, id)]?.takeIf { it.caller == caller }

    fun find(id: String, callerPackage: String? = null): IncomingDraft? =
        if (callerPackage != null) drafts["$callerPackage|$id"] else drafts.values.singleOrNull { it.draftId == id }

    fun pending(nowMs: Long = System.currentTimeMillis()): List<IncomingDraft> =
        drafts.values.filter { it.state == DraftState.RECEIVED && it.detail != IN_FLIGHT && nowMs < it.expiresAtMs }
            .sortedBy { it.expiresAtMs }

    /** The owner's Send. [send] runs AT MOST ONCE for a RECEIVED, unexpired draft; the draft is marked before nothing else can run it. */
    fun approve(id: String, nowMs: Long, callerPackage: String? = null, send: (IncomingDraft) -> Pair<DraftState, String?>): DraftState {
        val d = find(id, callerPackage) ?: return DraftState.FAILED
        synchronized(d) {
            if (d.state != DraftState.RECEIVED || d.detail == IN_FLIGHT) return d.state
            if (nowMs >= d.expiresAtMs) {
                d.state = DraftState.DECLINED
                d.detail = EXPIRED_DETAIL
                persist(d)
                changes.update { it + 1 }
                return d.state
            }
            d.detail = IN_FLIGHT
            try {
                persist(d)
            } catch (_: Exception) {
                d.detail = "The draft could not be saved for submission."
                return DraftState.FAILED
            }
            changes.update { it + 1 }
        }
        val (state, detail) = try { send(d) } catch (_: Exception) { DraftState.UNKNOWN to UNKNOWN_DETAIL }
        return synchronized(d) {
            d.state = state
            d.detail = detail
            if (runCatching { persist(d) }.isFailure) {
                d.state = DraftState.UNKNOWN
                d.detail = UNKNOWN_DETAIL
            }
            changes.update { it + 1 }
            d.state
        }
    }

    /** Returns true only for a new owner decline before the review deadline. */
    fun decline(id: String, callerPackage: String? = null, clock: () -> Long = { System.currentTimeMillis() }): Boolean {
        val d = find(id, callerPackage) ?: return false
        return synchronized(d) {
            if (d.state != DraftState.RECEIVED || d.detail == IN_FLIGHT) return@synchronized false
            val ownerDeclined = clock() < d.expiresAtMs
            d.state = DraftState.DECLINED
            d.detail = if (ownerDeclined) OWNER_DECLINED_DETAIL else EXPIRED_DETAIL
            persist(d)
            changes.update { it + 1 }
            ownerDeclined
        }
    }

    internal fun persist(d: IncomingDraft) { checkNotNull(store).put(key(d.caller, d.draftId), encode(d)) }
    internal fun encode(d: IncomingDraft) = JSONObject().put("id", d.draftId).put("pkg", d.caller.packageName).put("cert", d.caller.certSha256).put("channel", d.channel).put("to", JSONArray(d.to)).put("cc", JSONArray(d.cc)).put("bcc", JSONArray(d.bcc))
        .put("subject", d.subject).put("body", d.body).put("hint", d.accountHint ?: JSONObject.NULL).put("atts", JSONArray(d.attachments.map { JSONObject().put("n", it.first).put("m", it.second).put("d", it.third) }))
        .put("hash", d.contentHash).put("origin", d.origin).put("exp", d.expiresAtMs).put("state", d.state.name).put("detail", d.detail ?: JSONObject.NULL)
        .put("conversation", d.conversation ?: JSONObject.NULL).toString()
    internal fun decode(json: String): IncomingDraft? = runCatching {
        val o = JSONObject(json); fun l(k: String) = o.getJSONArray(k).let { a -> (0 until a.length()).map { a.getString(it) } }
        IncomingDraft(o.getString("id"), CallerIdentity(o.getString("pkg"), o.getString("cert")), o.getString("channel"), l("to"), l("cc"), l("bcc"), o.getString("subject"), o.getString("body"),
            o.optString("hint").takeIf { it.isNotEmpty() && it != "null" }, o.getJSONArray("atts").let { a -> (0 until a.length()).map { a.getJSONObject(it).let { x -> Triple(x.getString("n"), x.getString("m"), x.getString("d")) } } },
            o.getString("hash"), o.getString("origin"), o.getLong("exp"), DraftState.valueOf(o.getString("state")), o.optString("detail").takeIf { it.isNotEmpty() && it != "null" },
            o.optString("conversation").takeIf { it.isNotEmpty() && it != "null" })
    }.getOrNull()

    fun sha(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}
