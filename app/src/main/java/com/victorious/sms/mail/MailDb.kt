package com.victorious.sms.mail

import android.content.ContentValues
import android.content.Context
import com.victorious.mail.*
import com.victorious.sms.archive.ArchiveRuntime
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * VictorSMS mail storage (app-private SQLite). Separate from the system SMS provider and the Matrix store, so upgrading an existing
 * inbox never touches them. Schema is versioned: upgrades only ever ADD; user data (accounts, cached mail, drafts, outbox, cursors) survives.
 * Attachment bytes live in files (SQLite cursor windows cap rows at ~2 MB); passwords/tokens are NOT here (see [MailSecrets]).
 * On a phone the database is SQLCipher-encrypted; [MailStore] opens it, migrates an older plaintext cache and handles key loss.
 */
class MailDb(private val context: Context) {
    private val opened: MailStore.Opened = MailStore.open(context)
    private val db: MailSql = opened.db

    /** How the mail cache is stored on disk (encrypted, not yet encrypted, locked, or test plaintext). */
    val status get() = opened.status

    internal val readableDatabase: MailSql get() = db
    internal val writableDatabase: MailSql get() = db

    @Synchronized fun close() = opened.close()

    companion object {
        const val VERSION = 2
        /** Default total cap for cached received attachments under files/mail/messages. */
        const val MESSAGE_CACHE_CAP_BYTES = 50L * 1024 * 1024

        internal fun createSchema(db: MailSql) {
            db.execSQL("CREATE TABLE accounts(id TEXT PRIMARY KEY, json TEXT NOT NULL)")
            db.execSQL("""CREATE TABLE messages(account_id TEXT, folder TEXT, uid INTEGER, thread_key TEXT, date_ms INTEGER, seen INTEGER, json TEXT NOT NULL, PRIMARY KEY(account_id, folder, uid))""")
            db.execSQL("CREATE INDEX messages_thread ON messages(account_id, thread_key)")
            db.execSQL("CREATE TABLE sync(account_id TEXT, folder TEXT, uidvalidity INTEGER, lastuid INTEGER, PRIMARY KEY(account_id, folder))")
            db.execSQL("CREATE TABLE outbox(draft_id TEXT PRIMARY KEY, account_id TEXT, state TEXT, detail TEXT, attempts INTEGER, updated_ms INTEGER, json TEXT NOT NULL)")
            db.execSQL("CREATE TABLE drafts(draft_id TEXT PRIMARY KEY, account_id TEXT, updated_ms INTEGER, json TEXT NOT NULL)")
        }

        internal fun upgradeSchema(db: MailSql, old: Int, new: Int) {
            // Additive migrations only; v1 is the first schema. v2: names of incoming attachments left out for size are kept in the message JSON
            // under "omitted" (no table change). Older rows have no such key and read as an empty list, so every existing row is kept as it is.
        }
    }

    private val attFiles = MailAttachmentFiles(context)
    private fun attDir(kind: String, id: String) = attFiles.dir(kind, id)

    // ---------------------------------------------------------------------------------------------- drafts (+ attachments as files)
    fun draftToJson(kind: String, d: Draft): JSONObject {
        val dir = attDir(kind, d.id).also { it.mkdirs() }
        val atts = JSONArray()
        d.attachments.forEachIndexed { i, a -> val f = File(dir, "$i.bin"); attFiles.write(f, a.bytes); atts.put(JSONObject().put("name", a.filename).put("mime", a.mime).put("file", f.name)) }
        fun addrs(l: List<Addr>) = JSONArray(l.map { JSONObject().put("a", it.address).put("n", it.name ?: JSONObject.NULL) })
        return JSONObject().put("id", d.id).put("account", d.accountId).put("to", addrs(d.to)).put("cc", addrs(d.cc)).put("bcc", addrs(d.bcc))
            .put("subject", d.subject).put("body", d.body).put("irt", d.inReplyTo ?: JSONObject.NULL).put("refs", JSONArray(d.references))
            .put("mid", d.messageId ?: JSONObject.NULL).put("atts", atts)
    }

