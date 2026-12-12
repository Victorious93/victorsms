package com.victorious.sms.bridge

import com.victorious.sms.block.Blocklist
import com.victorious.sms.sms.SmsMessage
import com.victorious.sms.sms.SmsThread
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Victorious Framework: sms.list_threads / sms.read_thread wire shaping. Pure JVM — no ContentResolver.
 * Authorization (External control + READ) is covered by NodeStatusTest / PairingPolicy; this covers paging,
 * block-list hiding, and body/snippet caps so numbers and bodies never need to be logged to prove the cut.
 */
class SmsThreadOpsTest {
    private fun thread(id: Long, address: String, snippet: String, dateMs: Long, unread: Boolean = false) =
        SmsThread(id, address, snippet, dateMs, unread)

    private fun msg(id: Long, address: String, body: String, dateMs: Long, outgoing: Boolean = false, unread: Boolean = false) =
        SmsMessage(id, address, body, dateMs, outgoing, unread = unread)

    @Test fun listReturnsNewestFirstAndRespectsLimitAndKeyset() {
        val threads = listOf(
            thread(1, "+15550001", "a", 100),
            thread(2, "+15550002", "b", 200),
            thread(3, "+15550003", "c", 300),
            thread(4, "+15550004", "d", 300), // same date, higher id sorts first
        )
        val page = SmsThreadOps.list(threads, JSONObject().put("limit", 2)) as SmsThreadOps.Reply.Ok
        val ids = (0 until page.result.getJSONArray("threads").length()).map {
            page.result.getJSONArray("threads").getJSONObject(it).getLong("threadId")
        }
        assertEquals(listOf(4L, 3L), ids)
        assertTrue(page.result.getBoolean("hasMore"))
        assertEquals(2, page.result.getInt("limit"))

        val next = SmsThreadOps.list(
            threads,
            JSONObject().put("limit", 2).put("beforeDateMs", 300).put("beforeThreadId", 3),
        ) as SmsThreadOps.Reply.Ok
        val nextIds = (0 until next.result.getJSONArray("threads").length()).map {
            next.result.getJSONArray("threads").getJSONObject(it).getLong("threadId")
        }
        assertEquals(listOf(2L, 1L), nextIds)
        assertFalse(next.result.getBoolean("hasMore"))
    }

    @Test fun listOmitsBlockedSendersAndBlankAddresses() {
        val threads = listOf(
            thread(1, "+15550001", "ok", 100),
            thread(2, "+15559999", "blocked", 200),
            thread(3, "", "blank", 300),
            thread(0, "+15550003", "bad-id", 400),
        )
        val r = SmsThreadOps.list(threads, JSONObject(), isBlocked = { it == "+15559999" }) as SmsThreadOps.Reply.Ok
        val arr = r.result.getJSONArray("threads")
        assertEquals(1, arr.length())
        assertEquals(1L, arr.getJSONObject(0).getLong("threadId"))
        assertEquals("+15550001", arr.getJSONObject(0).getString("address"))
    }

    @Test fun unavailableOrMalformedPrivacyRulesNeverQueryProvider() {
        val loaders: List<() -> (String) -> Boolean> = listOf(
            { throw SecurityException("private storage unavailable") },
            { Blocklist.strictNumberBlocker(mapOf("n:+15559999" to "invalid")) },
            { Blocklist.strictNumberBlocker(mapOf("patterns" to "[not valid JSON")) },
            { Blocklist.strictNumberBlocker(mapOf("patterns" to false)) },
        )
        for (load in loaders) {
            val reply = SmsThreadOps.withPrivacyRules(load) {
                throw AssertionError("provider must not be queried without valid privacy rules")
            }
            assertEquals(SmsThreadOps.Reply.Err("internal_error"), reply)
        }
    }

    @Test fun verifiedNumberRulesPreserveExplicitOverrides() {
        val blocker = Blocklist.strictNumberBlocker(mapOf(
            "n:+15550001" to "ALLOW",
            "n:+15550002" to "BLOCK",
            "patterns" to """[{"p":"+1555*","k":false,"a":"BLOCK"}]""",
        ))
        assertFalse(blocker("+1 555 0001"))
        assertTrue(blocker("+15550002"))
        assertTrue(blocker("+15550003"))
        assertFalse(blocker("+16660003"))
    }

