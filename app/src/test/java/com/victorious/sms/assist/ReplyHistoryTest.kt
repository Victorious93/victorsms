package com.victorious.sms.assist

import com.victorious.sms.sms.SmsMessage
import org.junit.Assert.*
import org.junit.Test

class ReplyHistoryTest {
    private fun row(id: Long, text: String, mine: Boolean = false, sent: Boolean = false) =
        SmsMessage(id, "private-number", text, id, mine, providerSent = sent)

    private val target = row(20, "private reply", true, true)

    @Test fun outgoingFlagAloneIsInsufficient() {
        assertFalse(ReplyHistory.candidate(row(1, "incoming")))
        assertFalse(ReplyHistory.candidate(row(2, "draft", true)))
        assertFalse(ReplyHistory.candidate(row(3, "  ", true, true)))
        assertTrue(ReplyHistory.candidate(target))
    }

    @Test fun replayExcludesAnswerMetadataFutureAndAmbiguousMessages() {
        val rows = (1L..10L).map { row(it, "earlier-$it!") } + listOf(
            row(11, "pending", true), target, row(21, "future"),
            row(22, "same-time").copy(dateMs = target.dateMs)
        )
        val prompt = checkNotNull(ReplyHistory.replay(rows.reversed(), target, "casual"))
        assertTrue(prompt.first().content.contains("casual"))
        val text = prompt.last().content
        for (blocked in listOf("private-number", "private reply", "pending", "future", "same-time", "earlier-4!")) {
            assertFalse(text.contains(blocked))
        }
        assertTrue(text.indexOf("earlier-5!") >= 0)
        assertTrue(text.indexOf("earlier-10!") > text.indexOf("earlier-5!"))
    }

    @Test fun replayNeedsPresentTargetAndUnseenAnswer() {
        val rows = listOf(row(1, "hi"), target)
        assertNull(ReplyHistory.replay(rows, target, "PRIVATE REPLY"))
        assertNull(ReplyHistory.replay(rows.dropLast(1), target, ""))
        assertNull(ReplyHistory.replay(listOf(target), target, ""))
        assertNull(ReplyHistory.replay(listOf(row(2, "private reply"), target), target, ""))
    }
}
