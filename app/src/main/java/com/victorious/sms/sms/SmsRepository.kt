package com.victorious.sms.sms

import android.Manifest
import android.app.role.RoleManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Telephony
import com.victorious.comms.Author
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.util.UUID

data class SmsThread(val threadId: Long, val address: String, val snippet: String, val dateMs: Long, val unread: Boolean = false)
data class SmsMessage(
    val id: Long, val address: String, val body: String, val dateMs: Long, val outgoing: Boolean,
    val receipt: SmsSendReceipt? = null,
    val unread: Boolean = false,
    val providerSent: Boolean = false,
)

internal data class SmsInboxEntry(
    val id: Long, val threadId: Long, val address: String, val dateMs: Long, val unread: Boolean, val mms: Boolean = false,
    /** The text, for alerts that show it (opt-in, roadmap 8c). Empty for MMS. */
    val body: String = "",
)

/** Reads SMS threads from the Telephony provider and sends via SmsManager (user-initiated only). */
class SmsRepository(private val context: Context) {
    private companion object { const val MMS_FROM = 137 }


    fun isDefaultSmsApp(): Boolean = Telephony.Sms.getDefaultSmsPackage(context) == context.packageName

    fun canRead(): Boolean = context.checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    /** Intent that asks the user to make VictorSMS the default SMS app. */
    fun requestDefaultRoleIntent(): Intent? =
        if (Build.VERSION.SDK_INT >= 29) {
            val rm = context.getSystemService(RoleManager::class.java)
            if (rm.isRoleAvailable(RoleManager.ROLE_SMS) && !rm.isRoleHeld(RoleManager.ROLE_SMS))
                rm.createRequestRoleIntent(RoleManager.ROLE_SMS) else null
        } else {
            @Suppress("DEPRECATION")
            Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT)
                .putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, context.packageName)
        }

    /** Latest message per thread, newest first (scans up to [limit] rows). */
    fun threads(limit: Int = 2000): List<SmsThread> {
        if (!canRead()) return emptyList()
        val seen = LinkedHashMap<Long, SmsThread>()
        context.contentResolver.query(
            Telephony.Sms.CONTENT_URI,
            arrayOf(Telephony.Sms.THREAD_ID, Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE, Telephony.Sms.READ, Telephony.Sms.TYPE),
            null, null, "${Telephony.Sms.DATE} DESC, ${Telephony.Sms._ID} DESC",
        )?.use { c ->
            var n = 0
            while (c.moveToNext() && n++ < limit) {
                val tid = c.getLong(0)
                val unread = c.getInt(4) == 0 && c.getInt(5) == Telephony.Sms.MESSAGE_TYPE_INBOX
                val latest = seen[tid]
                if (latest == null) {
                    seen[tid] = SmsThread(tid, c.getString(1).orEmpty(), c.getString(2).orEmpty(), c.getLong(3), unread)
                } else if (unread && !latest.unread) {
                    seen[tid] = latest.copy(unread = true)
                }
            }
        }
        return seen.values.toList()
    }

    fun observeThreads(): Flow<List<SmsThread>> =
        smsChanges().map { runCatching { threads() }.getOrDefault(emptyList()) }.flowOn(Dispatchers.IO)

    fun messages(threadId: Long): List<SmsMessage> {
        if (!canRead()) return emptyList()
        val out = mutableListOf<SmsMessage>()
        context.contentResolver.query(
            Telephony.Sms.CONTENT_URI,
            arrayOf(Telephony.Sms._ID, Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE, Telephony.Sms.TYPE, Telephony.Sms.READ),
            "${Telephony.Sms.THREAD_ID} = ?", arrayOf(threadId.toString()), "${Telephony.Sms.DATE} ASC, ${Telephony.Sms._ID} ASC",
        )?.use { c ->
            while (c.moveToNext()) {
                val incoming = c.getInt(4) == Telephony.Sms.MESSAGE_TYPE_INBOX
                out += SmsMessage(c.getLong(0), c.getString(1).orEmpty(), c.getString(2).orEmpty(), c.getLong(3),
                    outgoing = !incoming, unread = incoming && c.getInt(5) == 0,
                    providerSent = c.getInt(4) == Telephony.Sms.MESSAGE_TYPE_SENT)
            }
        }
        return out
    }

    internal fun inboxEntry(id: Long): SmsInboxEntry? {
        if (id <= 0 || !isDefaultSmsApp() || !canRead()) return null
        return context.contentResolver.query(
            Telephony.Sms.Inbox.CONTENT_URI,
            arrayOf(Telephony.Sms._ID, Telephony.Sms.THREAD_ID, Telephony.Sms.ADDRESS, Telephony.Sms.DATE, Telephony.Sms.READ, Telephony.Sms.BODY),
            "${Telephony.Sms._ID} = ?", arrayOf(id.toString()), null,
        )?.use { c ->
            if (c.moveToFirst()) SmsInboxEntry(c.getLong(0), c.getLong(1), c.getString(2).orEmpty(), c.getLong(3), c.getInt(4) == 0,
                body = c.getString(5).orEmpty())
            else null
        }
    }

    /** Returns true when the thread has no unread SMS left. A newer inbox row keeps its unread state. */
    internal fun markReadThrough(threadId: Long, id: Long): Boolean {
        if (threadId <= 0 || id <= 0 || !isDefaultSmsApp() || !canRead()) return false
        val unreadInThread = "${Telephony.Sms.THREAD_ID} = ? AND ${Telephony.Sms.READ} = 0" +
            " AND ${Telephony.Sms.TYPE} = ${Telephony.Sms.MESSAGE_TYPE_INBOX}"
        context.contentResolver.update(
            Telephony.Sms.Inbox.CONTENT_URI,
            ContentValues().apply {
                put(Telephony.Sms.READ, 1)
                put(Telephony.Sms.SEEN, 1)
            },
            "$unreadInThread AND ${Telephony.Sms._ID} <= ?", arrayOf(threadId.toString(), id.toString()),
        )
        return context.contentResolver.query(
            Telephony.Sms.Inbox.CONTENT_URI, arrayOf(Telephony.Sms._ID), unreadInThread, arrayOf(threadId.toString()), null,
        )?.use { !it.moveToFirst() } == true
    }

    /** A received MMS row. Its date is in seconds in the provider; the sender comes from the address table (type From). */
    internal fun mmsInboxEntry(id: Long): SmsInboxEntry? {
        if (id <= 0 || !isDefaultSmsApp() || !canRead()) return null
        val row = runCatching {
            context.contentResolver.query(
                Telephony.Mms.Inbox.CONTENT_URI,
                arrayOf(Telephony.Mms._ID, Telephony.Mms.THREAD_ID, Telephony.Mms.DATE, Telephony.Mms.READ),
                "${Telephony.Mms._ID} = ?", arrayOf(id.toString()), null,
            )?.use { c -> if (c.moveToFirst()) arrayOf(c.getLong(0), c.getLong(1), c.getLong(2), c.getLong(3)) else null }
        }.getOrNull() ?: return null
        val from = runCatching {
            context.contentResolver.query(
                android.net.Uri.parse("content://mms/$id/addr"), arrayOf(Telephony.Mms.Addr.ADDRESS),
                "${Telephony.Mms.Addr.TYPE} = ?", arrayOf(MMS_FROM.toString()), null,
            )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull().orEmpty()
        return SmsInboxEntry(row[0], row[1], from, row[2] * 1000, row[3] == 0L, mms = true)
    }

    /** Marks this thread's received MMS up to [id] read. Newer MMS keep their unread state. */
    internal fun markMmsReadThrough(threadId: Long, id: Long) {
        if (threadId <= 0 || id <= 0 || !isDefaultSmsApp() || !canRead()) return
        context.contentResolver.update(
            Telephony.Mms.Inbox.CONTENT_URI,
            ContentValues().apply {
                put(Telephony.Mms.READ, 1)
                put(Telephony.Mms.SEEN, 1)
            },
            "${Telephony.Mms.THREAD_ID} = ? AND ${Telephony.Mms.READ} = 0 AND ${Telephony.Mms._ID} <= ?",
            arrayOf(threadId.toString(), id.toString()),
        )
    }

    /** True when the thread still has an unread received SMS. */
    internal fun hasUnreadSms(threadId: Long): Boolean = runCatching {
        context.contentResolver.query(
            Telephony.Sms.Inbox.CONTENT_URI, arrayOf(Telephony.Sms._ID),
            "${Telephony.Sms.THREAD_ID} = ? AND ${Telephony.Sms.READ} = 0 AND ${Telephony.Sms.TYPE} = ${Telephony.Sms.MESSAGE_TYPE_INBOX}",
            arrayOf(threadId.toString()), null,
        )?.use { it.moveToFirst() } == true
    }.getOrDefault(false)

    /** True when the thread still has an unread received MMS. A provider without MMS counts as none. */
    internal fun hasUnreadMms(threadId: Long): Boolean = runCatching {
        context.contentResolver.query(
            Telephony.Mms.Inbox.CONTENT_URI, arrayOf(Telephony.Mms._ID),
            "${Telephony.Mms.THREAD_ID} = ? AND ${Telephony.Mms.READ} = 0", arrayOf(threadId.toString()), null,
        )?.use { it.moveToFirst() } == true
    }.getOrDefault(false)

    /** Refreshes a conversation when Android's inbox or a tracked carrier send changes. */
    fun observeMessages(threadId: Long, address: String): Flow<List<SmsMessage>> =
        smsChanges().combine(CarrierSms.revisions) { _, _ -> conversationMessages(threadId, address) }.flowOn(Dispatchers.IO)

    /** MMS for one conversation, refreshed when the system MMS store or a tracked MMS send changes. */
    internal fun observeMms(threadId: Long): Flow<List<MmsThreadItem>> = callbackFlow {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { trySend(Unit) }
        }
        val registered = runCatching { context.contentResolver.registerContentObserver(Telephony.Mms.CONTENT_URI, true, observer) }.isSuccess
        trySend(Unit)
        awaitClose { if (registered) context.contentResolver.unregisterContentObserver(observer) }
    }.conflate().map { runCatching { MmsThreadReader(context).read(threadId) }.getOrDefault(emptyList()) }.flowOn(Dispatchers.IO)

    private fun smsChanges(): Flow<Unit> = callbackFlow {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { trySend(Unit) }
        }
        val registered = runCatching {
            context.contentResolver.registerContentObserver(Telephony.Sms.CONTENT_URI, true, observer)
        }.isSuccess
        trySend(Unit)
        awaitClose { if (registered) context.contentResolver.unregisterContentObserver(observer) }
    }.conflate()

    private fun conversationMessages(threadId: Long, address: String): List<SmsMessage> {
        if (address.isBlank()) return emptyList()
        val resolvedThread = if (threadId >= 0) threadId else findThread(address)
        val messages = resolvedThread?.let { runCatching { messages(it) }.getOrDefault(emptyList()) }.orEmpty()
        val tracked = runCatching { CarrierSms.recent(context, address) }.getOrDefault(emptyList())
        val matches = tracked.mapNotNull { receipt -> receipt.providerId?.let { it to receipt } }.toMap()
        val result = messages.map { m ->
            val receipt = matches[m.id]?.takeIf { m.outgoing && m.dateMs == it.createdAt && m.body == it.body }
            m.copy(receipt = receipt)
        }
        val localOnly = tracked.filter { receipt ->
            receipt.providerId == null && messages.none { m ->
                m.outgoing && m.body == receipt.body && m.dateMs in receipt.createdAt..(receipt.createdAt + 15_000)
            }
        }.map { SmsMessage(-it.id, it.address, it.body, it.createdAt, true, it) }
        return (result + localOnly).sortedBy { it.dateMs }
    }

    private fun findThread(address: String): Long? {
        if (!canRead()) return null
        return runCatching {
            val addr = Telephony.Sms.ADDRESS
            context.contentResolver.query(
                Telephony.Sms.CONTENT_URI, arrayOf(Telephony.Sms.THREAD_ID), "$addr=? OR $addr=?",
                arrayOf(address, CarrierSms.normalize(address)), "${Telephony.Sms.DATE} DESC",
            )?.use { if (it.moveToFirst()) it.getLong(0) else null }
        }.getOrNull()
    }

    fun send(
        address: String, body: String, author: Author, requestedSim: Int? = null,
        requestKey: String = UUID.randomUUID().toString(),
    ): SmsSubmission = CarrierSms.submit(context, address, body, author, requestedSim, requestKey)
}
