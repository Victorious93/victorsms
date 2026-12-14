package com.victorious.sms.bridge

import com.victorious.sms.assist.PersonaStore
import org.json.JSONArray
import org.json.JSONObject

/** Capability descriptors for saved-persona listing and switching over the EXTERNAL_NODE bridge. */
object PersonaBridgeCapability {
    const val LIST = "persona.list"
    const val SWITCH = "persona.switch"
    val listDescriptor = CapabilityDescriptor(LIST, kind = "read", remoteAllowed = true, requiresConfirm = false)
    val switchDescriptor = CapabilityDescriptor(SWITCH, kind = "action", remoteAllowed = true, requiresConfirm = false)
    val OPS: Set<String> = setOf(LIST, SWITCH)
}

/**
 * Wire shaping and store calls for [PersonaBridgeCapability.LIST] / [PersonaBridgeCapability.SWITCH].
 *
 * The list reply carries saved persona names only — never persona text, chat samples, or file paths.
 * Switching goes through [PersonaStore.switchTo], so unsaved active text is autosaved exactly as the
 * on-device switch does. A missing, invalid, or unknown name fails before anything is written, so the
 * active persona is left unchanged. There is no remote delete, import, send, or voice-note path here.
 * The bridge still gates both ops behind External control OFF-by-default; list needs the paired app's READ grant,
 * switch needs the separate PERSONA ("Switch persona") grant, so Read-only alone cannot switch.
 * Replies and the audit log never echo the requested name or any persona text.
 */
object PersonaBridgeOps {
    sealed class Reply {
        data class Ok(val result: JSONObject) : Reply()
        data class Err(val code: String) : Reply()
    }

    /** Saved persona names, sorted case-insensitively by the store. Names only. */
    fun list(savedNames: List<String>): Reply {
        val arr = JSONArray()
        savedNames.forEach { arr.put(it) }
        return Reply.Ok(JSONObject().put("personas", arr).put("count", savedNames.size))
    }

    fun list(store: PersonaStore): Reply = list(store.listSaved())

    /**
     * Switches the active persona to the saved copy named by `params.name`.
     * - missing / blank / non-string / invalid name → `invalid_parameters`
     * - valid name with no saved copy → `not_found`
     * On success: `{"name", "autosaved", "autosavedAs"?}`.
     */
    @Synchronized
    fun switch(store: PersonaStore, params: JSONObject): Reply {
        if (!params.has("name") || params.isNull("name")) return Reply.Err("invalid_parameters")
        val raw = params.opt("name")
        if (raw !is String) return Reply.Err("invalid_parameters")
        val label = try {
            PersonaStore.validateName(raw)
        } catch (_: IllegalArgumentException) {
            return Reply.Err("invalid_parameters")
        }
        if (label !in store.listSaved()) return Reply.Err("not_found")
        val result = try {
            store.switchTo(label)
        } catch (_: IllegalArgumentException) {
            // Deleted between the check and the switch: nothing was written.
            return Reply.Err("not_found")
        }
        val out = JSONObject().put("name", label).put("autosaved", result.autosavedAs != null)
        result.autosavedAs?.let { out.put("autosavedAs", it) }
        return Reply.Ok(out)
    }
}
