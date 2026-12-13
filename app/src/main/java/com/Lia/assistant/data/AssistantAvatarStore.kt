package com.Lia.assistant.data

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.UUID

/** Private fallback storage for profile media when a document provider cannot persist URI grants. */
object AssistantAvatarStore {
    const val MAX_AVATAR_BYTES = 200L * 1024L * 1024L
    private const val DIRECTORY = "assistant-avatar"

    fun copyToPrivateStorage(context: Context, source: Uri): Result<Uri> = runCatching {
        require(source.scheme == "content") { "Choose an image or video from the Android file picker." }
        val mime = context.contentResolver.getType(source)?.lowercase(Locale.ROOT).orEmpty()
        val extension = when (mime) {
            "image/jpeg" -> "jpg"
            "image/png" -> "png"
            "image/gif" -> "gif"
            "image/webp" -> "webp"
            "image/heic" -> "heic"
            "image/heif" -> "heif"
            "image/avif" -> "avif"
            "image/bmp" -> "bmp"
            "image/tiff" -> "tiff"
            "video/mp4" -> "mp4"
            "video/webm" -> "webm"
            "video/3gpp" -> "3gp"
            "video/quicktime" -> "mov"
            else -> error("Unsupported avatar media type. Choose an image or video.")
        }
        val folder = File(context.applicationContext.filesDir, DIRECTORY)
        check(folder.exists() || folder.mkdirs()) { "Private avatar storage could not be created." }
        check(folder.isDirectory) { "Private avatar storage is unavailable." }
        val declaredSize = context.contentResolver.openAssetFileDescriptor(source, "r")?.use { it.length } ?: -1L
        require(declaredSize == -1L || declaredSize in 1L..MAX_AVATAR_BYTES) {
            "Avatar media must be between 1 byte and 200 MiB."
        }
        val temporary = File.createTempFile("avatar-", ".part", folder)
        try {
            val input = context.contentResolver.openInputStream(source)
                ?: error("The selected avatar media could not be opened.")
            input.use { stream ->
                FileOutputStream(temporary).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var copied = 0L
                    try {
                        while (true) {
                            val count = stream.read(buffer)
                            if (count < 0) break
                            copied += count.toLong()
                            require(copied <= MAX_AVATAR_BYTES) {
                                "Avatar media exceeds the 200 MiB private-storage limit."
                            }
                            output.write(buffer, 0, count)
                        }
                        require(copied > 0L) { "The selected avatar media is empty." }
                        output.flush()
                        output.fd.sync()
                    } finally {
                        buffer.fill(0)
                    }
                }
            }
            val destination = File(folder, "avatar-${UUID.randomUUID()}.$extension")
            check(temporary.renameTo(destination)) { "The private avatar copy could not be finalized." }
            Uri.fromFile(destination)
        } catch (error: Throwable) {
            temporary.delete()
            throw error
        }
    }

    /** Deletes only media created by this store; never deletes a user-selected external document. */
    fun deleteOwnedCopy(context: Context, rawUri: String?) {
        if (rawUri.isNullOrBlank()) return
        runCatching {
            val uri = Uri.parse(rawUri)
            if (uri.scheme != "file") return@runCatching
            val folder = File(context.applicationContext.filesDir, DIRECTORY).canonicalFile
            val file = File(uri.path ?: return@runCatching).canonicalFile
            if (file.parentFile == folder && file.name.startsWith("avatar-")) file.delete()
        }
    }
}
