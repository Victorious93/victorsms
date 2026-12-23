package com.victorious.sms.matrix

/**
 * Rules for sending a picture or a file into a Matrix room (roadmap 8b). Free of Android and SDK types so they are
 * unit-tested on the JVM. Sending only happens after the owner reviewed the file on screen and tapped Send.
 */
object MediaSend {
    enum class Kind { IMAGE, FILE }

    /** Picture types that Matrix clients commonly show inline. Anything else (HEIC, PDF, ZIP...) goes as a file. */
    private val INLINE_IMAGES = setOf("image/jpeg", "image/png", "image/gif", "image/webp")

    fun kindOf(mime: String): Kind = if (mime.lowercase() in INLINE_IMAGES) Kind.IMAGE else Kind.FILE

    /** Folder (under the app's cache) for the short-lived copy the SDK uploads from; emptied at app start too. */
    const val TEMP_DIR = "matrix_media_send"

    /**
     * The name the upload is written under. The SDK takes the file name as the message's body, so the picked file's
     * own (already sanitised) name is kept, but path separators and leading dots never reach the file system.
     */
    fun fileName(safeName: String): String {
        val cleaned = safeName.replace('/', '_').replace('\\', '_').trimStart('.').trim()
        return cleaned.ifEmpty { "file" }
    }

    /** One line for the review step: "photo.jpg · 1.2 MB · picture". */
    fun summary(name: String, bytes: Int, kind: Kind): String {
        val size = if (bytes >= 1024 * 1024) String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        else String.format(java.util.Locale.US, "%d KB", (bytes + 1023) / 1024)
        return "$name · $size · " + if (kind == Kind.IMAGE) "picture" else "file"
    }
}