    fun draftFromJson(kind: String, o: JSONObject): Draft {
        fun addrs(a: JSONArray) = (0 until a.length()).map { a.getJSONObject(it).let { x -> Addr(x.getString("a"), x.optString("n").takeIf { n -> n.isNotEmpty() && n != "null" }) } }
        val dir = attDir(kind, o.getString("id")); val ja = o.getJSONArray("atts")
        val atts = (0 until ja.length()).mapNotNull { i -> ja.getJSONObject(i).let { x -> File(dir, x.getString("file")).takeIf { it.exists() }?.let { f -> AttachmentData(x.getString("name"), x.getString("mime"), attFiles.read(f)) } ?: throw MailAttachmentUnreadableException(MailAttachmentFiles.MISSING) } }
        return Draft(o.getString("id"), o.getString("account"), addrs(o.getJSONArray("to")), addrs(o.getJSONArray("cc")), addrs(o.getJSONArray("bcc")), o.getString("subject"), o.getString("body"), atts,
            o.optString("irt").takeIf { it.isNotEmpty() && it != "null" }, o.getJSONArray("refs").let { r -> (0 until r.length()).map { r.getString(it) } }, o.optString("mid").takeIf { it.isNotEmpty() && it != "null" })
    }

    // ---------------------------------------------------------------------------------------------------------- outbox store (atomic writes)
    inner class SqlOutboxStore : OutboxStore {
        override fun put(item: OutboxItem) {
            val v = ContentValues().apply {
                put("draft_id", item.draft.id); put("account_id", item.draft.accountId); put("state", item.state.name); put("detail", item.detail); put("attempts", item.attempts)
                put("updated_ms", item.updatedMs); put("json", draftToJson("outbox", item.draft).toString())
            }
            writableDatabase.insertWithOnConflict("outbox", null, v, MAIL_CONFLICT_REPLACE)      // one atomic statement: no half-written state
            // Attachment files of a finished item are no longer needed. QUEUED, FAILED and UNCERTAIN items keep theirs (retry / inspect).
            runCatching {
                if (item.state == OutState.SENT || item.isDiscarded) attFiles.removeItem("outbox", item.draft.id)
                else attFiles.trimItem("outbox", item.draft.id, item.draft.attachments.size)
            }
        }
        override fun get(draftId: String): OutboxItem? = readableDatabase.query("outbox", null, "draft_id=?", arrayOf(draftId), null, null, null).use { if (it.moveToFirst()) row(it) else null }
        override fun all(): List<OutboxItem> = readableDatabase.query("outbox", null, null, null, null, null, "updated_ms ASC").use { c -> buildList { while (c.moveToNext()) add(row(c)) } }
        /**
         * Reads one row. An attachment that cannot be unlocked is never sent without it: a QUEUED item becomes FAILED with a plain
         * reason (the owner can discard it), and any other state is shown with that reason. Nothing is deleted.
         */
        private fun row(c: android.database.Cursor): OutboxItem = try {
            readRow(c)
        } catch (e: MailAttachmentUnreadableException) {
            val id = c.getString(c.getColumnIndexOrThrow("draft_id"))
            val state = OutState.valueOf(c.getString(c.getColumnIndexOrThrow("state")))
            val reason = e.message ?: "attachment cannot be unlocked"
            // A QUEUED item is changed to FAILED so it is never sent without its attachment. An UNCERTAIN item is shown as FAILED
            // (so "Send again anyway" is not offered) but stays stored as it was. Nothing is deleted.
            val stop = state == OutState.QUEUED
            if (stop) writableDatabase.execSQL("UPDATE outbox SET state=?, detail=? WHERE draft_id=? AND state=?", arrayOf<Any?>(OutState.FAILED.name, reason, id, OutState.QUEUED.name))
            val subj = runCatching { JSONObject(c.getString(c.getColumnIndexOrThrow("json"))).optString("subject") }.getOrDefault("")
            OutboxItem(Draft(id, c.getString(c.getColumnIndexOrThrow("account_id")), emptyList(), emptyList(), emptyList(), subj, "", emptyList(), null, emptyList(), null),
                if (stop || state == OutState.UNCERTAIN) OutState.FAILED else state, reason, c.getInt(c.getColumnIndexOrThrow("attempts")), c.getLong(c.getColumnIndexOrThrow("updated_ms")))
        }

        private fun readRow(c: android.database.Cursor) = OutboxItem(draftFromJson("outbox", JSONObject(c.getString(c.getColumnIndexOrThrow("json")))), OutState.valueOf(c.getString(c.getColumnIndexOrThrow("state"))),
            c.getString(c.getColumnIndexOrThrow("detail")), c.getInt(c.getColumnIndexOrThrow("attempts")), c.getLong(c.getColumnIndexOrThrow("updated_ms")))
    }

