package com.victorious.sms

import com.victorious.sms.twilio.TwilioUnknownOutcome
import com.victorious.sms.twilio.postSend
import com.victorious.sms.twilio.sendErrorText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** [postSend] against a loopback stand-in; not Twilio, and plain HTTP rather than TLS. */
class TwilioSendOutcomeTest {
    private val body = "From=%2B15550100&Body=hi".toByteArray()

    /** Reads each whole request, then writes [reply] (empty = hang up without answering). */
    private class Stub(private val reply: String) : AutoCloseable {
        private val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        val requests = AtomicInteger()
        private val worker = thread {
            while (true) {
                val socket = try { server.accept() } catch (e: IOException) { break }
                socket.use { serve(it) }
            }
        }
        private fun serve(s: Socket) {
            val input = s.getInputStream()
            val head = StringBuilder()
            while (!head.endsWith("\r\n\r\n")) head.append(input.read().takeIf { it >= 0 }?.toChar() ?: return)
            var left = Regex("(?i)content-length: (\\d+)").find(head)!!.groupValues[1].toInt()
            while (left-- > 0) input.read()
            requests.incrementAndGet()
            s.getOutputStream().apply { write(reply.toByteArray()); flush() }
        }
        fun open() = (URL("http://127.0.0.1:${server.localPort}/Messages.json").openConnection() as HttpURLConnection)
            .apply { connectTimeout = 2_000; readTimeout = 2_000 }
        override fun close() { server.close(); worker.join() }
    }

    private fun reply(status: String, text: String) =
        "HTTP/1.1 $status\r\nContent-Length: ${text.length}\r\nConnection: close\r\n\r\n$text"

    private fun unknown(replyText: String) = Stub(replyText).use { stub ->
        assertThrows(TwilioUnknownOutcome::class.java) { postSend(stub.open(), body) }
        assertEquals(1, stub.requests.get())
    }

    @Test fun acceptedAndRejectedAreDefinite() {
        Stub(reply("201 Created", "{\"sid\":\"SM1\"}")).use {
            assertEquals(201 to "{\"sid\":\"SM1\"}", postSend(it.open(), body))
        }
        Stub(reply("400 Bad Request", "{\"message\":\"no\"}")).use {
            assertEquals(400 to "{\"message\":\"no\"}", postSend(it.open(), body))
        }
    }

    @Test fun noAnswerIsUnknownAndPostedOnce() = unknown("")

    @Test fun serverErrorIsUnknown() = unknown(reply("503 Service Unavailable", "{}"))

    @Test fun redirectIsUnknown() = unknown("HTTP/1.1 302 Found\r\nLocation: /x\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")

    @Test fun cutOffBodyKeepsTheStatus() {
        Stub("HTTP/1.1 201 Created\r\nContent-Length: 100\r\nConnection: close\r\n\r\n{").use {
            assertEquals(201, postSend(it.open(), body).first)
        }
    }

    @Test fun refusedConnectionIsNotUnknown() {
        val stub = Stub("")
        val connection = stub.open()
        stub.close()
        val e = assertThrows(IOException::class.java) { postSend(connection, body) }
        assertFalse(e is TwilioUnknownOutcome)
    }

    @Test fun unknownIsNotLabelledFailed() {
        assertTrue(sendErrorText(TwilioUnknownOutcome()).startsWith("Outcome unknown"))
        assertEquals("Failed: nope", sendErrorText(IOException("nope")))
    }
}
