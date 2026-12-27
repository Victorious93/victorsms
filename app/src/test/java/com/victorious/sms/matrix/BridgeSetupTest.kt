package com.victorious.sms.matrix

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guided bridge setup helpers (plain JVM). No homeserver, bridge or network is used. */
class BridgeSetupTest {
    private val me = "@alex:example.org"

    @Test fun defaultBotsLiveOnTheOwnersServer() {
        assertEquals("example.org", BridgeSetup.serverName(me))
        assertEquals("@whatsappbot:example.org", BridgeSetup.defaultBotId(BridgeKind.WHATSAPP, me))
        assertEquals("@signalbot:matrix.example.org:8448", BridgeSetup.defaultBotId(BridgeKind.SIGNAL, "@alex:matrix.example.org:8448"))
        assertNull(BridgeSetup.defaultBotId(BridgeKind.TELEGRAM, "not an id"))
        BridgeKind.entries.forEach { kind ->
            val bot = BridgeSetup.defaultBotId(kind, me)!!
            assertTrue(bot, BridgeSetup.validBotId(bot))
            assertEquals("the badge detector knows every default bot", kind.source, BridgeDetector.fromBotMembership(listOf(bot)))
        }
    }

    @Test fun onlyPlainUserIdsAreAcceptedAsBots() {
        assertTrue(BridgeSetup.validBotId(" @whatsappbot:example.org "))
        for (bad in listOf("", "whatsappbot", "@WhatsAppBot:example.org", "!room:example.org", "@bot:exa mple.org",
            "https://example.org", "@bot:example.org/../x", "@bot:example.org?x=1")) {
            assertFalse(bad, BridgeSetup.validBotId(bad))
        }
    }

    @Test fun onlyListedCommandsCanBeSent() {
        assertTrue(BridgeSetup.commandAllowed(BridgeKind.WHATSAPP, "login phone"))
        assertFalse(BridgeSetup.commandAllowed(BridgeKind.TELEGRAM, "login phone"))
        assertFalse(BridgeSetup.commandAllowed(BridgeKind.SIGNAL, "delete-portal"))
        BridgeKind.entries.forEach { assertTrue(it.commands.containsAll(listOf("help", "login"))) }
    }

    @Test fun theNewChatIsPrivateAndInvitesOnlyTheBot() {
        val o = JSONObject(BridgeSetup.createDmBody("@telegrambot:example.org"))
        assertTrue(o.getBoolean("is_direct"))
        assertEquals("trusted_private_chat", o.getString("preset"))
        assertEquals(1, o.getJSONArray("invite").length())
        assertEquals("@telegrambot:example.org", o.getJSONArray("invite").getString(0))
        assertFalse(o.has("visibility"))
        assertThrows(IllegalArgumentException::class.java) { BridgeSetup.createDmBody("!room:example.org") }
    }

    @Test fun anExistingDirectChatIsReusedAndOthersAreKept() {
        val bot = "@whatsappbot:example.org"
        val direct = """{"@friend:example.org":["!a:example.org"],"$bot":["!old:example.org","!new:example.org"]}"""
        assertEquals("!new:example.org", BridgeSetup.dmRoomFor(direct, bot))
        assertNull(BridgeSetup.dmRoomFor(direct, "@signalbot:example.org"))
        assertNull(BridgeSetup.dmRoomFor(null, bot))
        assertNull(BridgeSetup.dmRoomFor("not json", bot))
        assertNull("a malformed room id is never used", BridgeSetup.dmRoomFor("""{"$bot":["javascript:x"]}""", bot))

        val merged = JSONObject(BridgeSetup.mergeDirect(direct, "@signalbot:example.org", "!s:example.org"))
        assertEquals("!a:example.org", merged.getJSONArray("@friend:example.org").getString(0))
        assertEquals(2, merged.getJSONArray(bot).length())
        assertEquals("!s:example.org", merged.getJSONArray("@signalbot:example.org").getString(0))
        val again = JSONObject(BridgeSetup.mergeDirect(merged.toString(), "@signalbot:example.org", "!s:example.org"))
        assertEquals("no duplicate", 1, again.getJSONArray("@signalbot:example.org").length())
        assertEquals(1, JSONObject(BridgeSetup.mergeDirect(null, bot, "!x:example.org")).length())
    }

    @Test fun commandsAreSentAsPlainText() {
        val o = JSONObject(BridgeSetup.textMessageBody("login phone"))
        assertEquals("m.text", o.getString("msgtype"))
        assertEquals("login phone", o.getString("body"))
    }
}
