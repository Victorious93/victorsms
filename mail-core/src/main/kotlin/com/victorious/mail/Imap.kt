package com.victorious.mail

import jakarta.mail.BodyPart
import jakarta.mail.Flags
import jakarta.mail.Folder
import jakarta.mail.Multipart
import jakarta.mail.Part
import jakarta.mail.UIDFolder
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeBodyPart
import jakarta.mail.internet.MimeMessage
import jakarta.mail.internet.MimeUtility
import org.eclipse.angus.mail.imap.IMAPFolder
import java.io.IOException

/** Per-account, per-folder incremental sync cursor. A changed UIDVALIDITY invalidates the cursor (full resync of that folder). */
data class SyncState(val accountId: String, val folder: String, val uidValidity: Long, val lastUid: Long)

class ImapClient(private val account: MailAccount, private val maxAttachmentBytes: Int = MAX_ATTACHMENT_BYTES) {
    private fun <T> withStore(block: (jakarta.mail.Store) -> T): T {
        val s = Net.session("imap", account.imap)
        val store = s.getStore(if (account.imap.security == Security.SSL_TLS) "imaps" else "imap")
        store.connect(account.imap.host, account.imap.port, Net.user(account.imap.auth), Net.secret(account.imap.auth))
        try { return block(store) } finally { try { store.close() } catch (_: Exception) { } }
    }

    fun folders(): List<String> = withStore { st -> st.defaultFolder.list("*").filter { it.type and Folder.HOLDS_MESSAGES != 0 }.map { it.fullName } }

    /**
     * Fetch messages newer than [state] (or from the start when the cursor is missing or UIDVALIDITY changed).
     * At most [limit] messages per call, oldest UID first. The returned cursor is the highest UID actually stored,
     * so the next sync continues at the following message. A mailbox larger than [limit] is therefore caught up
     * over later syncs instead of jumping the cursor to the newest UID and leaving the rest unread forever.
     */
    fun sync(folderName: String, state: SyncState?, limit: Int = 500): Pair<SyncState, List<MailMessage>> = withStore { st ->
        val f = st.getFolder(folderName) as IMAPFolder
        f.open(Folder.READ_ONLY)
        try {
            val validity = f.uidValidity
            val from = if (state != null && state.uidValidity == validity) state.lastUid + 1 else 1L
            val msgs = f.getMessagesByUID(from, UIDFolder.LASTUID)
                .filterNotNull()
                .filter { f.getUID(it) >= from }
                .sortedBy { f.getUID(it) }
                .take(limit)
            val out = msgs.map { toMail(f, it as MimeMessage) }
            val last = out.maxOfOrNull { it.uid } ?: (state?.takeIf { it.uidValidity == validity }?.lastUid ?: 0L)
            SyncState(account.id, folderName, validity, last) to out
        } finally { try { f.close(false) } catch (_: Exception) { } }
    }

    /** Re-fetch one message including attachment bytes (the app caches text/HTML only). */
    fun fetchOne(folderName: String, uid: Long): MailMessage? = withStore { st ->
        val f = st.getFolder(folderName) as IMAPFolder; f.open(Folder.READ_ONLY)
        try { f.getMessageByUID(uid)?.let { toMail(f, it as MimeMessage) } } finally { try { f.close(false) } catch (_: Exception) { } }
    }

    fun setSeen(folderName: String, uid: Long, seen: Boolean) = withStore { st ->
        val f = st.getFolder(folderName) as IMAPFolder; f.open(Folder.READ_WRITE)
        try { f.getMessageByUID(uid)?.setFlag(Flags.Flag.SEEN, seen) } finally { f.close(false) }
    }

