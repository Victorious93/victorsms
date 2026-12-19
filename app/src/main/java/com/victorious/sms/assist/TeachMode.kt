package com.victorious.sms.assist

import android.content.Context
import com.victorious.comms.Author
import com.victorious.sms.atrest.AtRest
import com.victorious.sms.sms.SmsMessage
import com.victorious.sms.sms.SmsSendReceipt
import com.victorious.sms.sms.SmsSubmissionState
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** One foreground thread. Only receipt IDs survive the send, never another copy of the inbox. */
internal data class TeachMode(
    val takeover: Boolean = false,
    val session: UUID? = null,
    val pending: List<Long> = emptyList(),
) {
    fun learning(enabled: Boolean) = copy(session = if (enabled) UUID.randomUUID() else null, pending = emptyList())

    fun submitted(started: UUID?, receipt: SmsSendReceipt, manual: Boolean): TeachMode {
        if (session == null || started != session || !manual || receipt.author != Author.OWNER) return this
        return copy(pending = (pending + receipt.id).distinct().takeLast(100))
    }

    fun candidates(rows: List<SmsMessage>): List<SmsMessage> {
        if (session == null || pending.isEmpty()) return emptyList()
        return rows.asReversed().filter { row ->
            val receipt = row.receipt ?: return@filter false
            row.outgoing && receipt.id in pending && receipt.author == Author.OWNER &&
                receipt.state() == SmsSubmissionState.SENT && receipt.body == row.body && teachable(row.body)
        }.distinctBy { it.receipt!!.id }
    }

    fun dismiss(id: Long) = copy(pending = pending - id)
}

// A conservative screen, never a substitute for reviewing both fields.
private val sensitive = Regex(
    """(?i)\b(otp|pin|password|passcode|verification code|access code|api[ _-]?key|bearer)\b|\d{4,}|(?:\d[ .()\-]*){7}|@|https?://"""
)
internal fun teachable(text: String) = text.trim().length in 1..2000 && !sensitive.containsMatchIn(text)

internal data class Lesson(
    val id: String,
    val profile: String,
    val thread: Long,
    val group: String,
    val split: String,
    val context: String,
    val reply: String,
) {
    /** Only this allowlist can leave the app. Thread identifiers and profile names stay local. */
    fun export() = JSONObject().put("approved", true).put("conversation", group)
        .put("split", split).put("context", context).put("reply", reply)
}

internal class LessonBook(ctx: Context) {
    private val file = File(ctx.noBackupFilesDir, "sms-lessons.v1")
    private val app = ctx.applicationContext
    private val storage = AtRest.protectedFiles(app)
    private companion object {
        val lock = Any()
        const val PURPOSE = "sms-lessons.v1"
    }

    fun read(): List<Lesson> = synchronized(lock) {
        if (!file.exists()) return@synchronized emptyList()
        // No legacy plaintext format for this store.
        check(file.length() in 1..4_000_000)
        val bytes = checkNotNull(AtRest.files(app)).decrypt(file.readBytes(), PURPOSE)
        val array = JSONArray(bytes.toString(Charsets.UTF_8))
        List(array.length()) { index ->
            val row = array.getJSONObject(index)
            Lesson(row.getString("id"), row.getString("profile"), row.getLong("thread"),
                row.getString("conversation"), row.getString("split"), row.getString("context"), row.getString("reply"))
        }
    }

    private fun write(rows: List<Lesson>): List<Lesson> {
        val bytes = JSONArray().apply {
            rows.forEach { put(it.export().put("id", it.id).put("profile", it.profile).put("thread", it.thread)) }
        }.toString().toByteArray()
        require(bytes.size <= 3_900_000) { "Lesson book full. Export and remove some examples." }
        storage.writeBytes(file, PURPOSE, bytes)
        return rows
    }

    fun add(profile: String, thread: Long, split: String, context: String, reply: String): List<Lesson> = synchronized(lock) {
        val name = PersonaStore.validateName(profile)
        require(thread > 0 && split in setOf("train", "exam"))
        require(teachable(context) && teachable(reply)) { "Check length and remove sensitive details." }
        val rows = read()
        val same = rows.filter { it.profile == name }
        val prior = same.firstOrNull { it.thread == thread }
        require(prior == null || prior.split == split) { "Keep this conversation in its original set." }
        fun normalized(s: String) = s.trim().lowercase().replace(Regex("\\s+"), " ")
        val prompt = normalized(context)
        val answer = normalized(reply)
        require(same.none {
            val samePrompt = normalized(it.context) == prompt
            val sameAnswer = normalized(it.reply) == answer
            (samePrompt && sameAnswer) || (it.split != split && (samePrompt || sameAnswer))
        }) { "Repeated pair or overlap between training and exam." }
        write(rows + Lesson(UUID.randomUUID().toString(), name, thread,
            prior?.group ?: UUID.randomUUID().toString(), split, context.trim(), reply.trim()))
    }

    fun delete(id: String) = synchronized(lock) { write(read().filterNot { it.id == id }) }

    fun export(profile: String, reviewed: List<Lesson>): ByteArray = synchronized(lock) {
        val rows = read().filter { it.profile == profile }
        check(rows.isNotEmpty() && rows == reviewed)
        rows.joinToString("\n", postfix = "\n") { it.export().toString() }.toByteArray()
    }
}
