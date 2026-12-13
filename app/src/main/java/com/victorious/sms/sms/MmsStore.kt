package com.victorious.sms.sms

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.Telephony

/**
 * Writes MMS into the system provider (Telephony.Mms + parts + addresses) so they show in every SMS app.
 * Only the default SMS app may write here; the provider refuses anyone else. Never logs numbers or content.
 */
object MmsStore {
    private const val PDU_FROM = 137; private const val PDU_TO = 151; private const val UTF8 = 106
    private const val TYPE_SEND_REQ = 128; private const val TYPE_RETRIEVE_CONF = 132
    private const val MULTIPART_MIXED = "application/vnd.wap.multipart.mixed"
    /** The provider replaces this token with the phone's own number. */
    private const val SELF_ADDRESS = "insert-address-token"

    /** One part of an MMS we sent: exactly what [MmsSendPdu] encoded. */
    data class OutgoingPart(val contentType: String, val name: String, val data: ByteArray) {
        val isText get() = contentType == "text/plain"
        override fun equals(other: Any?) = other is OutgoingPart && contentType == other.contentType && name == other.name && data.contentEquals(other.data)
        override fun hashCode() = (contentType.hashCode() * 31 + name.hashCode()) * 31 + data.contentHashCode()
    }

    fun insertInbox(
        ctx: Context, m: MmsMessage, nowMs: Long = System.currentTimeMillis(), read: Boolean = false, subscriptionId: Int? = null,
    ): Long? {
        val v = ContentValues().apply {
            put(Telephony.Mms.MESSAGE_BOX, Telephony.Mms.MESSAGE_BOX_INBOX)
            put(Telephony.Mms.MESSAGE_TYPE, TYPE_RETRIEVE_CONF)
            put(Telephony.Mms.MMS_VERSION, 0x12)
            put(Telephony.Mms.DATE, m.dateSec ?: (nowMs / 1000))
            put(Telephony.Mms.DATE_SENT, m.dateSec ?: 0L)
            put(Telephony.Mms.READ, if (read) 1 else 0); put(Telephony.Mms.SEEN, if (read) 1 else 0)
            put(Telephony.Mms.CONTENT_TYPE, m.contentType)
            m.subject?.let { put(Telephony.Mms.SUBJECT, it); put(Telephony.Mms.SUBJECT_CHARSET, UTF8) }
            m.messageId?.let { put(Telephony.Mms.MESSAGE_ID, it) }
            subscriptionId?.let { put(Telephony.Mms.SUBSCRIPTION_ID, it) }
            m.transactionId?.let { put(Telephony.Mms.TRANSACTION_ID, it) }
            m.from?.let { from -> threadId(ctx, setOf(from) + m.to.toSet())?.let { put(Telephony.Mms.THREAD_ID, it) } }
        }
        val parts = m.parts.map { p ->
            ContentValues().apply {
                put(Telephony.Mms.Part.CONTENT_TYPE, p.contentType)
                p.name?.let { put(Telephony.Mms.Part.NAME, it); put(Telephony.Mms.Part.FILENAME, it) }
                p.contentLocation?.let { put(Telephony.Mms.Part.CONTENT_LOCATION, it) }
                p.contentId?.let { put(Telephony.Mms.Part.CONTENT_ID, it) }
                p.charset?.let { put(Telephony.Mms.Part.CHARSET, it) }
                p.text()?.let { put(Telephony.Mms.Part.TEXT, it) }
                if (p.contentType == "application/smil") put(Telephony.Mms.Part.TEXT, String(p.data, charsetFor(p.charset)))
            } to (if (!p.isText && p.contentType != "application/smil") p.data else null)
        }
        val addresses = listOfNotNull(m.from?.let { it to PDU_FROM }) + m.to.map { it to PDU_TO }
        return write(ctx, Telephony.Mms.Inbox.CONTENT_URI, v, parts, addresses)
    }

