package com.victorious.sms.matrix

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import org.matrix.rustcomponents.sdk.AudioInfo
import org.matrix.rustcomponents.sdk.EditedContent
import org.matrix.rustcomponents.sdk.FileInfo
import org.matrix.rustcomponents.sdk.ImageInfo
import org.matrix.rustcomponents.sdk.EmbeddedEventDetails
import org.matrix.rustcomponents.sdk.EventOrTransactionId
import org.matrix.rustcomponents.sdk.MediaSource
import org.matrix.rustcomponents.sdk.UploadParameters
import org.matrix.rustcomponents.sdk.UploadSource
import org.matrix.rustcomponents.sdk.MessageType
import org.matrix.rustcomponents.sdk.MsgLikeKind
import org.matrix.rustcomponents.sdk.ProfileDetails
import org.matrix.rustcomponents.sdk.Room
import org.matrix.rustcomponents.sdk.TaskHandle
import org.matrix.rustcomponents.sdk.Timeline
import org.matrix.rustcomponents.sdk.TimelineConfiguration
import org.matrix.rustcomponents.sdk.TimelineFilter
import org.matrix.rustcomponents.sdk.TimelineFocus
import org.matrix.rustcomponents.sdk.DateDividerMode
import uniffi.matrix_sdk_ui.TimelineReadReceiptTracking
import org.matrix.rustcomponents.sdk.TimelineDiff
import org.matrix.rustcomponents.sdk.TimelineItem
import org.matrix.rustcomponents.sdk.TimelineItemContent
import org.matrix.rustcomponents.sdk.TimelineListener
import org.matrix.rustcomponents.sdk.messageEventContentFromMarkdown

/**
 * One timeline message for the screen. [image] is set for an image message (shown by `MatrixImageView`, which
 * downloads and decrypts it through the SDK only when it is on screen); [body] is then its caption, if any.
 * [itemId] lets the owner react to it; [eventId] is set once the server has it, and only then can it be replied to.
 * [replyTo] is the message this one answers, when it is a reply. [threadReplies] counts the replies in the thread this
 * message starts (0 when none); [threadLatestMs] and [threadLatestMine] describe its newest reply, for "new" marks.
 * [edited] marks a message changed after sending, [deleted] one removed (shown as "Message deleted"), and [editable]
 * one the owner may still edit (roadmap 8a). [file] is set for a file or video someone sent ([fileName], [fileMime] and
 * [fileBytes] as the sender stated them, [video] for m.video); it downloads only when the owner taps Open or Save.
 * [imageName] and [imageMime] let a picture be saved or opened in another app the same way.
 */
data class UiMessage(
    val key: String, val sender: String, val body: String, val mine: Boolean,
    val image: MediaSource? = null, val imageBytes: Long? = null,
    val audio: MediaSource? = null, val audioBytes: Long? = null, val audioMillis: Long? = null, val voice: Boolean = false,
    val itemId: EventOrTransactionId? = null, val eventId: String? = null,
    val reactions: List<ReactionChip> = emptyList(), val replyTo: ReplyQuote? = null,
    val threadReplies: Int = 0, val threadLatestMs: Long = 0L, val threadLatestMine: Boolean = false,
    val edited: Boolean = false, val deleted: Boolean = false, val editable: Boolean = false,
    val file: MediaSource? = null, val fileName: String = "", val fileMime: String? = null, val fileBytes: Long? = null,
    val video: Boolean = false, val imageName: String = "", val imageMime: String? = null,
    val timestampMs: Long = 0L,
)

/**
 * Applies timeline diffs to a local list and exposes text and image messages. With [threadRoot] set it shows that one
 * thread (root and replies), and [send] posts into the thread; without it, the room's main timeline is shown with
 * thread replies left out (they are reached through the root's "replies" button, roadmap 7c).
 */
class TimelineModel(private val room: Room, private val threadRoot: String? = null) {
    private val items = mutableListOf<TimelineItem>()
    private val _messages = MutableStateFlow<List<UiMessage>>(emptyList())
    val messages: StateFlow<List<UiMessage>> = _messages
    private var timeline: Timeline? = null
    private var handle: TaskHandle? = null
    private val me = room.ownUserId()
    private val names = mutableMapOf<String, String>()
    private val work = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** Replied-to events already asked for, so a quote that is not loaded yet is fetched once, not on every update. */
    private val askedForReplies = mutableSetOf<String>()

    suspend fun open() {
        val t = if (threadRoot == null) {
            room.timeline()
        } else {
            room.timelineWithConfiguration(
                TimelineConfiguration(
                    TimelineFocus.Thread(threadRoot),
                    TimelineFilter.All,
                    "thread-",
                    DateDividerMode.DAILY,
                    TimelineReadReceiptTracking.DISABLED,
                    false,
                ),
            )
        }
        timeline = t
        handle = t.addListener(object : TimelineListener {
            override fun onUpdate(diff: List<TimelineDiff>) = apply(diff)
        })
        runCatching { t.paginateBackwards(30u) }
    }

