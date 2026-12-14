package com.victorious.sms.relay

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import javax.net.ssl.SSLException

/**
 * The QR code a phone shows while it waits for pairing, and the strict reader for the one the other phone scans.
 *
 * Payload (one line, ASCII): victorsms-pair:v1|HOST:PORT|FINGERPRINT   (FINGERPRINT = 64 hex chars, the SHA-256 of the relay certificate).
 * It carries only what is public anyway (the mesh address and the certificate fingerprint): no token, no code, no permission.
 * A scanned payload is untrusted input from a camera. It is never logged, never echoed in a message and never acts by itself:
 * it only fills the peer address and pins the fingerprint the pair request must meet. Pairing then needs the same 6-digit
 * comparison on both phones as manual pairing, and every permission of the new phone starts off.
 */
object RelayPairingQr {
    const val SCHEME = "victorsms-pair:v1"
    const val MAX_CHARS = 200

    data class Payload(val address: String, val fingerprint: String)

    enum class Reason(val message: String) {
        EMPTY("The scan returned nothing."),
        TOO_LONG("That code is too long to be a VictorSMS pairing code."),
        NOT_PAIRING_CODE("That is not a VictorSMS pairing code."),
        BAD_ADDRESS("The pairing code has an address that cannot be used."),
        BAD_FINGERPRINT("The pairing code has a malformed key fingerprint."),
    }

    sealed interface Result {
        data class Valid(val payload: Payload) : Result
        data class Invalid(val reason: Reason) : Result
    }

    const val CAMERA_DENIED_MESSAGE =
        "Camera permission was not granted, so scanning is off. You can still pair by typing the other phone's address, or allow Camera for VictorSMS in the system settings."

    /** The text to put in a QR code, or null if the address or fingerprint would not pass [parse] (so we never show a code we would refuse). */
    fun encode(address: String, fingerprint: String): String? {
        val text = SCHEME + "|" + address + "|" + fingerprint.lowercase()
        return if (parse(text) is Result.Valid) text else null
    }

    fun parse(raw: String?): Result {
        if (raw == null || raw.isEmpty()) return Result.Invalid(Reason.EMPTY)
        if (raw.length > MAX_CHARS) return Result.Invalid(Reason.TOO_LONG)
        val parts = raw.split('|')
        if (parts.size != 3 || parts[0] != SCHEME) return Result.Invalid(Reason.NOT_PAIRING_CODE)
        if (!validAddress(parts[1])) return Result.Invalid(Reason.BAD_ADDRESS)
        if (!HEX64.matches(parts[2])) return Result.Invalid(Reason.BAD_FINGERPRINT)
        return Result.Valid(Payload(parts[1], parts[2].lowercase()))
    }

    private val CODE = Regex("^[a-z_]{1,40}$")
    private val HEX64 = Regex("^[0-9a-fA-F]{64}$")
    private val LABEL = Regex("^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$")
    private val IPV4 = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$")

    /** host:port where host is a dotted IPv4 literal or a lower-case DNS name (mesh names), port 1..65535. No IPv6, no whitespace, no userinfo, no path. */
    internal fun validAddress(a: String): Boolean {
        val i = a.lastIndexOf(':')
        if (i <= 0 || i == a.length - 1) return false
        val host = a.substring(0, i)
        val port = a.substring(i + 1)
        if (port.length > 5 || !port.all { it in '0'..'9' }) return false
        if (port.toInt() !in 1..65535) return false
        if (host.length > 253) return false
        val v4 = IPV4.matchEntire(host)
        if (v4 != null) {
            val o = v4.groupValues.drop(1).map { it.toInt() }
            if (o.any { it > 255 }) return false
            return o[0] != 0 && o[0] != 127 && o[0] < 224
        }
        if (host.all { it in '0'..'9' || it == '.' }) return false // a malformed number, not a name
        return host.split('.').all { LABEL.matches(it) }
    }

    /** What to tell the owner when the pair request to a scanned phone failed. Never includes the address, key or any error text. */
    fun pairFailureMessage(pinnedByQr: Boolean, error: Throwable?, replyError: String?): String {
        val tlsRefused = generateSequence(error) { it.cause }.any { it is SSLException }
        return when {
            pinnedByQr && (replyError == "peer_cert_mismatch" || tlsRefused) ->
                "The phone at that address is not the one in the QR code (its key does not match). Pairing was refused."
            error != null -> "Could not connect to that phone. Check that it is waiting for pairing and reachable on the mesh."
            replyError != null -> "Pairing refused by the other phone" + (if (CODE.matches(replyError)) " ($replyError)." else ".")
            else -> "Pairing failed."
        }
    }

    /** The QR as a square grid of dark modules (true = dark), without a quiet zone, or null if [text] cannot be encoded. */
    fun matrix(text: String): Array<BooleanArray>? = runCatching {
        val hints = mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M)
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints)
        Array(m.height) { y -> BooleanArray(m.width) { x -> m[x, y] } }
    }.getOrNull()
}