    @Test fun listClipsSnippetAndAddress() {
        val longAddr = "A".repeat(SmsThreadOps.MAX_ADDRESS + 10)
        val longSnippet = "S".repeat(SmsThreadOps.MAX_SNIPPET + 10)
        val r = SmsThreadOps.list(listOf(thread(9, longAddr, longSnippet, 1)), JSONObject()) as SmsThreadOps.Reply.Ok
        val o = r.result.getJSONArray("threads").getJSONObject(0)
        assertEquals(SmsThreadOps.MAX_ADDRESS, o.getString("address").length)
        assertEquals(SmsThreadOps.MAX_SNIPPET, o.getString("snippet").length)
    }

    @Test fun readRejectsBadThreadIdAndBlockedPeer() {
        assertEquals("invalid_parameters", (SmsThreadOps.read(0, emptyList(), JSONObject()) as SmsThreadOps.Reply.Err).code)
        val blocked = SmsThreadOps.read(
            7,
            listOf(msg(1, "+15559999", "hi", 1)),
            JSONObject(),
            isBlocked = { it == "+15559999" },
        ) as SmsThreadOps.Reply.Err
        assertEquals("not_found", blocked.code)
    }

    @Test fun readPagesOldestFirstWithinNewestPageAndClipsBody() {
        val messages = (1..5).map { i -> msg(i.toLong(), "+15550001", "body-$i", i * 10L) } +
            listOf(msg(99, "+15550001", "X".repeat(SmsThreadOps.MAX_BODY + 5), 25))
        val page = SmsThreadOps.read(7, messages, JSONObject().put("limit", 3)) as SmsThreadOps.Reply.Ok
        assertEquals(7L, page.result.getLong("threadId"))
        assertTrue(page.result.getBoolean("hasMore"))
        val arr = page.result.getJSONArray("messages")
        assertEquals(3, arr.length())
        // Newest page of 3 among date 50,40,30,25(id99),20,10 → take 50,40,30 then reverse to oldest-first.
        assertEquals(listOf(3L, 4L, 5L), (0 until arr.length()).map { arr.getJSONObject(it).getLong("id") })
        assertEquals(listOf(30L, 40L, 50L), (0 until arr.length()).map { arr.getJSONObject(it).getLong("dateMs") })

        val older = SmsThreadOps.read(
            7, messages,
            JSONObject().put("limit", 3).put("beforeDateMs", 30).put("beforeId", 3),
        ) as SmsThreadOps.Reply.Ok
        val olderIds = (0 until older.result.getJSONArray("messages").length()).map {
            older.result.getJSONArray("messages").getJSONObject(it).getLong("id")
        }
        assertEquals(listOf(1L, 2L, 99L), olderIds)
        val clipped = older.result.getJSONArray("messages").getJSONObject(2).getString("body")
        assertEquals(SmsThreadOps.MAX_BODY, clipped.length)

        val empty = SmsThreadOps.read(42, emptyList(), JSONObject()) as SmsThreadOps.Reply.Ok
        assertEquals(0, empty.result.getJSONArray("messages").length())
        assertFalse(empty.result.getBoolean("hasMore"))
    }

    @Test fun limitIsClampedAndOpsAreAuthorizedAsReadWithoutConfirm() {
        assertEquals(1, SmsThreadOps.limitOf(JSONObject().put("limit", 0)))
        assertEquals(SmsThreadOps.MAX_LIMIT, SmsThreadOps.limitOf(JSONObject().put("limit", 9999)))
        assertEquals(SmsThreadOps.DEFAULT_LIMIT, SmsThreadOps.limitOf(JSONObject()))
        assertEquals(OpGroup.READ, opGroupOf(SmsThreadCapability.LIST))
        assertEquals(OpGroup.READ, opGroupOf(SmsThreadCapability.READ))
        val id = CallerIdentity("ai.droidcommand.app", "AA:BB")
        val app = PairedApp(id.packageName, id.certSha256, true, setOf(OpGroup.READ))
        for (op in SmsThreadCapability.OPS) {
            val allowed = PairingPolicy.decide(true, listOf(id), listOf(app), op).decision as AuthDecision.Allowed
            assertFalse(allowed.needsUserConfirm)
            assertEquals(AuthDecision.Denied("permission_denied"), PairingPolicy.decide(true, listOf(id), listOf(app.copy(groups = setOf(OpGroup.SEND))), op).decision)
            assertEquals(AuthDecision.Denied("external_control_disabled"), PairingPolicy.decide(false, listOf(id), listOf(app), op).decision)
        }
    }
}
