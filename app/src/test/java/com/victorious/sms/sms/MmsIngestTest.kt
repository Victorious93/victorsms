package com.victorious.sms.sms

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.victorious.sms.block.BlockAction
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MmsIngestTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val id = "0123456789abcdef0123456789abcdef"

    @After fun clean() { MmsDownloader.dir(ctx).deleteRecursively() }

    /** m-retrieve-conf from [from] with a single text/plain body. */
    private fun pdu(from: String, body: String): ByteArray = ByteArrayOutputStream().apply {
        write(0x8C); write(0x84)
        val addr = "$from/TYPE=PLMN".toByteArray(Charsets.ISO_8859_1)
        write(0x89); write(addr.size + 2); write(0x80); write(addr); write(0)
        write(0x84); write(0x83)
        write(body.toByteArray(Charsets.UTF_8))
    }.toByteArray()

    private fun recoveryFiles() = MmsDownloader.dir(ctx).listFiles().orEmpty().filter { it.name.endsWith(".pdu") }

    @Test fun blockedSenderIsNeverWrittenToTheInbox() {
        var inserted = 0
        var spam: Pair<String, String>? = null
        val out = MmsIngest.process(ctx, id, pdu("+15550001111", "buy now"),
            decide = { from, _ -> if (from == "+15550001111") BlockAction.BLOCK else BlockAction.ALLOW },
            spam = { f, t -> spam = f to t },
            insert = { _, _ -> inserted++; 1L })
        assertEquals(MmsIngest.Outcome.BLOCKED, out)
        assertEquals(0, inserted)
        assertEquals("+15550001111", spam?.first)
        assertTrue(spam!!.second.contains("buy now"))
        assertTrue(recoveryFiles().isEmpty())
    }

    @Test fun silencedSenderIsStoredAsRead() {
        var read: Boolean? = null
        val out = MmsIngest.process(ctx, id, pdu("+15550002222", "hi"),
            decide = { _, _ -> BlockAction.SILENCE }, spam = { _, _ -> fail("not spam") },
            insert = { _, r -> read = r; 7L })
        assertEquals(MmsIngest.Outcome.STORED, out)
        assertEquals(true, read)
    }

    @Test fun keywordRulesSeeTheMmsText() {
        var seen = ""
        MmsIngest.process(ctx, id, pdu("+15550003333", "WIN a prize"),
            decide = { _, text -> seen = text; BlockAction.ALLOW }, spam = { _, _ -> }, insert = { _, r -> assertFalse(r); 1L })
        assertTrue(seen.contains("WIN a prize"))
    }

    @Test fun onlyAnAllowedStoredMmsRaisesTheAlert() {
        val alerts = mutableListOf<Long>()
        for ((action, expectAlert) in listOf(BlockAction.ALLOW to true, BlockAction.SILENCE to false, BlockAction.BLOCK to false)) {
            alerts.clear()
            MmsIngest.process(ctx, id, pdu("+15550004444", "pic"), decide = { _, _ -> action }, spam = { _, _ -> },
                insert = { _, _ -> 42L }, notify = { alerts += it })
            assertEquals(action.name, if (expectAlert) listOf(42L) else emptyList<Long>(), alerts)
        }
        alerts.clear()
        MmsIngest.process(ctx, id, pdu("+15550004444", "pic"), decide = { _, _ -> BlockAction.ALLOW }, spam = { _, _ -> },
            insert = { _, _ -> null }, notify = { alerts += it })
        assertTrue("no alert when the provider refused the MMS", alerts.isEmpty())
    }

    @Test fun undecodablePduKeepsOneBoundedRecoveryCopy() {
        val out = MmsIngest.process(ctx, id, byteArrayOf(1, 2, 3), decide = { _, _ -> BlockAction.ALLOW }, spam = { _, _ -> }, insert = { _, _ -> 1L })
        assertEquals(MmsIngest.Outcome.RECOVERY_KEPT, out)
        assertEquals(listOf("$id.pdu"), recoveryFiles().map { it.name })
    }

    @Test fun recoveryCopiesAreCappedByCount() {
        repeat(MmsIngest.MAX_RECOVERY_FILES + 5) { i ->
            val name = "%032x".format(i)
            assertTrue(MmsIngest.keepRecovery(ctx, name, ByteArray(10)))
            MmsDownloader.dir(ctx).resolve("$name.pdu").setLastModified(1_000_000L + i * 1_000L)
        }
        val left = recoveryFiles().map { it.name }.toSet()
        assertEquals(MmsIngest.MAX_RECOVERY_FILES, left.size)
        assertFalse("%032x".format(0) + ".pdu" in left)
        assertTrue("%032x".format(MmsIngest.MAX_RECOVERY_FILES + 4) + ".pdu" in left)
    }

    @Test fun recoveryCopiesAreCappedByBytes() {
        val big = (MmsIngest.MAX_RECOVERY_BYTES / 3).toInt()
        repeat(4) { i ->
            val name = "%032x".format(100 + i)
            assertTrue(MmsIngest.keepRecovery(ctx, name, ByteArray(big)))
            MmsDownloader.dir(ctx).resolve("$name.pdu").setLastModified(2_000_000L + i * 1_000L)
        }
        assertTrue(recoveryFiles().sumOf { it.length() } <= MmsIngest.MAX_RECOVERY_BYTES)
        assertFalse(recoveryFiles().any { it.name == "%032x".format(100) + ".pdu" })
        assertFalse(MmsIngest.keepRecovery(ctx, "../escape", ByteArray(1)))
    }
}
