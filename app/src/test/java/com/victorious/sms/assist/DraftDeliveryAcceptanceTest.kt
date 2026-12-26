package com.victorious.sms.assist

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.victorious.comms.Author
import com.victorious.comms.DraftFilter
import com.victorious.sms.matrix.UiMessage
import com.victorious.sms.sms.CarrierSms
import com.victorious.sms.sms.SmsDelivery
import com.victorious.sms.sms.SmsSendStore
import com.victorious.sms.sms.SmsSim
import com.victorious.sms.sms.SmsSubmissionState
import com.victorious.sms.archive.AndroidSqlDb
import com.victorious.sms.twilio.AliasDelivery
import android.database.sqlite.SQLiteDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetSocketAddress
import com.sun.net.httpserver.HttpServer

/**
 * Roadmap "Private AI drafts and delivery evidence" acceptance tests: a draft preview/send against a recording PC stand-in,
 * an unreachable PC (offline), delayed receipts, and restart after handoff. Synthetic secrets only; no real PC or phone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DraftDeliveryAcceptanceTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private var server: HttpServer? = null

    @org.junit.Before fun keyStore() { installTestAndroidKeyStore() }

    @After fun stop() { server?.stop(0); File(ctx.filesDir, "draft_origins.json").delete() }

    private val secrets = listOf("482913", "hunter2secret", "a1b2c3d4e5f6g7h8i9j0", "4111111111111111", "5552018899", "sk-ant-api03-abcdefghijklmnopqrstuvwx")
    private val history = listOf(
        false to "Your verification code is 482913",
        false to "password: hunter2secret",
        false to "Authorization: Bearer a1b2c3d4e5f6g7h8i9j0",
        false to "card 4111 1111 1111 1111",
        false to "call +1 555 201 8899 when free",
        false to "key sk-ant-api03-abcdefghijklmnopqrstuvwx",
        true to "ok, see you at 7",
    )

    private class Recorded(val path: String, val body: String)

    private fun startPc(requests: MutableList<Recorded>, reply: String = "See you at 7."): String {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/") { ex ->
            val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            synchronized(requests) { requests.add(Recorded(ex.requestURI.path, body)) }
            val out = ("{\"message\":{\"content\":\"" + reply + "\"}}").toByteArray()
            ex.sendResponseHeaders(200, out.size.toLong()); ex.responseBody.use { it.write(out) }
        }
        s.start(); server = s
        return "http://127.0.0.1:" + s.address.port
    }

    @Test fun draftPreviewAndSendCarryNoSecretToTheRecordingPcAndNothingIsLogged() {
        val requests = mutableListOf<Recorded>()
        PcSettings(ctx).llmUrl = startPc(requests)
        val p = Drafter.prepare(ctx, "+15552018899", history)
        val preview = Drafter.previewText(p)
        assertTrue(requests.isEmpty()) // the preview sends nothing
        secrets.forEach { assertFalse(it, preview.contains(it)) }
        assertTrue(preview.contains(DraftFilter.PLACEHOLDER))
        org.robolectric.shadows.ShadowLog.clear()
        val outcome = Drafter.send(ctx, p) // the real send path, through PcLlm.chat
        assertEquals("See you at 7.", outcome.text)
        assertEquals(1, requests.size)
        assertEquals("/api/chat", requests.single().path)
        val sent = requests.single().body
        secrets.forEach { assertFalse(it, sent.contains(it)) }
        assertTrue(sent.contains(DraftFilter.PLACEHOLDER))
        // Nothing in the app's own draft path logs; check that no secret appears in what the outcome exposes.
        val logs = ArrayList<String>()
        logs.add(outcome.text); logs.add(outcome.filterNote.orEmpty()); logs.add(preview)
        org.robolectric.shadows.ShadowLog.getLogs().forEach { logs.add(it.msg.orEmpty()); logs.add(it.throwable?.stackTraceToString().orEmpty()) }
        logs.forEach { l -> secrets.forEach { assertFalse(it, l.contains(it)) } }
    }

    @Test fun anUnreachablePcFailsOnceWithoutRetryingAndLeaksNothing() {
        // A port nobody listens on: the PC is "offline".
        val probe = java.net.ServerSocket(0); val port = probe.localPort; probe.close()
        PcSettings(ctx).llmUrl = "http://127.0.0.1:" + port
        val p = Drafter.prepare(ctx, "Ana", history)
        org.robolectric.shadows.ShadowLog.clear()
        val r = runCatching { Drafter.send(ctx, p) }
        assertTrue(r.isFailure)
        // The failure is the unreachable PC itself, not something earlier.
        assertTrue(r.exceptionOrNull().toString(), r.exceptionOrNull() is java.io.IOException)
        val msg = r.exceptionOrNull()?.message.orEmpty()
        secrets.forEach { assertFalse(it, msg.contains(it)) }
        org.robolectric.shadows.ShadowLog.getLogs().forEach { l -> secrets.forEach { assertFalse(it, (l.msg.orEmpty() + l.throwable?.stackTraceToString().orEmpty()).contains(it)) } }
        // Preparing again (the owner tapping Draft reply again) still sends nothing by itself.
        val again = Drafter.prepare(ctx, "Ana", history)
        secrets.forEach { assertFalse(it, Drafter.previewText(again).contains(it)) }
    }

    @Test fun aDelayedOrMissingReceiptStaysUnconfirmedAndNeverResends() {
        val sqlite = SQLiteDatabase.create(null)
        val store = SmsSendStore(AndroidSqlDb(sqlite))
        val now = 10_000L
        val b = store.begin("k1", "+15550100142", "AI draft text", SmsSim(1, "SIM 1"), Author.BOT_APPROVED, 1, now)
        store.sent(b.id, 0, android.app.Activity.RESULT_OK)
        val r = store.byId(b.id)!!
        assertEquals(SmsSubmissionState.SENT, r.state(now + 3_600_000L))
        assertEquals(SmsDelivery.UNCONFIRMED, r.delivery)
        assertEquals("Sent · Delivery unconfirmed", r.statusLabel(now + 3_600_000L))
        assertEquals(Author.BOT_APPROVED, r.author)
        // Reopening later (restart) with the same request key does not create a second send.
        val again = SmsSendStore(AndroidSqlDb(sqlite)).begin("k1", "+15550100142", "AI draft text", SmsSim(1, "SIM 1"), Author.BOT_APPROVED, 1, now + 5_000)
        assertFalse(again.created)
        assertEquals(1, store.recent().size)
        // A late receipt then confirms it, still one send.
        store.delivered(b.id, 0, SmsDelivery.DELIVERED)
        assertEquals("Delivered", store.byId(b.id)!!.statusLabel(now + 7_200_000L))
        assertEquals(1, store.recent().size)
        sqlite.close()
        assertNull(CarrierSms.deliveryStatus("3gpp", 2))
    }

    @Test fun restartAfterHandoffNeverDuplicatesASend() {
        val sqlite = SQLiteDatabase.create(null)
        val store = SmsSendStore(AndroidSqlDb(sqlite))
        val b = store.begin("handoff", "+15550100142", "hello", SmsSim(1, "SIM 1"), Author.BOT_EDITED, 2, 1_000L)
        assertTrue(b.created)
        store.markDispatchUnknown(b.id) // handed off, outcome unknown when the app stopped
        repeat(3) {
            val reopened = SmsSendStore(AndroidSqlDb(sqlite))
            val retry = reopened.begin("handoff", "+15550100142", "hello", SmsSim(1, "SIM 1"), Author.BOT_EDITED, 2, 2_000L)
            assertFalse(retry.created)
            assertEquals(SmsSubmissionState.UNKNOWN, reopened.byId(b.id)!!.state(2_000L))
        }
        assertEquals(1, store.recent().size)
        sqlite.close()
    }

    @Test fun aliasAndMatrixOriginsAreStoredHashedAndEncrypted() {
        val o = DraftOrigins
        assertTrue(o.record(ctx, o.aliasKey("SM123"), Author.BOT_APPROVED, 100L))
        assertTrue(o.record(ctx, o.matrixKey("!room:example", "Sounds good"), Author.BOT_EDITED, 200L))
        assertFalse(o.record(ctx, o.aliasKey("SM999"), Author.OWNER, 300L))
        val raw = File(ctx.filesDir, "draft_origins.json").readBytes().toString(Charsets.ISO_8859_1)
        assertFalse(raw.contains("SM123")); assertFalse(raw.contains("Sounds good")); assertFalse(raw.contains("room"))
        val a = o.authors(ctx)
        assertEquals(Author.BOT_APPROVED, a[o.aliasKey("SM123")])
        assertEquals(Author.BOT_EDITED, a[o.matrixKey("!room:example", "Sounds good")])
        assertNull(a[o.aliasKey("SM999")])
    }

    private fun msg(key: String, body: String, at: Long, mine: Boolean = true, event: String? = "e" + key) =
        UiMessage(key, "me", body, mine, eventId = event, timestampMs = at)

    @Test fun matrixLabelsMatchTheEarliestOwnMessageAfterTheRecordOnce() {
        val room = "!r:example"
        val entries = listOf(DraftOrigins.Entry(DraftOrigins.matrixKey(room, "Sounds good"), Author.BOT_APPROVED, 10_000L))
        val msgs = listOf(
            msg("a", "Sounds good", 5_000L),          // earlier, the owner's own: not labelled
            msg("b", "Sounds good", 11_000L),         // the AI draft send
            msg("c", "Sounds good", 50_000L),         // later repeat: not labelled
            msg("d", "Sounds good", 12_000L, mine = false),
            msg("e", "Sounds good", 12_000L, event = null), // still sending
        )
        val labels = matrixLabels(room, msgs, entries)
        assertEquals(mapOf("b" to Author.BOT_APPROVED), labels)
        assertTrue(matrixLabels("!other:example", msgs, entries).isEmpty())
    }

    @Test fun aliasDeliveryWordsNeverCallAMissingStatusDelivered() {
        assertEquals("Delivered", AliasDelivery.label(true, "delivered"))
        assertEquals("Sent · Delivery unconfirmed", AliasDelivery.label(true, "sent"))
        assertEquals("Delivery unconfirmed", AliasDelivery.label(true, ""))
        assertEquals("Delivery unconfirmed", AliasDelivery.label(true, "something-new"))
        assertNull(AliasDelivery.label(false, "received"))
    }
}