    fun saveDraft(d: Draft) {
        writableDatabase.insertWithOnConflict("drafts", null, ContentValues().apply { put("draft_id", d.id); put("account_id", d.accountId); put("updated_ms", System.currentTimeMillis()); put("json", draftToJson("drafts", d).toString()) }, MAIL_CONFLICT_REPLACE)
        // A re-save with fewer attachments leaves the higher-numbered files behind; remove them now that the row no longer names them.
        runCatching { attFiles.trimItem("drafts", d.id, d.attachments.size) }
    }
    fun drafts(): List<Draft> = readableDatabase.query("drafts", null, null, null, null, null, "updated_ms DESC").use { c -> buildList { while (c.moveToNext()) add(draftFromJson("drafts", JSONObject(c.getString(c.getColumnIndexOrThrow("json"))))) } }

    /** Why a saved draft cannot be opened right now (an attachment that cannot be unlocked), or null. Reads only. */
    fun draftProblem(id: String): String? = readableDatabase.query("drafts", arrayOf("json"), "draft_id=?", arrayOf(id), null, null, null).use { c ->
        if (!c.moveToFirst()) null else try { draftFromJson("drafts", JSONObject(c.getString(0))); null } catch (e: MailAttachmentUnreadableException) { e.message }
    }
    /** One saved draft for the Drafts list. [problem] is set when the draft or one of its attachments cannot be read right now. */
    data class DraftSummary(
        val id: String, val accountId: String, val to: List<String>, val subject: String, val snippet: String,
        val attachmentCount: Int, val updatedMs: Long, val problem: String?,
    )

    /** Saved drafts, newest first. Reads metadata only; an unreadable draft is still listed, with [DraftSummary.problem] set. */
    fun draftSummaries(): List<DraftSummary> = readableDatabase.query("drafts", arrayOf("draft_id", "account_id", "updated_ms", "json"), null, null, null, null, "updated_ms DESC").use { c ->
        buildList {
            while (c.moveToNext()) {
                val id = c.getString(0)
                val o = runCatching { JSONObject(c.getString(3)) }.getOrNull()
                fun addrs(k: String): List<String> = o?.optJSONArray(k)?.let { a -> (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.optString("a")?.takeIf { it.isNotBlank() } } }.orEmpty()
                val problem = try { draftFromJson("drafts", o ?: JSONObject()); null } catch (e: MailAttachmentUnreadableException) { e.message ?: "attachment cannot be read" } catch (e: Exception) { "draft cannot be read" }
                add(DraftSummary(
                    id, c.getString(1), addrs("to") + addrs("cc") + addrs("bcc"), o?.optString("subject").orEmpty(),
                    o?.optString("body").orEmpty().replace(Regex("\\s+"), " ").trim().take(120),
                    o?.optJSONArray("atts")?.length() ?: 0, c.getLong(2), problem,
                ))
            }
        }
    }

