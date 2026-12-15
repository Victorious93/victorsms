package com.victorious.sms.assist

import android.media.MediaDataSource
import android.media.MediaPlayer

/** Plays audio straight from memory, so a received audio message is never written to disk. */
class BytesMediaSource(private val data: ByteArray) : MediaDataSource() {
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position < 0 || position >= data.size) return -1
        val n = minOf(size.toLong(), data.size - position).toInt()
        System.arraycopy(data, position.toInt(), buffer, offset, n)
        return n
    }
    override fun getSize(): Long = data.size.toLong()
    override fun close() {}
}

/** One player for the whole app: starting a message stops the one before it. Never starts by itself. */
object AudioPlayback {
    private var player: MediaPlayer? = null
    private var owner: Any? = null

    @Synchronized fun play(who: Any, bytes: ByteArray, onDone: () -> Unit): Boolean {
        stop()
        return try {
            val p = MediaPlayer()
            p.setDataSource(BytesMediaSource(bytes))
            p.setOnCompletionListener { synchronized(this) { if (player === it) { player = null; owner = null } }; it.release(); onDone() }
            p.setOnErrorListener { mp, _, _ -> synchronized(this) { if (player === mp) { player = null; owner = null } }; mp.release(); onDone(); true }
            p.prepare()
            p.start()
            player = p; owner = who
            true
        } catch (e: Exception) { false }
    }

    @Synchronized fun isPlaying(who: Any) = owner === who && player != null

    /** Stops whatever is playing, or only [who]'s sound when given. */
    @Synchronized fun stop(who: Any? = null) {
        if (who != null && owner !== who) return
        player?.let { runCatching { it.stop() }; runCatching { it.release() } }
        player = null; owner = null
    }
}
