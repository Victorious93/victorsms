package com.victorious.sms.twilio

import android.content.Context
import android.util.Base64
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Victorious's own Twilio credentials, encrypted at rest. Never logged. */
class TwilioCredentials(context: Context) {
    private val p = EncryptedSharedPreferences.create(
        context, "twilio_credentials",
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )
    var accountSid: String get() = p.getString("accountSid", "").orEmpty(); set(v) = p.edit().putString("accountSid", v.trim()).apply()
    var apiKeySid: String get() = p.getString("apiKeySid", "").orEmpty(); set(v) = p.edit().putString("apiKeySid", v.trim()).apply()
    var apiKeySecret: String get() = p.getString("apiKeySecret", "").orEmpty(); set(v) = p.edit().putString("apiKeySecret", v).apply()
    /** The chosen alias number (one of Victorious's Twilio numbers, E.164). */
    var aliasNumber: String get() = p.getString("alias", "").orEmpty(); set(v) = p.edit().putString("alias", v).apply()
    /** All alias numbers Victorious picked (multiple allowed). Migrates the old single alias. */
    var aliases: Set<String>
        get() = (p.getStringSet("aliases", null) ?: emptySet()) + listOfNotNull(aliasNumber.takeIf { it.isNotBlank() })
        set(v) { p.edit().putStringSet("aliases", v).putString("alias", "").apply() }
    /** Victorious's real phone, rung first for masked bridge calls (E.164). */
    var myPhone: String get() = p.getString("myPhone", "").orEmpty(); set(v) = p.edit().putString("myPhone", v.trim()).apply()
    var defaultIdentity: Identity
        get() = Identity.decode(p.getString("identity.default", null)) ?: Identity.Sim
        set(v) = p.edit().putString("identity.default", v.encode()).apply()
    private fun threadKey(address: String) = "identity.thread." + PhoneNumbers.normalize(address)
    fun threadIdentity(address: String): Identity? = Identity.decode(p.getString(threadKey(address), null))
    fun setThreadIdentity(address: String, i: Identity?) =
        p.edit().apply { if (i == null) remove(threadKey(address)) else putString(threadKey(address), i.encode()) }.apply()
    fun resolve(address: String): Identity = IdentityResolver.resolve(threadIdentity(address), defaultIdentity, aliases)
    /** Twilio Voice SDK settings (see docs/MANUAL.md "Alias calls over Twilio Voice"). */
    var twimlAppSid: String get() = p.getString("voice.appSid", "").orEmpty(); set(v) = p.edit().putString("voice.appSid", v.trim()).apply()
    var pushCredentialSid: String get() = p.getString("voice.pushCred", "").orEmpty(); set(v) = p.edit().putString("voice.pushCred", v.trim()).apply()
    /** Victorious's own Firebase project (for incoming-call pushes). Entered at runtime; never in the repo. */
    var fcmProjectId: String get() = p.getString("fcm.projectId", "").orEmpty(); set(v) = p.edit().putString("fcm.projectId", v.trim()).apply()
    var fcmAppId: String get() = p.getString("fcm.appId", "").orEmpty(); set(v) = p.edit().putString("fcm.appId", v.trim()).apply()
    var fcmApiKey: String get() = p.getString("fcm.apiKey", "").orEmpty(); set(v) = p.edit().putString("fcm.apiKey", v.trim()).apply()
    var fcmSenderId: String get() = p.getString("fcm.senderId", "").orEmpty(); set(v) = p.edit().putString("fcm.senderId", v.trim()).apply()
    fun fcmSet() = fcmProjectId.isNotBlank() && fcmAppId.isNotBlank() && fcmApiKey.isNotBlank() && fcmSenderId.isNotBlank()
    fun isSet() = accountSid.startsWith("AC") && apiKeySid.isNotBlank() && apiKeySecret.isNotBlank()
    /** Written with commit: the record must be on disk before the request it describes goes out. */
    val unknownSends = UnknownSends(
        { p.getStringSet("send.unknown", null)?.toSet() ?: emptySet() },
        { p.edit().putStringSet("send.unknown", it).commit() },
    )
    fun clear() = p.edit().clear().apply()
}

data class TwilioNumber(val sid: String, val phoneNumber: String, val friendlyName: String)
data class AvailableNumber(val phoneNumber: String, val locality: String)
data class SipDomain(val sid: String, val domainName: String)

