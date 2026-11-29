package `in`.shraddha.ai.social

import android.content.Context
import `in`.shraddha.ai.brain.EncryptedFeatureStore
import org.json.JSONObject
import java.io.File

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
        require(YouTubeVideoPublisher.isTrustedUploadUrl(record.uploadUrl)) { "Untrusted YouTube session URL." }
        require(record.fileName.matches(Regex("shraddha_youtube_[A-Za-z0-9_-]{1,80}\\.video"))) { "Invalid pending video filename." }
        require(record.mimeType in setOf("video/mp4", "video/webm", "video/quicktime")) { "Unsupported video type." }
        require(record.totalBytes in 1L..(20L * 1024L * 1024L * 1024L)) { "Invalid pending video size." }
        require(record.title.isNotBlank() && record.title.length <= 100) { "Invalid video title." }
        require(record.description.length <= 5000 && record.tags.size <= 30) { "Pending metadata exceeds limits." }
        val json = JSONObject().apply {
            put("version", 1)
            put("uploadUrl", record.uploadUrl)
            put("fileName", record.fileName)
            put("mimeType", record.mimeType)
            put("totalBytes", record.totalBytes)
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
        val json = JSONObject(raw)
        require(json.optInt("version") == 1) { "Unsupported pending upload recovery record." }
        val tagsJson = json.getJSONArray("tags")
        val tags = (0 until tagsJson.length()).map { tagsJson.getString(it) }
        YouTubePendingUpload(
            uploadUrl = json.getString("uploadUrl"),
            fileName = json.getString("fileName"),
            mimeType = json.getString("mimeType"),
            totalBytes = json.getLong("totalBytes"),
            title = json.getString("title"),
            description = json.getString("description"),
            privacyStatus = json.getString("privacyStatus"),
            tags = tags
        ).also { record ->
            require(YouTubeVideoPublisher.isTrustedUploadUrl(record.uploadUrl))
            require(record.fileName.matches(Regex("shraddha_youtube_[A-Za-z0-9_-]{1,80}\\.video")))
            require(record.mimeType in setOf("video/mp4", "video/webm", "video/quicktime"))
            require(record.totalBytes > 0L)
        }
    }

    fun pendingFile(record: YouTubePendingUpload): File? {
        val file = File(appContext.filesDir, record.fileName)
        return file.takeIf { it.isFile && it.canRead() && it.length() == record.totalBytes }
    }

    fun clear(deleteVideo: Boolean = true): Boolean {
        val old = load().getOrNull()
        val removed = store.remove(recordKey)
        if (deleteVideo && old != null) File(appContext.filesDir, old.fileName).delete()
        return removed
    }
}