    @Synchronized
    private fun apply(diffs: List<TimelineDiff>) {
        for (d in diffs) when (d) {
            is TimelineDiff.Reset -> { items.clear(); items.addAll(d.values) }
            is TimelineDiff.Append -> items.addAll(d.values)
            is TimelineDiff.Clear -> items.clear()
            is TimelineDiff.PushBack -> items.add(d.value)
            is TimelineDiff.PushFront -> items.add(0, d.value)
            is TimelineDiff.PopBack -> if (items.isNotEmpty()) items.removeAt(items.lastIndex)
            is TimelineDiff.PopFront -> if (items.isNotEmpty()) items.removeAt(0)
            is TimelineDiff.Insert -> items.add(d.index.toInt().coerceIn(0, items.size), d.value)
            is TimelineDiff.Set -> d.index.toInt().let { if (it in items.indices) items[it] = d.value }
            is TimelineDiff.Remove -> d.index.toInt().let { if (it in items.indices) items.removeAt(it) }
            is TimelineDiff.Truncate -> while (items.size > d.length.toInt()) items.removeAt(items.lastIndex)
        }
        _messages.value = items.mapIndexedNotNull { i, it -> toUi(i, it) }
    }

    private fun toUi(i: Int, item: TimelineItem): UiMessage? {
        val ev = item.asEvent() ?: return null
        val msgLike = ev.content as? TimelineItemContent.MsgLike ?: return null
        // The main timeline leaves thread replies out; the thread's own screen shows them.
        if (threadRoot == null && msgLike.content.threadRoot != null) return null
        if (msgLike.content.kind is MsgLikeKind.Redacted) {
            val who = (ev.senderProfile as? ProfileDetails.Ready)?.displayName ?: ev.sender
            return UiMessage("$i:${ev.sender}:${ev.timestamp}", who, MessageEdits.DELETED, ev.sender == me, deleted = true)
        }
        val msg = msgLike.content.kind as? MsgLikeKind.Message ?: return null
        val summary = msgLike.content.threadSummary
        val latest = runCatching { summary?.latestEvent() }.getOrNull() as? EmbeddedEventDetails.Ready
        val name = (ev.senderProfile as? ProfileDetails.Ready)?.displayName ?: ev.sender
        if (name != ev.sender) names[ev.sender] = name
        val key = "$i:${ev.sender}:${ev.timestamp}"
        val base = UiMessage(
            key, name, "", ev.sender == me,
            itemId = ev.eventOrTransactionId,
            eventId = (ev.eventOrTransactionId as? EventOrTransactionId.EventId)?.eventId,
            reactions = Reactions.chips(ev.reactions.map { r -> r.key to r.senders.map { it.senderId } }, me),
            replyTo = msgLike.content.inReplyTo?.let { quoteFor(it) },
            threadReplies = if (threadRoot == null) runCatching { summary?.numReplies()?.toInt() }.getOrNull() ?: 0 else 0,
            threadLatestMs = latest?.timestamp?.toLong() ?: 0L,
            threadLatestMine = latest?.sender == me,
            edited = msg.content.isEdited,
            editable = MessageEdits.canEdit(ev.sender == me, ev.isEditable, msg.content.msgType is MessageType.Text, deleted = false),
            timestampMs = ev.timestamp.toLong(),
        )
        val shown = when (val t = msg.content.msgType) {
            is MessageType.Text -> base.copy(body = t.content.body)
            is MessageType.Image -> base.copy(body = t.content.caption.orEmpty(),
                image = t.content.source, imageBytes = t.content.info?.size?.toLong(),
                imageName = t.content.filename, imageMime = t.content.info?.mimetype)
            is MessageType.Audio -> base.copy(body = t.content.caption.orEmpty(),
                audio = t.content.source, audioBytes = t.content.info?.size?.toLong(),
                audioMillis = t.content.info?.duration?.toMillis(), voice = t.content.voice != null)
            is MessageType.File -> base.copy(body = t.content.caption.orEmpty(), file = t.content.source,
                fileName = t.content.filename.ifBlank { msg.content.body }, fileMime = t.content.info?.mimetype,
                fileBytes = t.content.info?.size?.toLong())
            is MessageType.Video -> base.copy(body = t.content.caption.orEmpty(), file = t.content.source,
                fileName = t.content.filename.ifBlank { msg.content.body }, fileMime = t.content.info?.mimetype,
                fileBytes = t.content.info?.size?.toLong(), video = true)
            else -> base.copy(body = msg.content.body)
        }
        return if (shown.replyTo != null) shown.copy(body = Reactions.stripReplyFallback(shown.body)) else shown
    }

    /** The quote for a reply. When the answered message is not loaded yet, it is fetched once and a later update fills it in. */
    private fun quoteFor(details: org.matrix.rustcomponents.sdk.InReplyToDetails): ReplyQuote {
        when (val e = details.event()) {
            is EmbeddedEventDetails.Ready -> {
                val who = (e.senderProfile as? ProfileDetails.Ready)?.displayName ?: names[e.sender] ?: e.sender
                return ReplyQuote(who, Reactions.quote(previewOf(e.content)))
            }
            is EmbeddedEventDetails.Unavailable -> {
                val id = runCatching { details.eventId() }.getOrNull()
                if (id != null && askedForReplies.add(id)) work.launch { runCatching { timeline?.fetchDetailsForEvent(id) } }
            }
            else -> Unit
        }
        return ReplyQuote("", "an earlier message")
    }

