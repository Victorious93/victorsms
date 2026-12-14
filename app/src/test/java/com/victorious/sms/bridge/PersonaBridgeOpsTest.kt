package com.victorious.sms.bridge

import androidx.test.core.app.ApplicationProvider
import com.victorious.sms.assist.PersonaStore
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Victorious Framework: persona.list / persona.switch over the EXTERNAL_NODE bridge, against the real
 * PersonaStore under Robolectric. Authorization (External control OFF by default, READ for list, the separate PERSONA grant for switch) is covered
 * via PairingPolicy. The bound BridgeService dispatcher itself is not run here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PersonaBridgeOpsTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val store get() = PersonaStore(ctx)
    private val active get() = File(ctx.filesDir, "persona.txt")

    private val cert = "AA:BB:CC"
    private val id = CallerIdentity("ai.droidcommand.app", cert)
    private fun app(vararg groups: OpGroup) = PairedApp("ai.droidcommand.app", cert, true, groups.toSet())

    @Before
    fun fresh() {
        active.delete()
        File(ctx.filesDir, "personas").deleteRecursively()
    }

    private fun ok(r: PersonaBridgeOps.Reply) = (r as PersonaBridgeOps.Reply.Ok).result
    private fun errCode(r: PersonaBridgeOps.Reply) = (r as PersonaBridgeOps.Reply.Err).code
    private fun names(j: JSONObject) = j.getJSONArray("personas").let { a -> (0 until a.length()).map { a.getString(it) } }

    @Test fun listReturnsSavedNamesOnly() {
        active.writeText("SECRET active persona body")
        store.saveAs("Work")
        active.writeText("SECRET other persona body")
        store.saveAs("Casual")

        val j = ok(PersonaBridgeOps.list(store))
        assertEquals(setOf("personas", "count"), j.keys().asSequence().toSet())
        assertEquals(listOf("Casual", "Work"), names(j))
        assertEquals(2, j.getInt("count"))
        val wire = j.toString()
        assertFalse(wire.contains("SECRET"))
        assertFalse(wire.contains("persona body"))
        assertFalse(wire.contains("personas/"))
        assertFalse(wire.contains("persona.txt"))
        assertFalse(wire.contains(ctx.filesDir.path))
        assertFalse(wire.contains(PersonaStore.encodeName("Work")))
    }

    @Test fun listIsEmptyWhenNothingIsSaved() {
        active.writeText("unsaved active")
        val j = ok(PersonaBridgeOps.list(store))
        assertEquals(emptyList<String>(), names(j))
        assertEquals(0, j.getInt("count"))
    }

    @Test fun switchSuccessChangesActivePersonaAndAutosavesUnsavedText() {
        active.writeText("Work persona body")
        store.saveAs("Work")
        active.writeText("Casual persona body")
        store.saveAs("Casual")
        active.writeText("unsaved draft persona")

        val j = ok(PersonaBridgeOps.switch(store, JSONObject().put("name", "Work")))
        assertEquals("Work", j.getString("name"))
        assertTrue(j.getBoolean("autosaved"))
        assertEquals(PersonaStore.AUTOSAVE_NAME, j.getString("autosavedAs"))
        assertEquals("Work persona body", store.text())
        assertEquals("unsaved draft persona", store.savedText(PersonaStore.AUTOSAVE_NAME))
        assertFalse(j.toString().contains("persona body"))
        assertFalse(j.toString().contains("unsaved draft"))
    }

    @Test fun switchToAlreadySavedActiveTextDoesNotAutosave() {
        active.writeText("Work persona body")
        store.saveAs("Work")
        active.writeText("Casual persona body")
        store.saveAs("Casual")

        val j = ok(PersonaBridgeOps.switch(store, JSONObject().put("name", "Work")))
        assertFalse(j.getBoolean("autosaved"))
        assertFalse(j.has("autosavedAs"))
        assertEquals("Work persona body", store.text())
        assertFalse(PersonaStore.AUTOSAVE_NAME in store.listSaved())
    }

    @Test fun missingNameFailsAndLeavesActivePersonaUnchanged() {
        active.writeText("Work persona body")
        store.saveAs("Work")
        active.writeText("Casual persona body")
        store.saveAs("Casual")
        val before = store.listSaved()

        assertEquals("invalid_parameters", errCode(PersonaBridgeOps.switch(store, JSONObject())))
        assertEquals("invalid_parameters", errCode(PersonaBridgeOps.switch(store, JSONObject().put("name", JSONObject.NULL))))
        assertEquals("Casual persona body", store.text())
        assertEquals(before, store.listSaved())
    }

    @Test fun invalidNameFailsAndLeavesActivePersonaUnchanged() {
        active.writeText("Work persona body")
        store.saveAs("Work")
        active.writeText("Casual persona body")
        store.saveAs("Casual")
        val before = store.listSaved()

        for (bad in listOf<Any>("", "   ", "../Work", "a/b", "a\\b", "Work" + 1.toChar(), "x".repeat(65), 7, JSONObject())) {
            assertEquals("invalid: " + bad.javaClass.simpleName, "invalid_parameters",
                errCode(PersonaBridgeOps.switch(store, JSONObject().put("name", bad))))
        }
        assertEquals("Casual persona body", store.text())
        assertEquals(before, store.listSaved())
    }

    @Test fun unknownNameFailsAndLeavesActivePersonaUnchanged() {
        active.writeText("Work persona body")
        store.saveAs("Work")
        active.writeText("unsaved draft persona")
        val before = store.listSaved()

        assertEquals("not_found", errCode(PersonaBridgeOps.switch(store, JSONObject().put("name", "Nope"))))
        assertEquals("unsaved draft persona", store.text())
        assertEquals(before, store.listSaved())
        assertFalse(PersonaStore.AUTOSAVE_NAME in store.listSaved())
    }

    @Test fun listIsReadGrantSwitchNeedsPersonaGrantAndBothDeniedWhenExternalControlIsOff() {
        assertEquals("persona.list", PersonaBridgeCapability.LIST)
        assertEquals("persona.switch", PersonaBridgeCapability.SWITCH)
        assertEquals(OpGroup.READ, opGroupOf(PersonaBridgeCapability.LIST))
        assertEquals(OpGroup.PERSONA, opGroupOf(PersonaBridgeCapability.SWITCH))
        val listOk = PairingPolicy.decide(true, listOf(id), listOf(app(OpGroup.READ)), PersonaBridgeCapability.LIST).decision as AuthDecision.Allowed
        assertFalse(listOk.needsUserConfirm)
        val switchOk = PairingPolicy.decide(true, listOf(id), listOf(app(OpGroup.PERSONA)), PersonaBridgeCapability.SWITCH).decision as AuthDecision.Allowed
        assertFalse(switchOk.needsUserConfirm)
        for (op in PersonaBridgeCapability.OPS) {
            assertEquals(op, AuthDecision.Denied("not_paired"),
                PairingPolicy.decide(true, listOf(id), emptyList(), op).decision)
            assertEquals(op, AuthDecision.Denied("external_control_disabled"),
                PairingPolicy.decide(false, listOf(id), listOf(app(OpGroup.READ, OpGroup.PERSONA)), op).decision)
        }
        assertEquals(AuthDecision.Denied("permission_denied"),
            PairingPolicy.decide(true, listOf(id), listOf(app(OpGroup.SEND)), PersonaBridgeCapability.LIST).decision)
        // External control is off until the owner turns it on.
        assertFalse(BridgeSettings(ctx).externalControlEnabled)
    }

    @Test fun readOnlyAloneCannotSwitchButTheSeparatePersonaGrantCan() {
        val switch = PersonaBridgeCapability.SWITCH
        // Read-only alone (the old grant for switch) is denied.
        assertEquals(AuthDecision.Denied("permission_denied"),
            PairingPolicy.decide(true, listOf(id), listOf(app(OpGroup.READ)), switch).decision)
        // Other grants do not imply it either, including Drafts.
        for (g in listOf(OpGroup.SEND, OpGroup.DRAFT, OpGroup.ARCHIVE_READ)) {
            assertEquals(g.name, AuthDecision.Denied("permission_denied"),
                PairingPolicy.decide(true, listOf(id), listOf(app(g)), switch).decision)
        }
        assertEquals(AuthDecision.Denied("permission_denied"),
            PairingPolicy.decide(true, listOf(id), listOf(app(OpGroup.READ, OpGroup.SEND, OpGroup.DRAFT, OpGroup.ARCHIVE_READ)), switch).decision)
        // The dedicated grant allows it, with or without Read-only.
        assertTrue(PairingPolicy.decide(true, listOf(id), listOf(app(OpGroup.PERSONA)), switch).decision is AuthDecision.Allowed)
        assertTrue(PairingPolicy.decide(true, listOf(id), listOf(app(OpGroup.READ, OpGroup.PERSONA)), switch).decision is AuthDecision.Allowed)
        // The persona grant does not give list, and Read-only still lists.
        assertEquals(AuthDecision.Denied("permission_denied"),
            PairingPolicy.decide(true, listOf(id), listOf(app(OpGroup.PERSONA)), PersonaBridgeCapability.LIST).decision)
        assertTrue(PairingPolicy.decide(true, listOf(id), listOf(app(OpGroup.READ)), PersonaBridgeCapability.LIST).decision is AuthDecision.Allowed)
        // A new pairing starts with no grants, so the persona grant is off by default.
        assertTrue(PairedApp(id.packageName, cert, approved = false, groups = emptySet()).groups.isEmpty())
    }

    @Test fun noRemoteDeleteOrImportOpIsExposed() {
        for (op in listOf("persona.delete", "persona.import", "persona.save", "persona.read")) {
            assertEquals(op, null, opGroupOf(op))
        }
    }

    @Test fun capabilitiesAdvertiseBothOps() {
        val ops = BridgeReads.answer(ctx, "r", "capabilities.get")!!.getJSONObject("result").getJSONArray("ops")
        val byName = (0 until ops.length()).map { ops.getJSONObject(it) }.associateBy { it.getString("name") }
        assertEquals("read", byName.getValue(PersonaBridgeCapability.LIST).getString("kind"))
        assertEquals("action", byName.getValue(PersonaBridgeCapability.SWITCH).getString("kind"))
        PersonaBridgeCapability.OPS.forEach { assertTrue(byName.getValue(it).getBoolean("remoteAllowed")) }
    }
}
