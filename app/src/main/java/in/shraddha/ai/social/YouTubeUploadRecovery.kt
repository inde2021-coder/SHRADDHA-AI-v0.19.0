package `in`.shraddha.ai.social

import android.content.Context
import `in`.shraddha.ai.brain.EncryptedFeatureStore
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

/**
 * Device-local recovery record for a YouTube resumable upload.
 * The session URL is a secret and is encrypted with Android Keystore-backed storage.
 * OAuth access tokens are deliberately never persisted.
 */
data class YouTubePendingUpload(
    val uploadUrl: String,
    val fileName: String,
    val mimeType: String,
    val totalBytes: Long,
    val sha256: String,
    val title: String,
    val description: String,
    val privacyStatus: String,
    val tags: List<String>
)

class YouTubeUploadRecovery(context: Context) {
    private val appContext = context.applicationContext
    private val store = EncryptedFeatureStore(appContext)
    private val recordKey = "youtube.upload.pending.v1"

    fun save(record: YouTubePendingUpload): Result<Unit> = runCatching {
        validateRecord(record)
        val json = JSONObject().apply {
            put("version", 1)
            put("uploadUrl", record.uploadUrl)
            put("fileName", record.fileName)
            put("mimeType", record.mimeType)
            put("totalBytes", record.totalBytes)
            put("sha256", record.sha256)
            put("title", record.title)
            put("description", record.description)
            put("privacyStatus", record.privacyStatus)
            put("tags", org.json.JSONArray(record.tags))
        }.toString()
        store.put(recordKey, json).getOrThrow()
    }

    fun load(): Result<YouTubePendingUpload?> = runCatching {
        val raw = store.get(recordKey).getOrThrow()
        if (raw.isBlank()) return@runCatching null
        require(raw.length <= 16_000) { "Pending upload recovery record exceeds the safe size limit." }
        val json = JSONObject(raw)
        require(json.optInt("version") == 1) { "Unsupported pending upload recovery record." }
        val tagsJson = json.getJSONArray("tags")
        require(tagsJson.length() <= 30) { "Pending upload recovery contains too many tags." }
        val tags = (0 until tagsJson.length()).map { tagsJson.getString(it) }
        YouTubePendingUpload(
            uploadUrl = json.getString("uploadUrl"),
            fileName = json.getString("fileName"),
            mimeType = json.getString("mimeType"),
            totalBytes = json.getLong("totalBytes"),
            sha256 = json.getString("sha256"),
            title = json.getString("title"),
            description = json.getString("description"),
            privacyStatus = json.getString("privacyStatus"),
            tags = tags
        ).also(::validateRecord)
    }

    private fun validateRecord(record: YouTubePendingUpload) {
        require(YouTubeVideoPublisher.isTrustedUploadUrl(record.uploadUrl)) {
            "Untrusted YouTube session URL."
        }
        require(record.fileName.matches(Regex("shraddha_youtube_[A-Za-z0-9_-]{1,80}\\.video"))) {
            "Invalid pending video filename."
        }
        require(record.mimeType in setOf("video/mp4", "video/webm", "video/quicktime")) {
            "Unsupported video type."
        }
        require(record.totalBytes in 1L..(20L * 1024L * 1024L * 1024L)) {
            "Invalid pending video size."
        }
        require(record.sha256.matches(Regex("[a-f0-9]{64}"))) {
            "Invalid pending video fingerprint."
        }
        require(record.title.isNotBlank() && record.title.length <= 100 && record.title.none {
            it.isISOControl() || Character.getType(it.code) == Character.FORMAT.toInt()
        }) { "Invalid video title." }
        require(record.description.length <= 5000 && record.description.none {
            (it.isISOControl() && it.code !in setOf(10, 9)) ||
                Character.getType(it.code) == Character.FORMAT.toInt()
        }) { "Pending video description exceeds limits or contains hidden control characters." }
        require(record.privacyStatus in setOf("private", "unlisted", "public")) {
            "Invalid YouTube privacy setting."
        }
        require(record.tags.size <= 30 && record.tags.distinct().size == record.tags.size &&
            record.tags.sumOf { it.length } <= 500 &&
            record.tags.all { tag ->
                tag.isNotBlank() && tag.length <= 100 &&
                    tag.none { it.isISOControl() || Character.getType(it.code) == Character.FORMAT.toInt() }
            }) {
            "Pending video tags are invalid or exceed limits."
        }
    }

    fun pendingFile(record: YouTubePendingUpload): File? = runCatching {
        validateRecord(record)
        val root = appContext.filesDir.canonicalFile
        val file = File(root, record.fileName).canonicalFile
        require(file.parentFile == root && file.name.startsWith("shraddha_youtube_")) {
            "Pending video file is outside the private app storage directory."
        }
        file.takeIf { it.isFile && it.canRead() && it.length() == record.totalBytes }
    }.getOrNull()

    companion object {
        /** Stream the source file into SHA-256 without loading the video into memory. */
        fun fingerprint(file: File): String {
            require(file.isFile && file.canRead() && file.length() > 0L) { "Original video is missing or unreadable." }
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { input ->
                val buffer = ByteArray(256 * 1024)
                try {
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        digest.update(buffer, 0, count)
                    }
                } finally {
                    buffer.fill(0)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        fun verifyFile(file: File, record: YouTubePendingUpload): Result<Unit> = runCatching {
            require(file.isFile && file.canRead() && file.length() == record.totalBytes) {
                "Original video is missing or its size has changed."
            }
            require(fingerprint(file) == record.sha256) {
                "Original video content changed after the upload was started. Resume was blocked to avoid corrupting the YouTube upload."
            }
        }
    }

    fun clear(deleteVideo: Boolean = true): Boolean {
        // Do not discard recovery metadata when it cannot be decrypted.
        val old = load().getOrThrow()
        if (!store.remove(recordKey)) return false
        if (deleteVideo && old != null) {
            val root = appContext.filesDir.canonicalFile
            val file = File(root, old.fileName).canonicalFile
            if (file.parentFile != root || (file.exists() && !file.delete())) {
                // Restore the recovery record if the source file could not be safely removed.
                save(old)
                return false
            }
        }
        return true
    }
}