    /** A saved draft with its attachments, or null when there is no such draft. Throws [MailAttachmentUnreadableException] when an attachment cannot be read. */
    fun draft(id: String): Draft? = readableDatabase.query("drafts", arrayOf("json"), "draft_id=?", arrayOf(id), null, null, null).use { c ->
        if (c.moveToFirst()) draftFromJson("drafts", JSONObject(c.getString(0))) else null
    }

    /** Fields of a saved draft without its attachments (for showing a draft whose attachments cannot be read). */
    fun draftWithoutAttachments(id: String): Draft? = readableDatabase.query("drafts", arrayOf("json"), "draft_id=?", arrayOf(id), null, null, null).use { c ->
        if (!c.moveToFirst()) null else runCatching {
            val o = JSONObject(c.getString(0))
            draftFromJson("drafts", JSONObject(o.toString()).put("atts", org.json.JSONArray()))
        }.getOrNull()
    }

    fun draftCount(): Int = readableDatabase.query("drafts", arrayOf("COUNT(*)"), null, null, null, null, null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    fun deleteDraft(id: String) { writableDatabase.delete("drafts", "draft_id=?", arrayOf(id)); attFiles.removeItem("drafts", id) }

    /**
     * Startup sweep of attachment folders nothing references any more. Does nothing unless the mail database opened normally
     * (encrypted, or a plaintext one still waiting to be migrated, or the JVM test database): when it is locked or a temporary
     * in-memory fallback, its rows cannot be trusted, so no file is touched. Never touches quarantined files (they live in no_backup).
     * Returns the number of files removed, or -1 when skipped.
     */
    fun sweepOrphanAttachments(): Int {
        val p = status.protection
        if (p != ArchiveRuntime.Protection.ENCRYPTED && p != ArchiveRuntime.Protection.NOT_YET_ENCRYPTED && p != ArchiveRuntime.Protection.TEST_PLAINTEXT) return -1
        return try {
            val liveDrafts = HashSet<String>()
            readableDatabase.query("drafts", arrayOf("draft_id"), null, null, null, null, null).use { c -> while (c.moveToNext()) liveDrafts.add(attFiles.folderName(c.getString(0))) }
            val liveOutbox = HashSet<String>()
            readableDatabase.query("outbox", arrayOf("draft_id", "state", "detail"), null, null, null, null, null).use { c ->
                while (c.moveToNext()) {
                    val sent = c.getString(1) == OutState.SENT.name
                    val discarded = c.getString(1) == OutState.FAILED.name && c.getString(2) == OutboxItem.DISCARDED_DETAIL
                    if (!sent && !discarded) liveOutbox.add(attFiles.folderName(c.getString(0)))
                }
            }
            val liveMessages = HashSet<String>()
            readableDatabase.query("messages", arrayOf("account_id", "folder", "uid"), null, null, null, null, null).use { c ->
                while (c.moveToNext()) liveMessages.add(messageKey(c.getString(0), c.getString(1), c.getLong(2)))
            }
            val n = attFiles.sweep(liveDrafts, liveOutbox, liveMessages)
            runCatching { enforceMessageCacheCap() }
            n
        } catch (_: Exception) { -1 }
    }

    // ---------------------------------------------------------------------------------------------------------------------- accounts
    fun saveAccount(a: StoredAccount) { writableDatabase.insertWithOnConflict("accounts", null, ContentValues().apply { put("id", a.id); put("json", a.toJson().toString()) }, MAIL_CONFLICT_REPLACE) }
    fun accounts(): List<StoredAccount> = readableDatabase.query("accounts", null, null, null, null, null, "id").use { c -> buildList { while (c.moveToNext()) runCatching { add(StoredAccount.fromJson(JSONObject(c.getString(c.getColumnIndexOrThrow("json"))))) } } }
    fun deleteAccount(id: String) {
        val keys = ArrayList<String>()
        runCatching {
            readableDatabase.query("messages", arrayOf("account_id", "folder", "uid"), "account_id=?", arrayOf(id), null, null, null).use { c ->
                while (c.moveToNext()) keys.add(messageKey(c.getString(0), c.getString(1), c.getLong(2)))
            }
        }
        writableDatabase.delete("accounts", "id=?", arrayOf(id)); writableDatabase.delete("messages", "account_id=?", arrayOf(id)); writableDatabase.delete("sync", "account_id=?", arrayOf(id))
        keys.forEach { runCatching { attFiles.removeItem("messages", it) } }
    }

    // ------------------------------------------------------------------------------------------------------------ cached messages + cursors
    fun syncState(accountId: String, folder: String): SyncState? = readableDatabase.query("sync", null, "account_id=? AND folder=?", arrayOf(accountId, folder), null, null, null).use {
        if (it.moveToFirst()) SyncState(accountId, folder, it.getLong(it.getColumnIndexOrThrow("uidvalidity")), it.getLong(it.getColumnIndexOrThrow("lastuid"))) else null }

    /** Messages + cursor are written in ONE transaction: a crash never leaves a cursor ahead of its messages. */
    fun storeSync(state: SyncState, msgs: List<MailMessage>, resetFolder: Boolean) {
        val db = writableDatabase; db.beginTransaction()
        val dropped = ArrayList<String>()
        try {
            if (resetFolder) {
                db.query("messages", arrayOf("account_id", "folder", "uid"), "account_id=? AND folder=?", arrayOf(state.accountId, state.folder), null, null, null).use { c ->
                    while (c.moveToNext()) dropped.add(messageKey(c.getString(0), c.getString(1), c.getLong(2)))
                }
                db.delete("messages", "account_id=? AND folder=?", arrayOf(state.accountId, state.folder))
            }
            msgs.forEach { m -> db.insertWithOnConflict("messages", null, ContentValues().apply {
                put("account_id", m.accountId); put("folder", m.folder); put("uid", m.uid); put("thread_key", m.threadKey); put("date_ms", m.dateMs); put("seen", if (m.seen) 1 else 0); put("json", msgToJson(m).toString()) }, MAIL_CONFLICT_REPLACE) }
            db.insertWithOnConflict("sync", null, ContentValues().apply { put("account_id", state.accountId); put("folder", state.folder); put("uidvalidity", state.uidValidity); put("lastuid", state.lastUid) }, MAIL_CONFLICT_REPLACE)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        // Attachment files are written after the rows are committed. A failure only means the attachment is not cached.
        dropped.forEach { runCatching { attFiles.removeItem("messages", it) } }
        msgs.forEach { m -> runCatching { cacheAttachments(m) } }
        runCatching { enforceMessageCacheCap() }
    }

    /** Folder name for a cached message's attachments: a hash, so no account, folder or address appears in a path. */
    /** Total storage cap for cached received attachments under files/mail/messages. Tests may lower it. */
    @Volatile internal var messageCacheCapBytes: Long = MESSAGE_CACHE_CAP_BYTES

    private fun openedNormally(): Boolean {
        val p = status.protection
        return p == ArchiveRuntime.Protection.ENCRYPTED || p == ArchiveRuntime.Protection.NOT_YET_ENCRYPTED || p == ArchiveRuntime.Protection.TEST_PLAINTEXT
    }

    /**
     * Keeps files/mail/messages at or under [messageCacheCapBytes]. When over, folders of messages nothing references go first,
     * then the attachment folders of the oldest cached messages (by message date), until the total fits. An evicted message gets
     * "attcached": false and "attevicted": true, so forwarding it says the attachments were not kept instead of reporting damage.
     * Does nothing unless the mail database opened normally (never when locked or on the temporary in-memory fallback). Only
     * files/mail/messages is touched: drafts, outbox and the no_backup quarantine folders are never looked at. Returns the number
     * of folders removed, or -1 when skipped.
     */
    @Synchronized fun enforceMessageCacheCap(): Int {
        if (!openedNormally()) return -1
        val cap = messageCacheCapBytes
        var entries = attFiles.messageCacheEntries()
        var total = entries.sumOf { it.bytes }
        if (total <= cap) return 0
        data class Row(val account: String, val folder: String, val uid: Long, val date: Long, val json: String)
        val rows = HashMap<String, Row>()
        readableDatabase.query("messages", arrayOf("account_id", "folder", "uid", "date_ms", "json"), null, null, null, null, null).use { c ->
            while (c.moveToNext()) rows[messageKey(c.getString(0), c.getString(1), c.getLong(2))] = Row(c.getString(0), c.getString(1), c.getLong(2), c.getLong(3), c.getString(4))
        }
        // Unreferenced folders first (oldest file first), then referenced ones oldest message first.
        val orphans = entries.filter { it.name !in rows }.sortedBy { it.modifiedMs }
        val referenced = entries.filter { it.name in rows }.sortedWith(compareBy({ rows[it.name]!!.date }, { rows[it.name]!!.account }, { rows[it.name]!!.folder }, { rows[it.name]!!.uid }))
        var removed = 0
        for (e in orphans + referenced) {
            if (total <= cap) break
            if (e.bytes == 0L && e.name in rows) { attFiles.removeMessageCache(e.name); continue }
            attFiles.removeMessageCache(e.name)
            val after = attFiles.messageCacheEntries().firstOrNull { it.name == e.name }
            if (after != null) continue // could not be removed; do not clear its flag
            removed++
            total -= e.bytes
            val r = rows[e.name] ?: continue
            runCatching {
                val o = JSONObject(r.json)
                o.put("attcached", false).put("attevicted", true)
                writableDatabase.execSQL("UPDATE messages SET json=? WHERE account_id=? AND folder=? AND uid=?", arrayOf<Any?>(o.toString(), r.account, r.folder, r.uid))
            }
        }
        return removed
    }

    internal fun messageKey(accountId: String, folder: String, uid: Long): String =
        java.security.MessageDigest.getInstance("SHA-256").digest((accountId + "\u0000" + folder + "\u0000" + uid).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }.take(32)

    /**
     * Caches a received message's normal attachments (encrypted) under files/mail/messages/<key>. Only attachments up to 5 MiB are
     * cached; bigger ones (up to the 25 MiB receive cap) stay uncached and forwarding says so. Returns nothing.
     */
    private fun cacheAttachments(m: MailMessage) {
        val key = messageKey(m.accountId, m.folder, m.uid)
        if (m.attachments.isEmpty()) { attFiles.removeItem("messages", key); return }
        val dir = attFiles.dir("messages", key).also { it.mkdirs() }
        var kept = 0
        m.attachments.forEachIndexed { i, a ->
            if (a.bytes.size <= MailAttachmentFiles.MAX_FILE_BYTES) {
                try { attFiles.write(File(dir, i.toString() + ".bin"), a.bytes); kept = i + 1 } catch (_: Exception) { }
            }
        }
        attFiles.trimItem("messages", key, m.attachments.size)
        if (kept == 0 && dir.listFiles().isNullOrEmpty()) attFiles.removeItem("messages", key)
    }

    data class ForwardAttachments(val attachments: List<AttachmentData>, val notCached: List<String>, val unreadable: List<String>, val known: Boolean, val evicted: Boolean = false)

    /**
     * Attachments of a cached message for forwarding. [known] is false for messages synced before attachments were cached.
     * Names only in the notice lists; never throws for a missing or unreadable file.
     */
    fun forwardAttachments(accountId: String, folder: String, uid: Long): ForwardAttachments {
        val o = readableDatabase.query("messages", arrayOf("json"), "account_id=? AND folder=? AND uid=?", arrayOf(accountId, folder, uid.toString()), null, null, null).use { c ->
            if (c.moveToFirst()) runCatching { JSONObject(c.getString(0)) }.getOrNull() else null
        } ?: return ForwardAttachments(emptyList(), emptyList(), emptyList(), false)
        val meta = o.optJSONArray("atts") ?: JSONArray()
        val known = o.optBoolean("attcached", false)
        val dir = attFiles.dir("messages", messageKey(accountId, folder, uid))
        val out = ArrayList<AttachmentData>(); val notCached = ArrayList<String>(); val bad = ArrayList<String>()
        for (i in 0 until meta.length()) {
            val a = meta.optJSONObject(i) ?: continue
            val name = a.optString("name"); val mime = a.optString("mime")
            if (!known) { notCached.add(name); continue }
            if (a.optLong("size") > MailAttachmentFiles.MAX_FILE_BYTES) { notCached.add(name); continue }
            val f = File(dir, i.toString() + ".bin")
            if (!f.isFile) { bad.add(name); continue }
            try { out.add(AttachmentData(name, mime, attFiles.readCachedMessage(f))) } catch (e: Exception) { bad.add(name) }
        }
        return ForwardAttachments(out, notCached, bad, known, o.optBoolean("attevicted", false))
    }

    fun messages(accountId: String? = null, threadKey: String? = null): List<MailMessage> {
        val sel = listOfNotNull(accountId?.let { "account_id=?" }, threadKey?.let { "thread_key=?" }).joinToString(" AND ").ifEmpty { null }
        val args = listOfNotNull(accountId, threadKey).toTypedArray().ifEmpty { null }
        return readableDatabase.query("messages", null, sel, args, null, null, "date_ms ASC").use { c -> buildList { while (c.moveToNext()) runCatching { add(msgFromJson(JSONObject(c.getString(c.getColumnIndexOrThrow("json"))), c.getInt(c.getColumnIndexOrThrow("seen")) == 1)) } } }
    }

    fun markSeen(accountId: String, folder: String, uid: Long) { writableDatabase.execSQL("UPDATE messages SET seen=1 WHERE account_id=? AND folder=? AND uid=?", arrayOf<Any?>(accountId, folder, uid)) }

    private fun msgToJson(m: MailMessage): JSONObject {
        fun addrs(l: List<Addr>) = JSONArray(l.map { JSONObject().put("a", it.address).put("n", it.name ?: JSONObject.NULL) })
        // attachment bytes are not cached in SQLite: re-fetched on demand
        return JSONObject().put("mid", m.messageId ?: JSONObject.NULL).put("irt", m.inReplyTo ?: JSONObject.NULL).put("refs", JSONArray(m.references)).put("from", addrs(m.from)).put("rt", addrs(m.replyTo))
            .put("to", addrs(m.to)).put("cc", addrs(m.cc)).put("subject", m.subject).put("text", m.text ?: JSONObject.NULL).put("html", m.html ?: JSONObject.NULL)
            .put("atts", JSONArray(m.attachments.map { JSONObject().put("name", it.filename).put("mime", it.mime).put("size", it.bytes.size) }))
            .put("attcached", true).put("omitted", JSONArray(OmittedAttachments.clean(m.omittedAttachments))).put("date", m.dateMs).put("account", m.accountId).put("folder", m.folder).put("uid", m.uid)
    }

    private fun msgFromJson(o: JSONObject, seen: Boolean): MailMessage {
        fun addrs(a: JSONArray) = (0 until a.length()).map { a.getJSONObject(it).let { x -> Addr(x.getString("a"), x.optString("n").takeIf { n -> n.isNotEmpty() && n != "null" }) } }
        fun s(k: String) = o.optString(k).takeIf { it.isNotEmpty() && it != "null" }
        return MailMessage(o.getString("account"), o.getString("folder"), o.getLong("uid"), s("mid"), s("irt"), o.getJSONArray("refs").let { r -> (0 until r.length()).map { r.getString(it) } },
            addrs(o.getJSONArray("from")), addrs(o.getJSONArray("rt")), addrs(o.getJSONArray("to")), addrs(o.getJSONArray("cc")), o.getString("subject"), o.getLong("date"), s("text"), s("html"), emptyList(), seen,
            omittedAttachments = o.optJSONArray("omitted")?.let { a -> OmittedAttachments.clean((0 until a.length()).mapNotNull { i -> a.opt(i) as? String }) }.orEmpty())
    }
}
