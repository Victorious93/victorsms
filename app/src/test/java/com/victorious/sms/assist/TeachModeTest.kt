package com.victorious.sms.assist

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.victorious.comms.Author
import com.victorious.sms.atrest.FileCipher
import com.victorious.sms.sms.SmsMessage
import com.victorious.sms.sms.SmsSendReceipt
import com.victorious.sms.sms.SmsSim
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TeachModeTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()
    private val file get() = File(ctx.noBackupFilesDir, "sms-lessons.v1")
    private val sent = SmsSendReceipt(12, "private-number", "be right there", System.currentTimeMillis(),
        SmsSim(1, "private-sim"), 44, Author.OWNER, 1, 1, 0, 0, 0, null, false)
    private fun message(r: SmsSendReceipt) = SmsMessage(44, r.address, r.body, r.createdAt, true, r)

    @Before fun clean() { file.delete() }

    @Test fun takeoverIsIndependentAndOffInvalidatesInFlightSends() {
        val off = TeachMode()
        assertNull(off.session)
        assertEquals(off, off.submitted(null, sent, true))
        val on = off.learning(true)
        val queued = on.copy(takeover = true).submitted(on.session, sent, true)
        assertTrue(queued.takeover)
        assertEquals(listOf(message(sent)), queued.candidates(listOf(message(sent))))
        assertTrue(queued.dismiss(sent.id).pending.isEmpty())
        val restarted = queued.learning(false).learning(true)
        assertTrue(restarted.pending.isEmpty())
        assertTrue(restarted.submitted(on.session, sent, true).pending.isEmpty())
    }

    @Test fun onlyManualSentReceiptsFromThisSessionAreOffered() {
        val on = TeachMode().learning(true)
        assertTrue(on.submitted(on.session, sent, false).pending.isEmpty())
        assertTrue(on.submitted(on.session, sent.copy(author = Author.BOT_EDITED), true).pending.isEmpty())
        val queued = on.submitted(on.session, sent.copy(accepted = 0), true)
        val blocked = listOf(sent.copy(accepted = 0), sent.copy(accepted = 0, rejected = 1),
            sent.copy(parts = 2, rejected = 1), sent.copy(accepted = 0, uncertainDispatch = true),
            sent.copy(id = 45), sent.copy(author = Author.BOT_AUTO), sent.copy(body = "code 982345"))
        assertTrue(queued.candidates(blocked.map(::message) + message(sent).copy(receipt = null, providerSent = true)).isEmpty())
        assertEquals(1, queued.candidates(listOf(message(sent), message(sent))).size)
        assertFalse(teachable("password is abc"))
        assertFalse(teachable("call 555-123-4567"))
        assertFalse(teachable("go to https://example.com"))
        assertTrue(teachable("cool see you at 7"))
    }

    @Test fun encryptedBookExportsOnlyReviewedFieldsAndIsolatesProfiles() {
        val book = LessonBook(ctx)
        book.add("Personal", 71, "train", "free today?", "after lunch")
        book.add("Personal", 71, "train", "later?", "sure thing")
        book.add("Personal", 72, "exam", "almost here?", "outside")
        book.add("Work", 71, "exam", "free today?", "after lunch")
        assertTrue(FileCipher.isEncrypted(file.readBytes()))
        assertFalse(file.readText().contains("after lunch"))
        val selected = LessonBook(ctx).read().filter { it.profile == "Personal" }
        val lines = book.export("Personal", selected).decodeToString().trim().lines().map { JSONObject(it) }
        assertEquals(3, lines.size)
        assertEquals(lines[0].getString("conversation"), lines[1].getString("conversation"))
        assertNotEquals(lines[0].getString("conversation"), lines[2].getString("conversation"))
        assertEquals("exam", lines[2].getString("split"))
        for (row in lines) {
            assertTrue(row.getBoolean("approved"))
            assertEquals(setOf("approved", "conversation", "split", "context", "reply"), row.keys().asSequence().toSet())
        }
        book.delete(selected.first().id)
        assertEquals(3, book.read().size)
        assertThrows(IllegalStateException::class.java) { book.export("Personal", selected) }
    }

    @Test fun deletedExampleIsLeftOutOfTheNextReviewedExport() {
        val book = LessonBook(ctx)
        book.add("Personal", 81, "train", "free tonight?", "maybe at eight")
        book.add("Personal", 81, "train", "bring snacks?", "already packed")
        book.add("Personal", 82, "exam", "running late?", "five more minutes")
        val revoked = book.read().single { it.reply == "already packed" }
        book.delete(revoked.id)
        // The owner reviews again after deleting: only what is still in the book can be exported.
        val reviewed = book.read().filter { it.profile == "Personal" }
        assertEquals(2, reviewed.size)
        val text = book.export("Personal", reviewed).decodeToString()
        assertFalse(text.contains("already packed"))
        assertFalse(text.contains("bring snacks"))
        assertTrue(text.contains("maybe at eight"))
        assertTrue(text.contains("five more minutes"))
        // A review taken before the delete can never be exported, so a queued run cannot carry the deleted example.
        assertThrows(IllegalStateException::class.java) { book.export("Personal", reviewed + revoked) }
    }

    @Test fun invalidLessonsAndOverlappingHoldoutsAreRejected() {
        val book = LessonBook(ctx)
        fun add(thread: Long, prompt: String, reply: String) = book.add("P", thread, "exam", prompt, reply)
        book.add("P", 1, "train", "any plans?", "just chilling")
        assertThrows(IllegalArgumentException::class.java) { add(1, "anything new?", "nothing") }
        assertThrows(IllegalArgumentException::class.java) { add(2, "  ANY  plans?", "nothing") }
        assertThrows(IllegalArgumentException::class.java) { add(2, "hi", "Just CHILLING") }
        assertThrows(IllegalArgumentException::class.java) { add(2, "your pin?", "hi") }
        assertThrows(IllegalArgumentException::class.java) { add(2, "hi", "otp 123456") }
        assertEquals(1, book.read().size)
    }

    @Test fun unreadableDataIsNeverReplaced() {
        val book = LessonBook(ctx)
        file.writeText("[]")
        assertThrows(IllegalArgumentException::class.java) { book.add("P", 1, "train", "hi", "hey") }
        assertEquals("[]", file.readText())
    }
}