    private fun previewOf(content: TimelineItemContent): String {
        val kind = (content as? TimelineItemContent.MsgLike)?.content?.kind as? MsgLikeKind.Message ?: return "a message"
        return when (val t = kind.content.msgType) {
            is MessageType.Image -> t.content.caption?.takeIf { it.isNotBlank() } ?: "Photo"
            is MessageType.Audio -> if (t.content.voice != null) "Voice message" else "Audio"
            is MessageType.File -> t.content.caption?.takeIf { it.isNotBlank() } ?: "File"
            is MessageType.Video -> t.content.caption?.takeIf { it.isNotBlank() } ?: "Video"
            else -> Reactions.stripReplyFallback(kind.content.body)
        }
    }

    suspend fun send(text: String) {
        timeline?.send(messageEventContentFromMarkdown(text))
    }

    /**
     * Uploads one audio file to this room as an m.audio message. Only called after the owner confirmed it on screen. The SDK
     * uploads from a path, so the bytes sit in one short-lived cache file that is deleted when the upload ends (or fails).
     */
    suspend fun sendAudio(cacheDir: java.io.File, bytes: ByteArray) {
        val kind = (com.victorious.sms.assist.AudioBridge.forMatrix(bytes) as? com.victorious.sms.assist.AudioBridge.Check.Ok)?.kind
            ?: throw IllegalArgumentException("Not a sendable audio file.")
        val t = timeline ?: throw IllegalStateException("The room is not open.")
        val dir = com.victorious.sms.assist.AudioBridge.sendTempDir(cacheDir).also { it.mkdirs() }
        val f = java.io.File(dir, java.util.UUID.randomUUID().toString() + "." + kind.ext)
        try {
            f.writeBytes(bytes)
            val params = UploadParameters(UploadSource.File(f.absolutePath), null, null, null, null, null)
            t.sendAudio(params, AudioInfo(null, bytes.size.toULong(), kind.mime)).join()
        } finally { f.delete() }
    }

    /**
     * Uploads one picture (shown inline) or file to this room (roadmap 8b). Only called after the owner reviewed it on
     * screen and tapped Send. Like [sendAudio], the bytes sit in one short-lived cache file, deleted when the upload ends.
     */
    suspend fun sendMedia(cacheDir: java.io.File, name: String, mime: String, bytes: ByteArray) {
        val t = timeline ?: throw IllegalStateException("The room is not open.")
        val dir = java.io.File(java.io.File(cacheDir, MediaSend.TEMP_DIR), java.util.UUID.randomUUID().toString()).also { it.mkdirs() }
        val f = java.io.File(dir, MediaSend.fileName(name))
        try {
            f.writeBytes(bytes)
            val params = UploadParameters(UploadSource.File(f.absolutePath), null, null, null, null, null)
            when (MediaSend.kindOf(mime)) {
                MediaSend.Kind.IMAGE -> {
                    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    val info = ImageInfo(
                        bounds.outHeight.takeIf { it > 0 }?.toULong(), bounds.outWidth.takeIf { it > 0 }?.toULong(),
                        mime.lowercase(), bytes.size.toULong(), null, null, null, null,
                    )
                    t.sendImage(params, null, info).join()
                }
                MediaSend.Kind.FILE -> t.sendFile(params, FileInfo(mime, bytes.size.toULong(), null, null)).join()
            }
        } finally { dir.deleteRecursively() }
    }

    /** Adds the owner's reaction, or removes it if it is already there. Only called from the owner's tap. */
    suspend fun react(itemId: EventOrTransactionId, key: String) {
        timeline?.toggleReaction(itemId, key)
    }

    /** Sends [text] as a reply to [eventId] in this room. Only called from the owner's Send. */
    suspend fun reply(text: String, eventId: String) {
        timeline?.sendReply(messageEventContentFromMarkdown(text), eventId)
    }

    /** Replaces the text of one of the owner's own messages. Only called from the owner's Save after tapping Edit. */
    suspend fun edit(itemId: EventOrTransactionId, text: String) {
        val t = timeline ?: throw IllegalStateException("The room is not open.")
        t.edit(itemId, EditedContent.RoomMessage(messageEventContentFromMarkdown(text)))
    }

    /** Deletes (redacts) one of the owner's own messages for everyone in the room. Only called after the owner confirmed. */
    suspend fun delete(itemId: EventOrTransactionId) {
        val t = timeline ?: throw IllegalStateException("The room is not open.")
        t.redactEvent(itemId, null)
    }

    suspend fun loadMore() { runCatching { timeline?.paginateBackwards(30u) } }

    /** Display names of senders seen in this timeline, for the typing line. */
    fun senderNames(): Map<String, String> = synchronized(this) { names.toMap() }

    fun close() { handle?.cancel(); handle = null; work.cancel() }
}
