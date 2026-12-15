package com.victorious.sms.sms

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * One carrier MMS download that VictorSMS started. The carrier link stays on this phone only: it is kept in app-private,
 * no-backup storage, never shown, logged, exported or put in a notice. Nothing here holds the sender or any content.
 */
internal data class MmsPendingDownload(
    /** The current download id (32 hex characters), which keys the carrier callback. */
    val id: String,
    val transactionId: String,
    val contentLocation: String,
    val subscriptionId: Int?,
    /** When the push for this message first arrived. */
    val firstSeen: Long,
    /** When the latest download attempt started. */
    val startedAt: Long,
    val attempts: Int,
    /** Why the latest attempt failed, or null while it is still running. */
    val failure: MmsDownloadFailure?,
) {
    /** A download whose callback has not arrived after [MmsPendingDownloads.NO_ANSWER_MS] is shown as failed too. */
    fun noAnswer(now: Long) = failure == null && now - startedAt > MmsPendingDownloads.NO_ANSWER_MS
}

/**
 * Remembers MMS downloads until they succeed, so a failed one can be tried again by the owner (provider audit gap 1).
 * Nothing is retried automatically: the owner taps "Try again". Only failures a new download can fix are kept
 * ([MmsDownloadFailure.CARRIER_ERROR], [MmsDownloadFailure.NOTHING_RECEIVED]); an entry is dropped after [KEEP_MS] because
 * carriers delete undelivered MMS, and at most [MAX_ENTRIES] are kept.
 */
internal class MmsPendingDownloads(
    private val file: File,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** Records that a download with [downloadId] is starting. A retry of the same message keeps its first-seen time. */
    fun begin(notification: MmsNotification, subscriptionId: Int?, downloadId: String): MmsPendingDownload = synchronized(lock) {
        require(MmsDownloader.validDownloadId(downloadId))
        val entries = read()
        val earlier = entries.firstOrNull { it.transactionId == notification.transactionId && it.contentLocation == notification.contentLocation }
        entries.removeAll { it.id == downloadId || it === earlier }
        val time = now()
        val entry = MmsPendingDownload(
            id = downloadId, transactionId = notification.transactionId, contentLocation = notification.contentLocation,
            subscriptionId = subscriptionId ?: earlier?.subscriptionId, firstSeen = earlier?.firstSeen ?: time, startedAt = time,
            attempts = (earlier?.attempts ?: 0) + 1, failure = null,
        )
        entries += entry
        write(entries)
        entry
    }

    /** The download produced a PDU that was stored, blocked or kept as a recovery copy: nothing is left to retry. */
    fun succeeded(downloadId: String) = synchronized(lock) {
        val entries = read()
        if (entries.removeAll { it.id == downloadId }) write(entries)
    }

    /** Marks the attempt failed. Failures a new download cannot fix (too large, not saved) drop the entry instead. */
    fun failed(downloadId: String, failure: MmsDownloadFailure) = synchronized(lock) {
        val entries = read()
        val i = entries.indexOfFirst { it.id == downloadId }
        if (i < 0) return@synchronized
        if (retryable(failure)) entries[i] = entries[i].copy(failure = failure) else entries.removeAt(i)
        write(entries)
    }

    /** The owner dismissed it. */
    fun remove(downloadId: String) = succeeded(downloadId)

    fun get(downloadId: String): MmsPendingDownload? = synchronized(lock) { read().firstOrNull { it.id == downloadId } }

    /** Failed (or unanswered) downloads the owner can try again, newest first. */
    fun failedDownloads(): List<MmsPendingDownload> = synchronized(lock) {
        val t = now()
        read().filter { it.failure != null || it.noAnswer(t) }.sortedByDescending { it.firstSeen }
    }

    private fun read(): MutableList<MmsPendingDownload> {
        val text = runCatching { if (file.isFile) file.readText() else "" }.getOrDefault("")
        val oldest = now() - KEEP_MS
        val array = runCatching { JSONArray(text.ifBlank { "[]" }) }.getOrDefault(JSONArray())
        return (0 until array.length()).mapNotNull { runCatching { decode(array.getJSONObject(it)) }.getOrNull() }
            .filter { it.firstSeen >= oldest }.toMutableList()
    }

    private fun write(entries: List<MmsPendingDownload>) {
        val kept = entries.sortedByDescending { it.firstSeen }.take(MAX_ENTRIES)
        val array = JSONArray().apply { kept.forEach { put(encode(it)) } }
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(array.toString())
        if (!tmp.renameTo(file)) { file.writeText(array.toString()); tmp.delete() }
    }

    private fun encode(e: MmsPendingDownload) = JSONObject()
        .put("id", e.id).put("tid", e.transactionId).put("loc", e.contentLocation)
        .put("sub", e.subscriptionId ?: JSONObject.NULL).put("first", e.firstSeen).put("started", e.startedAt)
        .put("attempts", e.attempts).put("failure", e.failure?.name ?: JSONObject.NULL)

    private fun decode(j: JSONObject): MmsPendingDownload? {
        val id = j.getString("id").takeIf(MmsDownloader::validDownloadId) ?: return null
        val loc = j.getString("loc").takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: return null
        return MmsPendingDownload(
            id = id, transactionId = j.getString("tid"), contentLocation = loc,
            subscriptionId = if (j.isNull("sub")) null else j.getInt("sub"),
            firstSeen = j.getLong("first"), startedAt = j.getLong("started"), attempts = j.getInt("attempts"),
            failure = if (j.isNull("failure")) null else runCatching { MmsDownloadFailure.valueOf(j.getString("failure")) }.getOrNull(),
        )
    }

    companion object {
        const val KEEP_MS = 7L * 24 * 60 * 60 * 1000
        const val NO_ANSWER_MS = 30L * 60 * 1000
        const val MAX_ENTRIES = 20
        private val lock = Any()

        fun retryable(failure: MmsDownloadFailure) =
            failure == MmsDownloadFailure.CARRIER_ERROR || failure == MmsDownloadFailure.NOTHING_RECEIVED

        /** App-private and outside backup (`noBackupFilesDir`), like the archive. */
        fun of(context: Context) = MmsPendingDownloads(File(context.noBackupFilesDir, "mms-pending-downloads.json"))
    }
}
