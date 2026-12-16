package com.victorious.sms.matrix

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.matrix.rustcomponents.sdk.AudioInfo
import org.matrix.rustcomponents.sdk.MediaSource
import org.matrix.rustcomponents.sdk.UploadParameters
import org.matrix.rustcomponents.sdk.UploadSource
import org.matrix.rustcomponents.sdk.MessageType
import org.matrix.rustcomponents.sdk.MsgLikeKind
import org.matrix.rustcomponents.sdk.ProfileDetails
import org.matrix.rustcomponents.sdk.Room
import org.matrix.rustcomponents.sdk.TaskHandle
import org.matrix.rustcomponents.sdk.Timeline
import org.matrix.rustcomponents.sdk.TimelineDiff
import org.matrix.rustcomponents.sdk.TimelineItem
import org.matrix.rustcomponents.sdk.TimelineItemContent
import org.matrix.rustcomponents.sdk.TimelineListener
import org.matrix.rustcomponents.sdk.messageEventContentFromMarkdown

/**
 * One timeline message for the screen. [image] is set for an image message (shown by `MatrixImageView`, which
 * downloads and decrypts it through the SDK only when it is on screen); [body] is then its caption, if any.
 */
data class UiMessage(
    val key: String, val sender: String, val body: String, val mine: Boolean,
    val image: MediaSource? = null, val imageBytes: Long? = null,
    val audio: MediaSource? = null, val audioBytes: Long? = null, val audioMillis: Long? = null, val voice: Boolean = false,
)

/** Applies timeline diffs to a local list and exposes text and image messages. */
class TimelineModel(private val room: Room) {
    private val items = mutableListOf<TimelineItem>()
    private val _messages = MutableStateFlow<List<UiMessage>>(emptyList())
    val messages: StateFlow<List<UiMessage>> = _messages
    private var timeline: Timeline? = null
    private var handle: TaskHandle? = null
    private val me = room.ownUserId()
    private val names = mutableMapOf<String, String>()

    suspend fun open() {
        val t = room.timeline()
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
        val msg = msgLike.content.kind as? MsgLikeKind.Message ?: return null
        val name = (ev.senderProfile as? ProfileDetails.Ready)?.displayName ?: ev.sender
        if (name != ev.sender) names[ev.sender] = name
        val key = "$i:${ev.sender}:${ev.timestamp}"
        return when (val t = msg.content.msgType) {
            is MessageType.Text -> UiMessage(key, name, t.content.body, ev.sender == me)
            is MessageType.Image -> UiMessage(key, name, t.content.caption.orEmpty(), ev.sender == me,
                image = t.content.source, imageBytes = t.content.info?.size?.toLong())
            is MessageType.Audio -> UiMessage(key, name, t.content.caption.orEmpty(), ev.sender == me,
                audio = t.content.source, audioBytes = t.content.info?.size?.toLong(),
                audioMillis = t.content.info?.duration?.toMillis(), voice = t.content.voice != null)
            else -> UiMessage(key, name, msg.content.body, ev.sender == me)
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

    suspend fun loadMore() { runCatching { timeline?.paginateBackwards(30u) } }

    /** Display names of senders seen in this timeline, for the typing line. */
    fun senderNames(): Map<String, String> = synchronized(this) { names.toMap() }

    fun close() { handle?.cancel(); handle = null }
}
