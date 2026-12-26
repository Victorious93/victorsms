package com.victorious.sms.assist

import com.victorious.comms.Author
import com.victorious.sms.sms.SmsMessage
import com.victorious.sms.sms.SmsSubmissionState

/** The SMS provider also marks drafts, failed and queued rows as non-inbox. */
internal object ReplyHistory {
    fun candidate(row: SmsMessage): Boolean {
        if (!row.outgoing || row.body.isBlank()) return false
        val receipt = row.receipt ?: return row.providerSent
        return receipt.author == Author.OWNER && receipt.state() == SmsSubmissionState.SENT
    }

    /**
     * No address, contact label, target row, later row or ambiguous timestamp in the replay. Earlier texts pass through
     * DraftFilter first: codes, credentials and payment details are left out and numbers and addresses are masked.
     */
    fun replay(rows: List<SmsMessage>, target: SmsMessage, persona: String): List<ChatMsg>? {
        if (!candidate(target) || target !in rows) return null
        val context = rows.asSequence()
            .filter { it.dateMs < target.dateMs && it.id != target.id && it.body.isNotBlank() }
            .filter { !it.outgoing || candidate(it) }
            .sortedBy { it.dateMs }.toList().takeLast(6)
            .map { it.outgoing to it.body.take(2000) }
            .let { com.victorious.comms.DraftFilter.filter(it) }
            .takeUnless { it.nothingLeft }?.lines ?: return null
        if (context.isEmpty()) return null
        val prompt = Drafter.prompt(Drafter.personaForPc(persona.takeLast(24_000)).text ?: "", "Other", context)
        // Conservative holdout. Repeated short replies can also trigger this guard.
        val answer = target.body.trim()
        if (persona.takeLast(24_000).contains(answer, ignoreCase = true) ||
            context.any { it.second.contains(answer, ignoreCase = true) }) return null
        return prompt
    }
}
