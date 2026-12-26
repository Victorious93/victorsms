package com.victorious.sms.bridge

import com.victorious.comms.Archive
import org.json.JSONObject

/** Draft-only RPC handling. The bound service must authenticate and authorize the caller before invoking it. */
internal object DraftWireReply {
    fun reply(
        id: String,
        caller: CallerIdentity,
        op: String,
        params: JSONObject,
        archive: () -> Archive,
        ensureReviewLoaded: () -> Unit,
        clock: () -> Long,
        notify: (IncomingDraft) -> Unit,
        audit: (CallerIdentity, String, String) -> Unit,
    ): JSONObject {
        // Defense in depth: authentication is the service's job, but a new or
        // misrouted operation must never fall through to draft creation.
        when (op) {
            DraftCapability.OP_DELIVER, DraftCapability.OP_FROM_ARCHIVE,
            DraftCapability.OP_STATUS, DraftCapability.OP_MEDIA_TARGET -> Unit
            else -> return err(id, "unsupported_operation")
        }
        if (op == DraftCapability.OP_MEDIA_TARGET) {
            if (!params.has("conversation")) return ok(id, JSONObject().put("version", 1).put("max_inline_bytes", DraftHandoff.MAX_INLINE_MEDIA))
            val uid = params.opt("conversation") as? String ?: return err(id, "invalid_parameters")
            val recipient = DraftHandoff.mediaTarget(archive(), uid) ?: return err(id, "not_found")
            return ok(id, JSONObject().put("conversation", uid).put("recipient", recipient).put("max_inline_bytes", DraftHandoff.MAX_INLINE_MEDIA))
        }
        ensureReviewLoaded()
        val now = clock()
        if (op == DraftCapability.OP_STATUS) {
            val draftId = params.optString("draftId")
            val state = DraftHandoff.status(caller, draftId, now) ?: return err(id, "not_found")
            return ok(id, JSONObject().put("draftId", draftId).put("state", state.name.lowercase()).apply {
                DraftHandoff.get(caller, draftId)?.detail?.let { detail ->
                    put("detail", ReceiptPrivacy.detail(detail).take(200))
                    // Keep the old state for compatibility; only emit an outcome
                    // when persisted state distinguishes the two no-send paths.
                    when {
                        state != DraftState.DECLINED -> Unit
                        detail == DraftHandoff.OWNER_DECLINED_DETAIL -> put("review_outcome", "owner_declined")
                        detail == DraftHandoff.EXPIRED_DETAIL -> put("review_outcome", "expired")
                        else -> Unit
                    }
                }
            })
        }
        val result = if (op == DraftCapability.OP_FROM_ARCHIVE) {
            DraftHandoff.deliverArchive(archive(), caller, params, now, notify)
        } else {
            DraftHandoff.deliver(caller, params, now, notify = notify)
        }
        return when (result) {
            is DraftHandoff.Result.Accepted -> {
                audit(caller, op, "requested")
                ok(id, JSONObject().put("draftId", result.draftId).put("state", result.state.name.lowercase()))
            }
            is DraftHandoff.Result.Rejected -> {
                audit(caller, op, "rejected_${result.code}")
                err(id, result.code)
            }
        }
    }

    private fun ok(id: String, result: JSONObject) = JSONObject().put("id", id).put("ok", true).put("result", result)
    private fun err(id: String, code: String) = JSONObject().put("id", id).put("ok", false).put("error", code)
}

/**
 * Detail text returned to a remote caller by message.draft.status. A mail server's refusal can quote the recipient
 * address (for example "550 <ana@example.com> refused" or "recipient refused: ana@example.com"), so email addresses and
 * phone-like digit runs are masked before the detail leaves the phone. The owner's own review screen is unchanged.
 */
internal object ReceiptPrivacy {
    private val email = Regex("[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}")
    private val phone = Regex("\\+?\\d[\\d ().\\-]{5,}\\d")

    fun detail(detail: String): String = phone.replace(email.replace(detail, "[address hidden]"), "[number hidden]")
}
