package com.victorious.sms.sms

import java.io.ByteArrayOutputStream

/**
 * Pure packet preparation for a future owner-confirmed SmsManager.sendMultimediaMessage call.
 * OMA MMS 1.2 / WSP multipart mixed; no network, credentials, Android privileges or sending here.
 * Wire format reference: AOSP Messaging mmslib/pdu/PduComposer.java (makeSendReqPdu).
 * Deliberately restricted to one telephone recipient and JPEG/PNG/GIF image parts.
 */
object MmsSendPdu {
    const val MAX_PACKET_BYTES = 5 * 1024 * 1024
    const val MAX_IMAGES = 8
    private const val MAX_TEXT_BYTES = 16 * 1024
    private val media = mapOf("image/jpeg" to 0x9E, "image/png" to 0xA0, "image/gif" to 0x9D)

    data class Image(val mime: String, val bytes: ByteArray)

    fun encode(recipient: String, transactionId: String, caption: String, images: List<Image>, maxBytes: Int): ByteArray {
        require(recipient.matches(Regex("[+]?[0-9]{3,20}"))) { "Choose a single telephone recipient." }
        require(transactionId.matches(Regex("[A-Za-z0-9_-]{1,64}"))) { "Invalid MMS transaction identifier." }
        require(maxBytes in 1..MAX_PACKET_BYTES) { "Invalid MMS size limit." }
        require(images.size in 1..MAX_IMAGES) { "Choose one to eight supported images." }
        val text = caption.toByteArray(Charsets.UTF_8)
        require(text.size <= MAX_TEXT_BYTES) { "MMS caption is too long." }
        require(images.sumOf { it.bytes.size.toLong() } + text.size <= maxBytes.toLong()) { "Media exceeds the MMS size limit." }
        val out = ByteArrayOutputStream()
        // Message type, transaction id, version, carrier-assigned sender, single recipient.
        out.write(0x8C); out.write(0x80)
        out.write(0x98); out.ascii(transactionId)
        out.write(0x8D); out.write(0x92)
        out.write(0x89); out.write(1); out.write(0x81)
        out.write(0x97); out.ascii("$recipient/TYPE=PLMN")
        out.write(0x8A); out.write(0x80) // personal
        out.write(0x84); out.write(0xA3) // application/vnd.wap.multipart.mixed
        out.uintvar(images.size + if (text.isNotEmpty()) 1 else 0)
        if (text.isNotEmpty()) out.part(0x83, "caption.txt", text, utf8 = true)
        images.forEachIndexed { index, item ->
            val type = requireNotNull(media[item.mime]) { "Unsupported MMS image type." }
            require(matchesImageSignature(item)) { "Image data does not match its declared format." }
            val suffix = when (item.mime) { "image/jpeg" -> "jpg"; "image/png" -> "png"; else -> "gif" }
            out.part(type, "image-${index + 1}.$suffix", item.bytes)
            require(out.size() <= maxBytes) { "Encoded MMS exceeds the carrier size limit." }
        }
        return out.toByteArray()
    }

    private fun matchesImageSignature(image: Image): Boolean {
        val b = image.bytes
        return when (image.mime) {
            "image/jpeg" -> b.size >= 4 && b[0] == 0xff.toByte() && b[1] == 0xd8.toByte() && b[2] == 0xff.toByte()
            "image/png" -> b.size >= 8 && b.copyOfRange(0, 8).contentEquals(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a))
            "image/gif" -> b.size >= 6 && String(b, 0, 6, Charsets.US_ASCII) in setOf("GIF87a", "GIF89a")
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

    private fun ByteArrayOutputStream.part(type: Int, name: String, bytes: ByteArray, utf8: Boolean = false) {
        val contentType = ByteArrayOutputStream().apply {
            write(type); write(0x85); ascii(name) // Name
            if (utf8) { write(0x81); write(0xEA) }
        }.toByteArray()
        val header = ByteArrayOutputStream().apply {
            valueLength(contentType.size); write(contentType)
            write(0x8E); ascii(name) // Content-Location
        }.toByteArray()
        uintvar(header.size); uintvar(bytes.size); write(header); write(bytes)
    }
}
