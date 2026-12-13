package `in`.shraddha.ai.social

import com.Lia.assistant.data.BoundedHttpResponse

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.Call
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit
import java.util.concurrent.ConcurrentHashMap

/** Resumable YouTube Data API v3 publisher. OAuth access tokens must come from a user-authorized flow. */
class YouTubeVideoPublisher(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .writeTimeout(0, TimeUnit.MILLISECONDS)
        // OAuth bearer tokens must never be forwarded to an HTTP redirect target.
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
) {
    data class Metadata(
        val title: String,
        val description: String,
        val privacyStatus: String = "private",
        val categoryId: String = "22",
        val tags: List<String> = emptyList()
    )

    data class PublishResult(val videoId: String, val watchUrl: String, val bytesUploaded: Long)
    data class UploadStatus(val nextOffset: Long, val completedVideoId: String? = null)

    private fun <T> withResponse(request: Request, block: (Response) -> T): T {
        val call = client.newCall(request)
        activeCalls.add(call)
        return try {
            call.execute().use(block)
        } finally {
            activeCalls.remove(call)
        }
    }

    /**
     * Checks a previously saved resumable session before any retry. The upload URL is a
     * bearer-like secret and must be stored only in encrypted app-private storage.
     */
    fun queryUploadStatus(
        uploadUrl: String,
        video: File,
        oauthAccessToken: String
    ): Result<UploadStatus> = runCatching {
        require(video.isFile && video.canRead() && video.length() > 0L) { "Select the original readable video file." }
        require(video.length() <= MAX_VIDEO_BYTES) { "Video exceeds the 20 GiB client safety limit." }
        require(isValidOAuthToken(oauthAccessToken)) {
            "A valid user-authorized OAuth access token is required."
        }
        require(isTrustedUploadUrl(uploadUrl)) { "Saved YouTube upload session URL is not trusted." }
        val request = Request.Builder()
            .url(uploadUrl)
            .header("Authorization", "Bearer $oauthAccessToken")
            .header("Content-Length", "0")
            .header("Content-Range", "bytes */${video.length()}")
            .put(ByteArray(0).toRequestBody("application/octet-stream".toMediaType()))
            .build()
        withResponse(request) { response ->
            when (response.code) {
                308 -> {
                    val range = response.header("Range")
                    UploadStatus(if (range.isNullOrBlank()) 0L else acceptedOffset(range, video.length()))
                }
                200, 201 -> {
                    val id = JSONObject(BoundedHttpResponse.read(response.body)).optString("id")
                    require(id.matches(Regex("[A-Za-z0-9_-]{6,64}"))) {
                        "YouTube completed the session but returned an invalid video ID."
                    }
                    UploadStatus(video.length(), id)
                }
                404, 410 -> error("YouTube upload session expired or was not found. Do not create a new upload until YouTube Studio has been checked.")
                else -> error("YouTube upload status check failed (HTTP ${response.code}). No data was resent.")
            }
        }
    }

    /** Resumes only after querying the server's acknowledged byte offset. */
    fun resume(
        uploadUrl: String,
        video: File,
        mimeType: String,
        oauthAccessToken: String,
        onProgress: (uploadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): Result<PublishResult> = runCatching {
        require(mimeType in ALLOWED_MIME_TYPES) { "Unsupported video format." }
        require(video.isFile && video.canRead() && video.length() in 1L..MAX_VIDEO_BYTES &&
            hasExpectedVideoSignature(video, mimeType)) {
            "The original video is missing, oversized or does not match its declared format."
        }
        val status = queryUploadStatus(uploadUrl, video, oauthAccessToken).getOrThrow()
        val completedId = status.completedVideoId
        if (completedId != null) {
            onProgress(video.length(), video.length())
            PublishResult(completedId, "https://www.youtube.com/watch?v=$completedId", video.length())
        } else {
            val id = uploadChunks(uploadUrl, video, mimeType, oauthAccessToken, video.length(), status.nextOffset, onProgress)
            PublishResult(id, "https://www.youtube.com/watch?v=$id", video.length())
        }
    }

    fun publish(
        video: File,
        mimeType: String,
        metadata: Metadata,
        oauthAccessToken: String,
        onProgress: (uploadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
        onSessionCreated: (uploadUrl: String) -> Unit = {}
    ): Result<PublishResult> = runCatching {
        validate(video, mimeType, metadata, oauthAccessToken)
        val total = video.length()
        val uploadUrl = initiateUpload(video, mimeType, metadata, oauthAccessToken, total)
        require(isTrustedUploadUrl(uploadUrl)) { "YouTube returned an untrusted upload destination." }
        onSessionCreated(uploadUrl)
        val videoId = uploadChunks(uploadUrl, video, mimeType, oauthAccessToken, total, 0L, onProgress)
        PublishResult(videoId, "https://www.youtube.com/watch?v=$videoId", total)
    }

    private fun validate(video: File, mimeType: String, metadata: Metadata, token: String) {
        require(video.isFile && video.canRead() && video.length() > 0L) { "Select a readable video file." }
        require(video.length() <= MAX_VIDEO_BYTES) { "Video exceeds the 20 GiB client safety limit." }
        require(mimeType in ALLOWED_MIME_TYPES) { "Unsupported video format. Use MP4, WebM or QuickTime video." }
        require(hasExpectedVideoSignature(video, mimeType)) {
            "The selected file content does not match its declared video format."
        }
        require(metadata.title.isNotBlank() && metadata.title.length <= 100 && metadata.title.none {
            it.isISOControl() || Character.getType(it.code) == Character.FORMAT.toInt()
        }) {
            "Video title must contain 1–100 safe characters."
        }
        require(metadata.description.length <= 5_000 && metadata.description.none {
            (it.isISOControl() && it.code !in setOf(10, 9)) ||
                Character.getType(it.code) == Character.FORMAT.toInt()
        }) {
            "Video description is too long or contains hidden control characters."
        }
        require(metadata.privacyStatus in setOf("private", "unlisted", "public")) { "Invalid YouTube privacy setting." }
        require(metadata.categoryId.matches(Regex("[0-9]{1,3}"))) { "Invalid YouTube category ID." }
        require(metadata.tags.size <= 30 && metadata.tags.distinct().size == metadata.tags.size &&
            metadata.tags.sumOf { it.length } <= 500 &&
            metadata.tags.all { tag ->
                tag.length in 1..100 && tag.none {
                    it.isISOControl() || Character.getType(it.code) == Character.FORMAT.toInt()
                }
            }) {
            "Video tags are invalid."
        }
        require(isValidOAuthToken(token)) { "A valid user-authorized OAuth access token is required." }
    }

    private fun initiateUpload(file: File, mimeType: String, metadata: Metadata, token: String, total: Long): String {
        val body = metadataJson(metadata).toString().toRequestBody(JSON_MEDIA_TYPE)
        val request = Request.Builder()
            .url(UPLOAD_INIT_URL)
            .header("Authorization", "Bearer $token")
            .header("X-Upload-Content-Type", mimeType)
            .header("X-Upload-Content-Length", total.toString())
            .post(body)
            .build()
        return withResponse(request) { response ->
            if (!response.isSuccessful) throw IllegalStateException("YouTube upload initialization failed (HTTP ${response.code}).")
            val location = response.header("Location") ?: throw IllegalStateException("YouTube did not return a resumable upload URL.")
            require(isTrustedUploadUrl(location)) { "YouTube returned an untrusted upload destination." }
            location
        }
    }

    private fun uploadChunks(
        uploadUrl: String,
        file: File,
        mimeType: String,
        token: String,
        total: Long,
        initialOffset: Long,
        onProgress: (Long, Long) -> Unit
    ): String {
        require(initialOffset in 0L..total) { "Saved upload offset is outside the video file." }
        require(file.isFile && file.length() == total) { "Original video changed before upload resumed." }
        val originalModifiedAt = file.lastModified()
        var offset = initialOffset
        var completedVideoId: String? = null
        RandomAccessFile(file, "r").use { input ->
            while (offset < total && completedVideoId == null) {
                require(file.isFile && file.length() == total && file.lastModified() == originalModifiedAt) {
                    "Original video changed during upload. Stop and verify the saved session before retrying."
                }
                val length = minOf(CHUNK_BYTES.toLong(), total - offset).toInt()
                val bytes = ByteArray(length)
                var nextOffset = offset + length
                try {
                    input.seek(offset)
                    input.readFully(bytes)
                    require(file.length() == total && file.lastModified() == originalModifiedAt) {
                        "Original video changed while reading an upload chunk."
                    }
                    val end = offset + length - 1
                    val body = bytes.toRequestBody(mimeType.toMediaType())
                    val request = Request.Builder()
                        .url(uploadUrl)
                        .header("Authorization", "Bearer $token")
                        .header("Content-Length", length.toString())
                        .header("Content-Range", "bytes $offset-$end/$total")
                        .put(body)
                        .build()
                    withResponse(request) { response ->
                        if (response.code == 308) {
                            val acceptedRange = response.header("Range")
                                ?: error("YouTube did not confirm the accepted byte range. Upload stopped safely; check upload status before retrying.")
                            nextOffset = nextOffsetFromRange(acceptedRange, offset, length)
                            onProgress(nextOffset, total)
                        } else if (response.code == 200 || response.code == 201) {
                            val payload = BoundedHttpResponse.read(response.body)
                            val id = JSONObject(payload).optString("id")
                            require(id.matches(Regex("[A-Za-z0-9_-]{6,64}"))) { "YouTube returned an invalid video ID." }
                            completedVideoId = id
                            onProgress(total, total)
                        } else {
                            throw IllegalStateException("YouTube upload failed at byte $offset (HTTP ${response.code}). Do not blindly retry; check the YouTube Studio upload status first.")
                        }
                    }
                } finally {
                    bytes.fill(0)
                }
                offset = nextOffset
            }
        }
        return completedVideoId
            ?: throw IllegalStateException("YouTube upload ended without a final video ID. Check YouTube Studio before retrying.")
    }

    companion object {
        private val activeCalls = ConcurrentHashMap.newKeySet<Call>()

        /** Cancel active resumable uploads during the privacy emergency stop. */
        fun emergencyStop() {
            activeCalls.toList().forEach { call -> runCatching { call.cancel() } }
        }

        private const val UPLOAD_INIT_URL = "https://www.googleapis.com/upload/youtube/v3/videos?uploadType=resumable&part=snippet,status"
        private const val CHUNK_BYTES = 8 * 1024 * 1024
        private const val MAX_VIDEO_BYTES = 20L * 1024L * 1024L * 1024L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val ALLOWED_MIME_TYPES = setOf("video/mp4", "video/webm", "video/quicktime")

        internal fun hasExpectedVideoSignature(file: File, mimeType: String): Boolean {
            val header = ByteArray(12)
            try {
                var count = 0
                FileInputStream(file).use { input ->
                    while (count < header.size) {
                        val read = input.read(header, count, header.size - count)
                        if (read < 0) break
                        count += read
                    }
                }
                fun ascii(offset: Int, value: String): Boolean =
                    offset >= 0 && offset + value.length <= count &&
                        value.indices.all { (header[offset + it].toInt() and 0xff) == value[it].code }
                return when (mimeType) {
                    "video/mp4" -> ascii(4, "ftyp")
                    "video/quicktime" -> ascii(4, "ftyp") && ascii(8, "qt  ")
                    "video/webm" -> count >= 4 && (header[0].toInt() and 0xff) == 0x1a &&
                        (header[1].toInt() and 0xff) == 0x45 && (header[2].toInt() and 0xff) == 0xdf &&
                        (header[3].toInt() and 0xff) == 0xa3
                    else -> false
                }
            } finally {
                header.fill(0)
            }
        }

        private fun isValidOAuthToken(token: String): Boolean =
            token.length in 20..8_192 && token.all { it.code in 0x21..0x7e }

        fun metadataJson(metadata: Metadata): JSONObject = JSONObject().apply {
            put("snippet", JSONObject().apply {
                put("title", metadata.title)
                put("description", metadata.description)
                put("categoryId", metadata.categoryId)
                put("tags", org.json.JSONArray(metadata.tags))
            })
            put("status", JSONObject().put("privacyStatus", metadata.privacyStatus))
        }

        fun acceptedOffset(range: String, totalBytes: Long): Long {
            require(totalBytes > 0L && range.matches(Regex("bytes=0-[0-9]+"))) {
                "YouTube returned an invalid resumable upload range."
            }
            val acceptedEnd = range.substringAfterLast('-').toLongOrNull()
                ?: error("YouTube returned an invalid resumable upload offset.")
            val next = acceptedEnd + 1L
            require(next in 1L..totalBytes) { "YouTube acknowledged bytes outside the original file." }
            return next
        }

        fun nextOffsetFromRange(range: String, currentOffset: Long, chunkLength: Int): Long {
            require(currentOffset >= 0L && chunkLength > 0) { "Invalid local upload range." }
            require(range.matches(Regex("bytes=0-[0-9]+"))) { "YouTube returned an invalid resumable upload range." }
            val acceptedEnd = range.substringAfterLast('-').toLongOrNull()
                ?: error("YouTube returned an invalid resumable upload offset.")
            val next = acceptedEnd + 1L
            require(next in (currentOffset + 1L)..(currentOffset + chunkLength.toLong())) {
                "YouTube acknowledged an unexpected upload range."
            }
            return next
        }

        fun isTrustedUploadUrl(value: String): Boolean = runCatching {
            if (value.length !in 40..4096 || value.any { it.isWhitespace() || it.isISOControl() ||
                    Character.getType(it.code) == Character.FORMAT.toInt() }) return@runCatching false
            val uri = java.net.URI(value)
            val authority = uri.rawAuthority.orEmpty()
            val query = uri.rawQuery?.split('&')?.mapNotNull { part ->
                val separator = part.indexOf('=')
                if (separator <= 0) null else part.substring(0, separator) to part.substring(separator + 1)
            }.orEmpty()
            val uploadIds = query.filter { it.first == "upload_id" }.map { it.second }
            uri.scheme == "https" && uri.host == "www.googleapis.com" &&
                (authority.equals("www.googleapis.com", true) || authority.equals("www.googleapis.com:443", true)) &&
                uri.rawUserInfo == null && uri.port in listOf(-1, 443) && uri.fragment == null &&
                uri.rawPath == "/upload/youtube/v3/videos" &&
                query.size == 2 && query.count { it.first == "uploadType" && it.second == "resumable" } == 1 &&
                uploadIds.size == 1 && uploadIds.single().matches(Regex("[A-Za-z0-9_-]{8,2048}"))
        }.getOrDefault(false)
    }
}