    /** Stores a draft in the server's Drafts folder (APPENDUID semantics not needed). */
    fun saveDraft(draftsFolder: String, draft: Draft) = withStore { st ->
        val f = st.getFolder(draftsFolder); if (!f.exists()) f.create(Folder.HOLDS_MESSAGES)
        f.open(Folder.READ_WRITE)
        try { val m = MimeBuilder.build(Net.session("imap", account.imap), account, draft); m.setFlag(Flags.Flag.DRAFT, true); f.appendMessages(arrayOf(m)) } finally { f.close(false) }
    }

    private fun addrs(a: Array<out jakarta.mail.Address>?) = a.orEmpty().filterIsInstance<InternetAddress>().map { Addr(it.address, it.personal) }

    /**
     * Runs [read]; when the part cannot be decoded (unknown charset or transfer encoding) uses [fallback] so one odd message
     * does not block every later sync. The fallback reads the server again, so a lost connection still fails the sync.
     */
    private fun <T> decodedOr(read: () -> T, fallback: () -> T): T =
        try { read() } catch (_: IOException) { fallback() }

    /** The part's bytes as the server holds them, with no transfer decoding. Null when longer than [max]. */
    private fun raw(p: Part, max: Int): ByteArray? = when (p) {
        is MimeMessage -> p.rawInputStream.use { readCapped(it, max) }
        is MimeBodyPart -> p.rawInputStream.use { readCapped(it, max) }
        else -> throw IOException("unreadable message part")
    }

    private fun toMail(f: IMAPFolder, m: MimeMessage): MailMessage {
        val text = StringBuilder(); var html: String? = null; val atts = mutableListOf<AttachmentData>()
        val omitted = mutableListOf<String>()
        fun bytes(p: Part): ByteArray = decodedOr({ p.inputStream.readBytes() }) { raw(p, Int.MAX_VALUE)!! }
        // An unknown charset is read as UTF-8 (ASCII survives, anything else may be replaced) instead of failing the whole sync.
        fun textOf(p: Part): String = decodedOr({ p.content as String }) { String(bytes(p), Charsets.UTF_8) }
        // An attachment over [maxAttachmentBytes] is never held in memory: it is left out and only its name is kept.
        fun attachment(p: Part, name: String) {
            val decoded = MimeUtility.decodeText(name)
            val data = decodedOr({ p.inputStream.use { readCapped(it, maxAttachmentBytes) } }) { raw(p, maxAttachmentBytes) }
            if (data == null) omitted += decoded
            else atts += AttachmentData(decoded, p.contentType.substringBefore(';').trim().lowercase(), data)
        }
        fun walk(p: Part) {
            when {
                p.isMimeType("multipart/*") -> { val mp = p.content as Multipart; for (i in 0 until mp.count) walk(mp.getBodyPart(i)) }
                p.isMimeType("message/rfc822") && p.content is Part -> walk(p.content as Part)
                Part.ATTACHMENT.equals(p.disposition, true) || (p.fileName != null && !p.isMimeType("text/*")) ->
                    attachment(p, p.fileName ?: "attachment")
                p.isMimeType("text/plain") -> text.append(textOf(p))
                p.isMimeType("text/html") -> html = (html ?: "") + textOf(p)
                else -> p.fileName?.let { attachment(p, it) }
            }
        }
        walk(m)
        val refs = m.getHeader("References", " ")?.split(Regex("\\s+"))?.filter { it.startsWith("<") }.orEmpty()
        return MailMessage(account.id, f.fullName, f.getUID(m), m.messageID, m.getHeader("In-Reply-To", null)?.trim(), refs,
            addrs(m.from), if (m.getHeader("Reply-To") != null) addrs(m.replyTo) else emptyList(),
            addrs(m.getRecipients(jakarta.mail.Message.RecipientType.TO)), addrs(m.getRecipients(jakarta.mail.Message.RecipientType.CC)),
            m.subject.orEmpty(), (m.sentDate ?: m.receivedDate)?.time ?: 0L, text.toString().ifEmpty { null }, html, atts, m.flags.contains(Flags.Flag.SEEN), omitted)
    }
}
