package com.victorious.sms.bridge

import com.victorious.sms.assist.ConsentedVoice
import com.victorious.sms.assist.VoiceOwnership
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Victorious Framework: assist.status wire shaping. Pure JVM — no Context / files.
 * Authorization (External control + READ) is covered here via PairingPolicy; this covers
 * booleans/counts-only replies and the closed key set (no persona text, labels, notes, URLs).
 */
class AssistStatusOpsTest {

    private fun voice(
        id: String,
        label: String,
        ownership: VoiceOwnership,
        from: String = "",
        note: String = "",
    ) = ConsentedVoice(id, label, ownership, from, note, 1_700_000_000_000L)

    @Test fun emptyStoresReportNotLoadedAndZeroVoices() {
        val s = AssistStatusOps.snapshot(0, emptyList(), ttsConfigured = false, llmConfigured = false)
        assertFalse(s.personaLoaded)
        assertEquals(0, s.personaCharCount)
        assertEquals(0, s.consentedVoiceCount)
        assertEquals(0, s.ownVoiceCount)
        assertEquals(0, s.otherConsentedVoiceCount)
        assertFalse(s.ttsConfigured)
        assertFalse(s.llmConfigured)
    }

    @Test fun personaCharCountDrivesLoadedAndNegativeIsClamped() {
        val loaded = AssistStatusOps.snapshot(12, emptyList(), ttsConfigured = false, llmConfigured = false)
        assertTrue(loaded.personaLoaded)
        assertEquals(12, loaded.personaCharCount)
        val clamped = AssistStatusOps.snapshot(-5, emptyList(), ttsConfigured = false, llmConfigured = false)
        assertFalse(clamped.personaLoaded)
        assertEquals(0, clamped.personaCharCount)
    }

    @Test fun voiceCountsSplitOwnVersusOtherConsented() {
        val voices = listOf(
            voice("v1", "Alex", VoiceOwnership.OWN),
            voice("v2", "Friend", VoiceOwnership.CONSENTED, from = "Alex", note = "said yes in chat"),
            voice("v3", "Also Alex", VoiceOwnership.OWN),
        )
        val s = AssistStatusOps.snapshot(1, voices, ttsConfigured = true, llmConfigured = true)
        assertEquals(3, s.consentedVoiceCount)
        assertEquals(2, s.ownVoiceCount)
        assertEquals(1, s.otherConsentedVoiceCount)
        assertTrue(s.ttsConfigured)
        assertTrue(s.llmConfigured)
    }

    @Test fun jsonIsBooleansAndCountsWithAClosedKeySet() {
        val voices = listOf(
            voice("secret-id", "Secret Label", VoiceOwnership.CONSENTED, from = "Pat", note = "private note"),
        )
        val json = AssistStatusOps.toJson(
            AssistStatusOps.snapshot(42, voices, ttsConfigured = true, llmConfigured = false),
        )
        assertEquals(
            setOf(
                "personaLoaded",
                "personaCharCount",
                "consentedVoiceCount",
                "ownVoiceCount",
                "otherConsentedVoiceCount",
                "ttsConfigured",
                "llmConfigured",
            ),
            json.keys().asSequence().toSet(),
        )
        assertTrue(json.getBoolean("personaLoaded"))
        assertEquals(42, json.getInt("personaCharCount"))
        assertEquals(1, json.getInt("consentedVoiceCount"))
        assertEquals(0, json.getInt("ownVoiceCount"))
        assertEquals(1, json.getInt("otherConsentedVoiceCount"))
        assertTrue(json.getBoolean("ttsConfigured"))
        assertFalse(json.getBoolean("llmConfigured"))
        // Sensitive fields must never appear, even as empty strings.
        val wire = json.toString()
        assertFalse(wire.contains("secret-id"))
        assertFalse(wire.contains("Secret Label"))
        assertFalse(wire.contains("private note"))
        assertFalse(wire.contains("Pat"))
        assertFalse(wire.contains("persona.txt"))
        assertFalse(wire.contains("voices.json"))
        assertFalse(wire.contains("http"))
    }

    @Test fun opIsAuthorizedAsReadWithoutConfirm() {
        assertEquals(OpGroup.READ, opGroupOf(AssistStatusCapability.OP))
        val id = CallerIdentity("ai.droidcommand.app", "AA:BB")
        val app = PairedApp(id.packageName, id.certSha256, true, setOf(OpGroup.READ))
        val allowed = PairingPolicy.decide(true, listOf(id), listOf(app), AssistStatusCapability.OP).decision as AuthDecision.Allowed
        assertFalse(allowed.needsUserConfirm)
        assertEquals(
            AuthDecision.Denied("permission_denied"),
            PairingPolicy.decide(true, listOf(id), listOf(app.copy(groups = setOf(OpGroup.SEND))), AssistStatusCapability.OP).decision,
        )
        assertEquals(
            AuthDecision.Denied("external_control_disabled"),
            PairingPolicy.decide(false, listOf(id), listOf(app), AssistStatusCapability.OP).decision,
        )
        // Empty params are fine; this op takes none.
        assertEquals(0, JSONObject().length())
    }
}
