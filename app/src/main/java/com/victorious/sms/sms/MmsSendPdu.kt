package com.victorious.sms.sms

import java.io.ByteArrayOutputStream

/**
 * Pure packet preparation for a future owner-confirmed SmsManager.sendMultimediaMessage call.
 * OMA MMS 1.2 / WSP multipart mixed; no network, credentials, Android privileges or sending here.
 * Wire format reference: AOSP Messaging mmslib/pdu/PduComposer.java (makeSendReqPdu).
 * Restricted to one telephone recipient, JPEG/PNG/GIF images and selected AMR/MP3/M4A audio files.
 */
object MmsSendPdu {
    const val MAX_PACKET_BYTES = 5 * 1024 * 1024
    const val MAX_IMAGES = 8 // compatibility with the image-only entry point
    const val MAX_ATTACHMENTS = MAX_IMAGES
    private const val MAX_TEXT_BYTES = 16 * 1024
    private val media = mapOf("image/jpeg" to 0x9E, "image/png" to 0xA0, "image/gif" to 0x9D)

    data class Image(val mime: String, val bytes: ByteArray)
    data class Media(val mime: String, val bytes: ByteArray)
    val supportedTypes: Set<String> = media.keys + setOf("audio/amr", "audio/mpeg", "audio/mp4")

    fun encode(recipient: String, transactionId: String, caption: String, images: List<Image>, maxBytes: Int): ByteArray {
        require(images.all { it.mime in media }) { "Unsupported MMS image type." }
        return encodeMedia(recipient, transactionId, caption, images.map { Media(it.mime, it.bytes) }, maxBytes)
    }

    fun encodeMedia(recipient: String, transactionId: String, caption: String, attachments: List<Media>, maxBytes: Int): ByteArray {
        require(recipient.matches(Regex("[+]?[0-9]{3,20}"))) { "Choose a single telephone recipient." }
        require(transactionId.matches(Regex("[A-Za-z0-9_-]{1,64}"))) { "Invalid MMS transaction identifier." }
        require(maxBytes in 1..MAX_PACKET_BYTES) { "Invalid MMS size limit." }
        require(attachments.size in 1..MAX_ATTACHMENTS) { "Choose one to eight supported media files." }
        val text = caption.toByteArray(Charsets.UTF_8)
        require(text.size <= MAX_TEXT_BYTES) { "MMS caption is too long." }
        require(attachments.sumOf { it.bytes.size.toLong() } + text.size <= maxBytes.toLong()) { "Media exceeds the MMS size limit." }
        val out = ByteArrayOutputStream()
        // Message type, transaction id, version, carrier-assigned sender, single recipient.
        out.write(0x8C); out.write(0x80)
        out.write(0x98); out.ascii(transactionId)
        out.write(0x8D); out.write(0x92)
        out.write(0x89); out.write(1); out.write(0x81)
        out.write(0x97); out.ascii("$recipient/TYPE=PLMN")
        out.write(0x8A); out.write(0x80) // personal
        out.write(0x84); out.write(0xA3) // application/vnd.wap.multipart.mixed
        out.uintvar(attachments.size + if (text.isNotEmpty()) 1 else 0)
        if (text.isNotEmpty()) out.part(0x83, CAPTION_NAME, text, utf8 = true)
        attachments.forEachIndexed { index, item ->
            require(item.mime in supportedTypes) { "Unsupported MMS media type." }
            require(matchesSignature(item)) { "Media data does not match its declared format." }
            val name = partName(index, item.mime)
            out.part(media[item.mime], name, item.bytes, literalType = item.mime)
            require(out.size() <= maxBytes) { "Encoded MMS exceeds the carrier size limit." }
        }
        return out.toByteArray()
    }

    const val CAPTION_NAME = "caption.txt"

    /** The part name [encodeMedia] gives attachment [index]; the sent-MMS record uses the same names. */
    fun partName(index: Int, mime: String): String {
        val suffix = when (mime) {
            "image/jpeg" -> "jpg"
            "image/png" -> "png"
            "image/gif" -> "gif"
            "audio/amr" -> "amr"
            "audio/mpeg" -> "mp3"
            else -> "m4a"
        }
        return (if (mime.startsWith("image/")) "image-" else "audio-") + "${index + 1}.$suffix"
    }

    /** The parts of the packet [encodeMedia] builds, in the same order, for the provider record. */
    fun parts(caption: String, attachments: List<Media>): List<MmsStore.OutgoingPart> {
        val text = caption.toByteArray(Charsets.UTF_8)
        return listOfNotNull(if (text.isNotEmpty()) MmsStore.OutgoingPart("text/plain", CAPTION_NAME, text) else null) +
            attachments.mapIndexed { i, m -> MmsStore.OutgoingPart(m.mime, partName(i, m.mime), m.bytes) }
    }

    internal fun matchesSignature(item: Media): Boolean {
        val b = item.bytes
        fun at(offset: Int, text: String): Boolean = b.size >= offset + text.length && text.indices.all { b[offset + it] == text[it].code.toByte() }
        return when (item.mime) {
            "image/jpeg" -> b.size >= 4 && b[0] == 0xff.toByte() && b[1] == 0xd8.toByte() && b[2] == 0xff.toByte()
            "image/png" -> b.size >= 8 && b.copyOfRange(0, 8).contentEquals(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a))
            "image/gif" -> b.size >= 6 && String(b, 0, 6, Charsets.US_ASCII) in setOf("GIF87a", "GIF89a")
            "audio/amr" -> b.size > 6 && at(0, "#!AMR\n")
            "audio/mpeg" -> b.size >= 10 && (at(0, "ID3") || (b[0] == 0xff.toByte() && (b[1].toInt() and 0xe6) == 0xe2))
            "audio/mp4" -> b.size >= 16 && at(4, "ftyp") && at(8, "M4A ")
            else -> false
        }
    }

    private fun ByteArrayOutputStream.ascii(value: String) {
        require(value.all { it.code in 32..126 })
        write(value.toByteArray(Charsets.US_ASCII)); write(0)
    }

    private fun ByteArrayOutputStream.uintvar(value: Int) {
        require(value >= 0)
        var shift = 28
        while (shift > 0 && (value ushr shift) == 0) shift -= 7
        while (shift > 0) {
            write(((value ushr shift) and 0x7f) or 0x80)
            shift -= 7
        }
        write(value and 0x7f)
    }

    private fun ByteArrayOutputStream.valueLength(size: Int) {
        if (size <= 30) write(size) else { write(31); uintvar(size) }
    }

    private fun ByteArrayOutputStream.part(type: Int?, name: String, bytes: ByteArray, utf8: Boolean = false, literalType: String? = null) {
        val contentType = ByteArrayOutputStream().apply {
            if (type != null) write(type) else ascii(requireNotNull(literalType))
            write(0x85); ascii(name) // Name
            if (utf8) { write(0x81); write(0xEA) }
        }.toByteArray()
        val header = ByteArrayOutputStream().apply {
            valueLength(contentType.size); write(contentType)
            write(0x8E); ascii(name) // Content-Location
        }.toByteArray()
        uintvar(header.size); uintvar(bytes.size); write(header); write(bytes)
    }
}
