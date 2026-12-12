package com.victorious.sms.bridge

import android.content.Context
import com.victorious.sms.assist.ConsentedVoice
import com.victorious.sms.assist.PcSettings
import com.victorious.sms.assist.PersonaStore
import com.victorious.sms.assist.VoiceOwnership
import com.victorious.sms.assist.VoiceRegistry
import org.json.JSONObject

/** Capability descriptor for the read-only persona / voice-clone status op. */
object AssistStatusCapability {
    const val OP = "assist.status"
    val descriptor = CapabilityDescriptor(OP, kind = "read", remoteAllowed = true, requiresConfirm = false)
    val OPS: Set<String> = setOf(OP)
}

/**
 * Wire shaping for [AssistStatusCapability.OP].
 *
 * Pure and injectable so JVM tests need no Context. Booleans and counts only — never persona text,
 * chat samples, consent notes, voice labels/ids, tokens, URLs, phone numbers, message bodies, or paths.
 * The bridge still gates this behind External control OFF-by-default and the paired app's READ grant.
 */
object AssistStatusOps {
    data class Snapshot(
        val personaLoaded: Boolean,
        val personaCharCount: Int,
        val consentedVoiceCount: Int,
        val ownVoiceCount: Int,
        val otherConsentedVoiceCount: Int,
        val ttsConfigured: Boolean,
        val llmConfigured: Boolean,
    )

    fun snapshot(
        personaCharCount: Int,
        voices: List<ConsentedVoice>,
        ttsConfigured: Boolean,
        llmConfigured: Boolean,
    ): Snapshot {
        val chars = personaCharCount.coerceAtLeast(0)
        val own = voices.count { it.ownership == VoiceOwnership.OWN }
        val other = voices.count { it.ownership == VoiceOwnership.CONSENTED }
        return Snapshot(
            personaLoaded = chars > 0,
            personaCharCount = chars,
            consentedVoiceCount = voices.size,
            ownVoiceCount = own,
            otherConsentedVoiceCount = other,
            ttsConfigured = ttsConfigured,
            llmConfigured = llmConfigured,
        )
    }

    /** Load from on-device stores. Never returns text, URLs, tokens, labels, or paths. */
    fun fromContext(context: Context): Snapshot {
        val personaChars = PersonaStore(context).text().length
        val voices = VoiceRegistry(context).all()
        val pc = PcSettings(context)
        return snapshot(
            personaCharCount = personaChars,
            voices = voices,
            ttsConfigured = pc.ttsUrl.startsWith("http"),
            llmConfigured = pc.llmUrl.startsWith("http"),
        )
    }

    fun toJson(s: Snapshot): JSONObject = JSONObject()
        .put("personaLoaded", s.personaLoaded)
        .put("personaCharCount", s.personaCharCount)
        .put("consentedVoiceCount", s.consentedVoiceCount)
        .put("ownVoiceCount", s.ownVoiceCount)
        .put("otherConsentedVoiceCount", s.otherConsentedVoiceCount)
        .put("ttsConfigured", s.ttsConfigured)
        .put("llmConfigured", s.llmConfigured)
}