    /**
     * Records an MMS this app is about to hand to Android, in the outbox, with the SIM that sends it. Android only saves sent MMS
     * itself for apps that are *not* the default SMS app, so this runs only while VictorSMS holds that role. If a row with the same
     * transaction id already exists (the system or an earlier attempt saved it), that row is reused instead of inserting a second one.
     */
    fun insertOutgoing(
        ctx: Context, transactionId: String, address: String, subscriptionId: Int, parts: List<OutgoingPart>,
        nowMs: Long = System.currentTimeMillis(),
    ): Long? {
        if (Telephony.Sms.getDefaultSmsPackage(ctx) != ctx.packageName) return null
        existingByTransaction(ctx, transactionId)?.let { return it }
        val v = ContentValues().apply {
            put(Telephony.Mms.MESSAGE_BOX, Telephony.Mms.MESSAGE_BOX_OUTBOX)
            put(Telephony.Mms.MESSAGE_TYPE, TYPE_SEND_REQ)
            put(Telephony.Mms.MMS_VERSION, 0x12)
            put(Telephony.Mms.DATE, nowMs / 1000)
            put(Telephony.Mms.READ, 1); put(Telephony.Mms.SEEN, 1)
            put(Telephony.Mms.CONTENT_TYPE, MULTIPART_MIXED)
            put(Telephony.Mms.TRANSACTION_ID, transactionId)
            put(Telephony.Mms.SUBSCRIPTION_ID, subscriptionId)
            threadId(ctx, setOf(address))?.let { put(Telephony.Mms.THREAD_ID, it) }
        }
        val rows = parts.map { p ->
            ContentValues().apply {
                put(Telephony.Mms.Part.CONTENT_TYPE, p.contentType)
                put(Telephony.Mms.Part.NAME, p.name); put(Telephony.Mms.Part.FILENAME, p.name)
                put(Telephony.Mms.Part.CONTENT_LOCATION, p.name)
                if (p.isText) { put(Telephony.Mms.Part.CHARSET, UTF8); put(Telephony.Mms.Part.TEXT, String(p.data, Charsets.UTF_8)) }
            } to (if (p.isText) null else p.data)
        }
        return write(ctx, Telephony.Mms.Outbox.CONTENT_URI, v, rows, listOf(SELF_ADDRESS to PDU_FROM, address to PDU_TO))
    }

    /** Moves an outbox row to Sent or Failed once Android reports the result. Only an outbox row changes, so this runs at most once. */
    fun finishOutgoing(ctx: Context, id: Long, success: Boolean): Boolean = runCatching {
        if (id <= 0 || Telephony.Sms.getDefaultSmsPackage(ctx) != ctx.packageName) return false
        ctx.contentResolver.update(ContentUris.withAppendedId(Telephony.Mms.CONTENT_URI, id), ContentValues().apply {
            put(Telephony.Mms.MESSAGE_BOX, if (success) Telephony.Mms.MESSAGE_BOX_SENT else Telephony.Mms.MESSAGE_BOX_FAILED)
        }, "${Telephony.Mms.MESSAGE_BOX}=?", arrayOf(Telephony.Mms.MESSAGE_BOX_OUTBOX.toString())) == 1
    }.getOrDefault(false)

    private fun existingByTransaction(ctx: Context, transactionId: String): Long? = runCatching {
        ctx.contentResolver.query(Telephony.Mms.CONTENT_URI, arrayOf(Telephony.Mms._ID), "${Telephony.Mms.TRANSACTION_ID}=?",
            arrayOf(transactionId), null)?.use { if (it.moveToFirst()) it.getLong(0) else null }
    }.getOrNull()

    private fun threadId(ctx: Context, recipients: Set<String>): Long? =
        runCatching { Telephony.Threads.getOrCreateThreadId(ctx, recipients) }.getOrNull()?.takeIf { it > 0 }

    private fun write(
        ctx: Context, box: Uri, message: ContentValues, parts: List<Pair<ContentValues, ByteArray?>>, addresses: List<Pair<String, Int>>,
    ): Long? {
        val cr = ctx.contentResolver
        val msgUri = runCatching { cr.insert(box, message) }.getOrNull() ?: return null
        val id = msgUri.lastPathSegment?.toLongOrNull()
        if (id == null || id <= 0) {
            runCatching { cr.delete(msgUri, null, null) }
            return null
        }
        // The telephony provider does not expose a transaction spanning message, parts and addresses.
        // Treat any failed write as an incomplete insert and remove it best-effort.
        return try {
            val partUri = Uri.parse("content://mms/$id/part")
            parts.forEachIndexed { i, (pv, data) ->
                pv.put(Telephony.Mms.Part.MSG_ID, id); pv.put(Telephony.Mms.Part.SEQ, i)
                val u = checkNotNull(cr.insert(partUri, pv)) { "MMS part insert failed" }
                if (data != null) {
                    val output = checkNotNull(cr.openOutputStream(u)) { "MMS part stream unavailable" }
                    output.use { it.write(data) }
                }
            }
            val addrUri = Uri.parse("content://mms/$id/addr")
            addresses.forEach { (a, type) ->
                checkNotNull(cr.insert(addrUri, ContentValues().apply {
                    put(Telephony.Mms.Addr.ADDRESS, a); put(Telephony.Mms.Addr.TYPE, type); put(Telephony.Mms.Addr.CHARSET, UTF8)
                })) { "MMS address insert failed" }
            }
            id
        } catch (_: Exception) {
            runCatching { cr.delete(msgUri, null, null) }
            null
        }
    }
}
