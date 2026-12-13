package com.victorious.sms.twilio

import java.io.IOException
import java.net.HttpURLConnection

/** The send may have reached Twilio and no usable answer came back, so it is neither sent nor failed. */
class TwilioUnknownOutcome(cause: Throwable? = null) : IOException(
    "Outcome unknown: Twilio may have accepted this message. Check the alias messages before sending it again.", cause)

/** What the screens show for a failed action. An unknown send is never labelled "Failed". */
fun sendErrorText(e: Throwable): String =
    if (e is TwilioUnknownOutcome) e.message!! else "Failed: " + (e.message ?: e.javaClass.simpleName)

/**
 * POSTs [body] once on an unused [c] and returns the status and response text. A failure to connect
 * propagates as is (nothing was sent). After that, an I/O error or a 5xx is [TwilioUnknownOutcome].
 */
internal fun postSend(c: HttpURLConnection, body: ByteArray): Pair<Int, String> {
    c.requestMethod = "POST"
    c.doOutput = true
    c.instanceFollowRedirects = false
    // A streamed body cannot be replayed, so the HTTP stack cannot silently send it twice.
    c.setFixedLengthStreamingMode(body.size)
    c.connect()
    val code = try {
        c.outputStream.use { it.write(body) }
        c.responseCode
    } catch (e: IOException) {
        throw TwilioUnknownOutcome(e)
    }
    if (code !in 200..299 && code !in 400..499) throw TwilioUnknownOutcome()
    // The status already decides the outcome; a body cut short must not turn it back into an error.
    val text = runCatching {
        (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }
    }.getOrNull().orEmpty()
    return code to text
}
