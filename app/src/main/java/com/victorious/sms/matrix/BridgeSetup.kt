package com.victorious.sms.matrix

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

/**
 * One mautrix bridge the owner can connect from the app. The bot name is the bridge's default; a server whose config
 * uses another name can type it instead. [commands] are the chat commands offered as buttons; the owner can also type
 * anything in the bot chat.
 */
enum class BridgeKind(
    val source: MessageSource,
    val defaultBot: String,
    val commands: List<String>,
    /** One line on how this network signs in, in plain words. */
    val signIn: String,
) {
    WHATSAPP(MessageSource.WHATSAPP, "whatsappbot", listOf("help", "login", "login phone"),
        "\"login phone\" gives an 8-character code to type in WhatsApp (Linked devices → Link with phone number). \"login\" lists every way, including a QR code."),
    TELEGRAM(MessageSource.TELEGRAM, "telegrambot", listOf("help", "login"),
        "Sign in with your phone number and the code Telegram sends you."),
    SIGNAL(MessageSource.SIGNAL, "signalbot", listOf("help", "login"),
        "Signal links only by QR code. Tap the QR picture in the bot chat to enlarge it, then scan it with Signal on another phone (Linked devices)."),
    GOOGLE_MESSAGES(MessageSource.GMESSAGES, "gmessagesbot", listOf("help", "login"),
        "Google Messages pairs by QR code. Tap the QR picture in the bot chat to enlarge it, then scan it with Google Messages on another phone (Device pairing)."),
    DISCORD(MessageSource.DISCORD, "discordbot", listOf("help", "login"),
        "\"login\" shows the ways Discord can sign in; a QR code can be enlarged with a tap and scanned from the Discord app on another phone."),
    INSTAGRAM(MessageSource.INSTAGRAM, "instagrambot", listOf("help", "login"),
        "Instagram signs in with browser cookies; the bot explains each step."),
    MESSENGER(MessageSource.MESSENGER, "messengerbot", listOf("help", "login"),
        "Messenger signs in with browser cookies; the bot explains each step. mautrix-meta runs once per network."),
}

/**
 * Pure helpers for guided bridge setup (unit-tested on the JVM). Nothing here talks to a network or stores anything.
 */
object BridgeSetup {
    private val MXID = Regex("^@[a-z0-9._=\\-/+]{1,255}:[A-Za-z0-9.\\-]{1,253}(:[0-9]{1,5})?$")
    private val ROOM_ID = Regex("^![^:\\s]{1,255}:[A-Za-z0-9.\\-]{1,253}(:[0-9]{1,5})?$")

    /** The server name part of a Matrix user id ("example.org" from "@alex:example.org"), or null. */
    fun serverName(userId: String): String? = userId.takeIf { MXID.matches(it) }?.substringAfter(':')

    /** The default bot id on the owner's own server, e.g. "@whatsappbot:example.org". */
    fun defaultBotId(kind: BridgeKind, ownUserId: String): String? = serverName(ownUserId)?.let { "@${kind.defaultBot}:$it" }

    /** A typed bot id is accepted only as a plain Matrix user id (lower-case localpart), never as a URL or room. */
    fun validBotId(id: String): Boolean = MXID.matches(id.trim())

    fun validRoomId(id: String): Boolean = ROOM_ID.matches(id)

    /** Only the commands offered for this bridge can be sent from the setup screen. */
    fun commandAllowed(kind: BridgeKind, command: String): Boolean = command in kind.commands

    /** A private, unencrypted direct chat with only the bot invited. The owner's own homeserver runs the bridge. */
    fun createDmBody(botId: String): String {
        require(validBotId(botId))
        return JSONObject()
            .put("is_direct", true)
            .put("preset", "trusted_private_chat")
            .put("invite", JSONArray().put(botId))
            .put("name", "Bridge setup")
            .toString()
    }

    fun textMessageBody(text: String): String = JSONObject().put("msgtype", "m.text").put("body", text).toString()

    /** The newest direct chat recorded with [botId] in the owner's `m.direct` account data, or null. */
    fun dmRoomFor(directJson: String?, botId: String): String? {
        val o = runCatching { JSONObject(directJson ?: return null) }.getOrNull() ?: return null
        val rooms = o.optJSONArray(botId) ?: return null
        return (rooms.length() - 1 downTo 0).map { rooms.optString(it) }.firstOrNull { validRoomId(it) }
    }

    /** `m.direct` with [roomId] added for [botId]; every other entry is kept as it was. */
    fun mergeDirect(directJson: String?, botId: String, roomId: String): String {
        val o = runCatching { JSONObject(directJson ?: "{}") }.getOrDefault(JSONObject())
        val rooms = o.optJSONArray(botId) ?: JSONArray()
        if ((0 until rooms.length()).none { rooms.optString(it) == roomId }) rooms.put(roomId)
        return o.put(botId, rooms).toString()
    }
}

/**
 * Client-server API calls for bridge setup, made only on the owner's tap. The access token goes only to the account's
 * own homeserver and is never logged. Call off the main thread.
 */
class BridgeSetupApi(homeserverUrl: String, private val accessToken: String, private val userId: String) {
    private val base = homeserverUrl.trimEnd('/') + "/_matrix/client/v3"

    init { require(homeserverUrl.startsWith("https://") || homeserverUrl.startsWith("http://")) }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun request(method: String, path: String, body: String? = null): Pair<Int, String> {
        val c = URL(base + path).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 10_000; c.readTimeout = 15_000
            c.instanceFollowRedirects = false
            c.setRequestProperty("Authorization", "Bearer $accessToken")
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = c.responseCode
            val text = runCatching { (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } }
                .getOrNull().orEmpty()
            return code to text
        } finally { c.disconnect() }
    }

    /** True if the homeserver knows the bot (its profile exists), false if not, null if the check itself failed. */
    fun botExists(botId: String): Boolean? {
        require(BridgeSetup.validBotId(botId))
        val (code, _) = runCatching { request("GET", "/profile/" + enc(botId)) }.getOrElse { return null }
        return when (code) { 200 -> true; 404 -> false; else -> null }
    }

    /** The existing direct chat with the bot, or a new one (recorded in `m.direct`). Returns the room id. */
    fun openDm(botId: String): String {
        require(BridgeSetup.validBotId(botId))
        val directPath = "/user/" + enc(userId) + "/account_data/m.direct"
        val (dcode, direct) = request("GET", directPath)
        val existing = if (dcode == 200) direct else null
        BridgeSetup.dmRoomFor(existing, botId)?.let { return it }
        val (code, text) = request("POST", "/createRoom", BridgeSetup.createDmBody(botId))
        check(code == 200) { "The homeserver refused to create the chat (HTTP $code)." }
        val roomId = JSONObject(text).getString("room_id")
        check(BridgeSetup.validRoomId(roomId)) { "The homeserver returned an unexpected room id." }
        runCatching { request("PUT", directPath, BridgeSetup.mergeDirect(existing, botId, roomId)) }
        return roomId
    }

    /** Sends one plain-text command to the bot chat. Only called on the owner's tap. */
    fun sendCommand(roomId: String, command: String) {
        require(BridgeSetup.validRoomId(roomId))
        val path = "/rooms/" + enc(roomId) + "/send/m.room.message/" + enc("vsms-" + UUID.randomUUID())
        val (code, _) = request("PUT", path, BridgeSetup.textMessageBody(command))
        check(code == 200) { "The homeserver refused the message (HTTP $code)." }
    }
}