class TwilioException(val status: Int, message: String) : Exception(message)

/** Minimal Twilio REST client (HTTPS + Basic auth with an API key). Call off the main thread. */
class TwilioClient(private val creds: TwilioCredentials) {
    private val base get() = "https://api.twilio.com/2010-04-01/Accounts/${creds.accountSid}"

    private fun call(method: String, url: String, form: Map<String, String> = emptyMap(), sends: Boolean = false): JSONObject {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = 10_000; c.readTimeout = 15_000
        val auth = Base64.encodeToString("${creds.apiKeySid}:${creds.apiKeySecret}".toByteArray(), Base64.NO_WRAP)
        c.setRequestProperty("Authorization", "Basic $auth")
        val body = if (method == "POST") {
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            form.entries.joinToString("&") { URLEncoder.encode(it.key, "UTF-8") + "=" + URLEncoder.encode(it.value, "UTF-8") }.toByteArray()
        } else null
        try {
            val (code, text) = if (sends) {
                postSend(c, body!!)
            } else {
                if (body != null) {
                    c.doOutput = true
                    c.outputStream.use { it.write(body) }
                }
                val status = c.responseCode
                status to (if (status < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            }
            val json = runCatching { JSONObject(text) }.getOrDefault(JSONObject())
            // Only Twilio's own error message is surfaced, never the request or credentials.
            if (code >= 400) throw TwilioException(code, json.optString("message", "HTTP $code"))
            return json
        } finally { c.disconnect() }
    }

    fun listNumbers(): List<TwilioNumber> {
        val a = call("GET", "$base/IncomingPhoneNumbers.json?PageSize=100").optJSONArray("incoming_phone_numbers") ?: return emptyList()
        return (0 until a.length()).map { a.getJSONObject(it) }.map { TwilioNumber(it.optString("sid"), it.optString("phone_number"), it.optString("friendly_name")) }
    }

    fun listSipDomains(): List<SipDomain> {
        val a = call("GET", "$base/SIP/Domains.json").optJSONArray("domains") ?: return emptyList()
        return (0 until a.length()).map { a.getJSONObject(it) }.map { SipDomain(it.optString("sid"), it.optString("domain_name")) }
    }

    /** Creates a SIP domain (name.sip.twilio.com), a credential list with one credential, and maps it for calls. */
    fun createSipDomainWithCredentials(domainPrefix: String, username: String, password: String): SipDomain {
        val d = call("POST", "$base/SIP/Domains.json", mapOf("DomainName" to "$domainPrefix.sip.twilio.com",
            "FriendlyName" to "VictorSMS $domainPrefix", "SipRegistration" to "true"))
        val cl = call("POST", "$base/SIP/CredentialLists.json", mapOf("FriendlyName" to "VictorSMS $domainPrefix"))
        val clSid = cl.getString("sid")
        call("POST", "$base/SIP/CredentialLists/$clSid/Credentials.json", mapOf("Username" to username, "Password" to password))
        val dSid = d.getString("sid")
        call("POST", "$base/SIP/Domains/$dSid/Auth/Calls/CredentialListMappings.json", mapOf("CredentialListSid" to clSid))
        call("POST", "$base/SIP/Domains/$dSid/Auth/Registrations/CredentialListMappings.json", mapOf("CredentialListSid" to clSid))
        return SipDomain(dSid, d.optString("domain_name"))
    }

    /** TwiML App whose Voice URL is Victorious's pc/voice_shim.py /voice endpoint (outbound SDK calls). No monthly fee. */
    fun createTwimlApp(voiceUrl: String): String {
        require(voiceUrl.startsWith("https://")) { "Voice URL must be https://" }
        return call("POST", "$base/Applications.json", mapOf("FriendlyName" to "VictorSMS Voice", "VoiceUrl" to voiceUrl, "VoiceMethod" to "POST")).getString("sid")
    }

    /** Points one of Victorious's OWN numbers' incoming calls at [voiceUrl] (pc/voice_shim.py /incoming). */
    fun setNumberVoiceUrl(number: String, voiceUrl: String) {
        require(voiceUrl.startsWith("https://")) { "Voice URL must be https://" }
        val owned = listNumbers()
        val match = FromNumberGuard.check(number, owned.map { it.phoneNumber }).getOrThrow()
        val sid = owned.first { it.phoneNumber == match }.sid
        call("POST", "$base/IncomingPhoneNumbers/$sid.json", mapOf("VoiceUrl" to voiceUrl, "VoiceMethod" to "POST"))
    }

    fun searchAvailable(country: String, areaCode: String): List<AvailableNumber> {
        val q = if (areaCode.isNotBlank()) "?AreaCode=" + URLEncoder.encode(areaCode, "UTF-8") + "&SmsEnabled=true&VoiceEnabled=true" else "?SmsEnabled=true&VoiceEnabled=true"
        val a = call("GET", "$base/AvailablePhoneNumbers/$country/Local.json$q").optJSONArray("available_phone_numbers") ?: return emptyList()
        return (0 until a.length()).map { a.getJSONObject(it) }.map { AvailableNumber(it.optString("phone_number"), it.optString("locality")) }
    }

    /** Monthly price for a local number in [country] from the Twilio Pricing API, e.g. "1.15 USD". */
    fun localNumberMonthlyPrice(country: String): String? = runCatching {
        val j = call("GET", "https://pricing.twilio.com/v1/PhoneNumbers/Countries/$country")
        val prices = j.optJSONArray("phone_number_prices") ?: return null
        (0 until prices.length()).map { prices.getJSONObject(it) }.firstOrNull { it.optString("number_type") == "local" }
            ?.let { it.optString("current_price") + " " + j.optString("price_unit") }
    }.getOrNull()

    /** Buys a number. ONLY call this after the user confirmed the cost dialog. */
    fun buyNumber(phoneNumber: String): TwilioNumber {
        val j = call("POST", "$base/IncomingPhoneNumbers.json", mapOf("PhoneNumber" to phoneNumber))
        return TwilioNumber(j.optString("sid"), j.optString("phone_number"), j.optString("friendly_name"))
    }

    /** Fetches Victorious's owned numbers from Twilio and rejects [from] unless it is one of them. */
    fun requireOwned(from: String): String =
        FromNumberGuard.check(from, listNumbers().map { it.phoneNumber }).getOrThrow()

    /**
     * Sends SMS (or MMS when [mediaUrl] is a public https URL) from Victorious's alias via the Messaging API.
     * User-initiated only, after the price dialog. The from-number is checked against the owned list.
     * Throws [TwilioUnknownOutcome] when Twilio may have accepted the message; never retried here.
     */
    fun sendMessage(from: String, to: String, body: String, mediaUrl: String? = null): String {
        val owned = requireOwned(from)
        val form = mutableMapOf("From" to owned, "To" to to, "Body" to body)
        if (!mediaUrl.isNullOrBlank()) {
            require(mediaUrl.startsWith("https://")) { "MMS media must be a public https URL." }
            form["MediaUrl"] = mediaUrl
        }
        return creds.unknownSends.track(owned, to, body, mediaUrl) {
            call("POST", "$base/Messages.json", form, sends = true).optString("sid")
        }
    }

    /**
     * Masked bridge call (no-SIP fallback): Twilio rings [myPhone] from the alias; when Victorious answers,
     * TwiML dials [callee] with callerId = alias (a Twilio number Victorious owns). Returns the call SID.
     */
    fun bridgeCall(alias: String, myPhone: String, callee: String): String {
        val owned = requireOwned(alias)
        require(PhoneNumbers.isE164(myPhone) && PhoneNumbers.isE164(callee)) { "Numbers must be in +E.164 format." }
        return call("POST", "$base/Calls.json", mapOf("From" to owned, "To" to myPhone, "Twiml" to TwiML.bridge(owned, callee))).optString("sid")
    }

    /** Outbound SMS price for [country] (first listed carrier), e.g. "0.0083 USD". Null if unavailable. */
    fun smsPrice(country: String = "US"): String? = runCatching {
        val j = call("GET", "https://pricing.twilio.com/v1/Messaging/Countries/$country")
        val c = j.optJSONArray("outbound_sms_prices")?.optJSONObject(0) ?: return null
        val p = c.optJSONArray("prices")?.optJSONObject(0) ?: return null
        p.optString("current_price") + " " + j.optString("price_unit") + " per segment"
    }.getOrNull()

    /** Outbound voice price per minute to [number] (Voice Pricing v2). Null if unavailable. */
    fun voicePricePerMinute(number: String): String? = runCatching {
        val j = call("GET", "https://pricing.twilio.com/v2/Voice/Numbers/" + URLEncoder.encode(number, "UTF-8"))
        val p = j.optJSONArray("outbound_call_prices")?.optJSONObject(0) ?: return null
        p.optString("current_price") + " " + j.optString("price_unit") + "/min"
    }.getOrNull()

    /**
     * The newest messages Twilio lists as sent from [alias] without media (a GET; nothing is sent or charged), for
     * [UnknownSends.resolve]. Bodies are used in memory to compare hashes and are not stored.
     */
    fun sentFromAlias(alias: String, pageSize: Int = 100): List<SentMessage> {
        val owned = requireOwned(alias)
        return sentMessages(owned, call("GET", "$base/Messages.json?PageSize=$pageSize&From=" + URLEncoder.encode(owned, "UTF-8")))
    }

    /** Checks every alias against Twilio's sent list and clears unknown sends that Twilio did create. Returns how many. */
    fun resolveUnknownSends(): Int =
        creds.aliases.sumOf { alias -> creds.unknownSends.resolve(sentFromAlias(alias)) }

    /** Recent messages to or from [alias] (both directions), newest first. Optionally only with [peer]. */
    fun aliasMessages(alias: String, peer: String? = null, pageSize: Int = 50): List<AliasMessage> {
        fun q(k1: String, v1: String, k2: String?, v2: String?) = "$base/Messages.json?PageSize=$pageSize&" +
            "$k1=" + URLEncoder.encode(v1, "UTF-8") + (if (k2 != null && v2 != null) "&$k2=" + URLEncoder.encode(v2, "UTF-8") else "")
        val inbound = call("GET", q("To", alias, "From", peer)).optJSONArray("messages")
        val outbound = if (peer != null) call("GET", q("From", alias, "To", peer)).optJSONArray("messages") else null
        return listOfNotNull(inbound, outbound).flatMap { a -> (0 until a.length()).map { a.getJSONObject(it) } }
            .map { AliasMessage.fromJson(alias, it) }
            .distinctBy { it.sid }.sortedByDescending { it.dateMs }
    }
}

data class AliasMessage(val sid: String, val alias: String, val peer: String, val body: String, val dateMs: Long, val outgoing: Boolean, val numMedia: Int, val status: String = "") {
    companion object {
        private val fmt get() = java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss Z", java.util.Locale.US)
        fun fromJson(alias: String, j: JSONObject): AliasMessage {
            val outgoing = j.optString("direction").startsWith("outbound")
            val date = j.optString("date_sent").ifBlank { j.optString("date_created") }
            return AliasMessage(j.optString("sid"), alias, if (outgoing) j.optString("to") else j.optString("from"),
                j.optString("body"), runCatching { fmt.parse(date)!!.time }.getOrDefault(0L), outgoing, j.optString("num_media").toIntOrNull() ?: 0, j.optString("status"))
        }
    }
}

/**
 * Outbound, media-free messages from a Twilio Messages list page, timed by `date_created` (when Twilio accepted the
 * request). A row without a readable time gets 0, so it never clears an unknown send.
 */
internal fun sentMessages(owned: String, page: JSONObject): List<SentMessage> {
    val a = page.optJSONArray("messages") ?: return emptyList()
    val fmt = java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss Z", java.util.Locale.US)
    return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
        .filter { it.optString("direction").startsWith("outbound") && it.optString("from") == owned }
        .filter { (it.optString("num_media").toIntOrNull() ?: 0) == 0 }
        .map { j ->
            val created = if (j.isNull("date_created")) "" else j.optString("date_created")
            SentMessage(owned, j.optString("to"), if (j.isNull("body")) "" else j.optString("body"),
                runCatching { fmt.parse(created)!!.time }.getOrDefault(0L))
        }
}

/**
 * Delivery words for an alias message, from the status Twilio reports. Only "delivered" counts as confirmed; anything
 * missing or not final stays "Delivery unconfirmed". Nothing here resends.
 */
object AliasDelivery {
    fun label(outgoing: Boolean, status: String): String? {
        if (!outgoing) return null
        return when (status.lowercase()) {
            "delivered", "read" -> "Delivered"
            "sent" -> "Sent · Delivery unconfirmed"
            "undelivered" -> "Sent · Not delivered"
            "failed" -> "Failed to send"
            "queued", "accepted", "scheduled", "sending" -> "Sending"
            else -> "Delivery unconfirmed"
        }
    }
}
