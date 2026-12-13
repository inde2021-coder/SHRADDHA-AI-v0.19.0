package com.Lia.assistant.agent.social

/** Validation shared by the Android share receiver and its unit tests. */
internal object SharedMediaPolicy {
    const val MAX_FILE_BYTES = 50L * 1024L * 1024L
    const val MAX_ITEMS = 10
    const val MAX_BATCH_BYTES = 100L * 1024L * 1024L

    private val allowedMimeTypes = setOf(
        "image/jpeg", "image/png", "image/webp", "image/gif",
        "video/mp4", "video/webm", "video/quicktime"
    )

    fun supports(mimeType: String?): Boolean {
        val mime = mimeType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        return mime in allowedMimeTypes
    }

    fun extensionFor(mimeType: String): String {
        return when (mimeType.substringBefore(';').trim().lowercase()) {
            "image/jpeg" -> ".jpg"
            "image/png" -> ".png"
            "image/webp" -> ".webp"
            "image/gif" -> ".gif"
            "video/mp4" -> ".mp4"
            "video/webm" -> ".webm"
            "video/quicktime" -> ".mov"
            else -> throw IllegalArgumentException("Unsupported shared media MIME type")
        }
    }

    fun isAllowedSize(bytes: Long): Boolean = bytes in 1..MAX_FILE_BYTES

    fun isAllowedBatchSize(bytes: Long): Boolean = bytes in 1..MAX_BATCH_BYTES

    /** Verify the actual container signature; a caller-supplied MIME type is not proof of content. */
    fun hasExpectedSignature(mimeType: String, header: ByteArray, length: Int): Boolean {
        if (length !in 1..header.size) return false
        fun byteAt(index: Int): Int = header[index].toInt() and 0xff
        fun ascii(offset: Int, value: String): Boolean =
            offset >= 0 && offset + value.length <= length &&
                value.indices.all { byteAt(offset + it) == value[it].code }
        return when (mimeType.substringBefore(';').trim().lowercase()) {
            "image/jpeg" -> length >= 3 && byteAt(0) == 0xff && byteAt(1) == 0xd8 && byteAt(2) == 0xff
            "image/png" -> length >= 8 && byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a).indices.all { header[it] == byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)[it] }
            "image/webp" -> length >= 12 && ascii(0, "RIFF") && ascii(8, "WEBP")
            "image/gif" -> length >= 6 && (ascii(0, "GIF87a") || ascii(0, "GIF89a"))
            "video/mp4" -> length >= 8 && ascii(4, "ftyp")
            "video/quicktime" -> length >= 8 && ascii(4, "ftyp") &&
                (ascii(8, "qt  ") || length >= 12)
            "video/webm" -> length >= 4 && byteAt(0) == 0x1a && byteAt(1) == 0x45 &&
                byteAt(2) == 0xdf && byteAt(3) == 0xa3
            else -> false
        }
    }
}
