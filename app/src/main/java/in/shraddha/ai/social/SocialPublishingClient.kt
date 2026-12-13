package `in`.shraddha.ai.social

import android.content.Context
import com.Lia.assistant.agent.social.SharedMediaPolicy
import com.Lia.assistant.data.VoiceGatewaySettings
import com.Lia.assistant.data.BoundedHttpResponse
import `in`.shraddha.ai.future.safeBackgroundAgentError
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageMetadata
import com.google.firebase.storage.UploadTask
import android.net.Uri
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.UUID
import java.io.File
import java.io.FileInputStream
import java.io.ByteArrayInputStream
import java.io.SequenceInputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.ConcurrentHashMap

private class WipingByteArrayOutputStream : ByteArrayOutputStream() {
    fun wipe() {
        buf.fill(0)
        reset()
    }
}

private const val MAX_SOCIAL_MEDIA_BYTES = 100L * 1024L * 1024L
private const val PENDING_MANUAL_REVIEW_KEY = "pending_manual_review"

internal fun validateSocialGatewayToken(value: String): String {
    require(value.length in 16..512 && value.all { it.code in 0x21..0x7e }) {
        "Secure social gateway session is invalid. Sign in again."
    }
    return value
}

internal fun isAllowedSocialGatewayMethod(path: String, methodGet: Boolean): Boolean = when (path) {
    "/api/social/schedule/list", "/api/social/x/oauth/status" -> methodGet
    "/api/social/publish", "/api/social/schedule", "/api/social/schedule/cancel",
    "/api/social/x/oauth/start", "/api/social/x/oauth/disconnect" -> !methodGet
    else -> false
}

internal fun validateXAuthorizationUrl(value: String, expectedGatewayBaseUrl: String): String {
    require(value.length in 80..4096 && value.none {
        it.isWhitespace() || it.isISOControl() ||
            Character.getType(it.code) == Character.FORMAT.toInt() || it == '\\'
    }) { "The gateway returned an unexpected X authorization URL." }
    val uri = java.net.URI(value)
    require(uri.scheme == "https" && uri.host in setOf("twitter.com", "x.com") &&
        uri.rawUserInfo == null && uri.port in listOf(-1, 443) &&
        (uri.rawAuthority.equals(uri.host, true) || uri.rawAuthority.equals("${uri.host}:443", true)) &&
        uri.rawPath == "/i/oauth2/authorize" && uri.fragment == null
    ) { "The gateway returned an unexpected X authorization URL." }
    val params = uri.rawQuery?.split('&')?.map { part ->
        val separator = part.indexOf('=')
        require(separator > 0) { "The gateway returned an invalid X authorization query." }
        part.substring(0, separator) to part.substring(separator + 1)
    }.orEmpty()
    val allowed = setOf(
        "response_type", "client_id", "redirect_uri", "scope",
        "state", "code_challenge", "code_challenge_method"
    )
    require(params.size == allowed.size && params.map { it.first }.toSet() == allowed &&
        params.all { it.second.isNotBlank() }
    ) { "The gateway returned an invalid X authorization query." }
    val decoded = params.associate { (name, raw) ->
        name to java.net.URLDecoder.decode(raw, Charsets.UTF_8.name())
    }
    val callback = java.net.URI(decoded.getValue("redirect_uri"))
    val expectedGateway = java.net.URI(VoiceGatewaySettings.validateBaseUrl(expectedGatewayBaseUrl))
    val callbackHost = callback.host.orEmpty().lowercase()
    val blockedSuffixes = setOf(".localhost", ".local", ".internal", ".lan", ".home", ".test", ".invalid", ".example")
    val scopes = decoded.getValue("scope").split(' ').filter { it.isNotBlank() }
    require(decoded.getValue("response_type") == "code" &&
        decoded.getValue("code_challenge_method") == "S256" &&
        decoded.getValue("state").matches(Regex("[A-Za-z0-9_-]{32,128}")) &&
        decoded.getValue("code_challenge").matches(Regex("[A-Za-z0-9_-]{43}")) &&
        decoded.getValue("client_id").matches(Regex("[A-Za-z0-9._-]{8,256}")) &&
        scopes.toSet() == setOf("tweet.read", "tweet.write", "users.read", "media.write", "offline.access") &&
        scopes.size == 5 &&
        callback.scheme == "https" && callback.rawUserInfo == null &&
        callbackHost == expectedGateway.host.orEmpty().lowercase() &&
        callback.port in listOf(-1, 443) && callback.query == null && callback.fragment == null &&
        callback.rawPath == "/api/social/x/oauth/callback" &&
        callbackHost.contains('.') && !callbackHost.endsWith('.') &&
        !callbackHost.startsWith("[") && !callbackHost.matches(Regex("[0-9.]+")) &&
        blockedSuffixes.none { callbackHost.endsWith(it) } &&
        (callback.rawAuthority.equals(callback.host, true) ||
            callback.rawAuthority.equals("${callback.host}:443", true))
    ) { "The gateway returned an invalid X authorization query." }
    return value
}

private fun hasValidMediaSignature(mimeType: String, bytes: ByteArray): Boolean {
    val header = bytes.copyOfRange(0, minOf(12, bytes.size))
    return try {
        SharedMediaPolicy.hasExpectedSignature(mimeType, header, header.size)
    } finally {
        header.fill(0)
    }
}

private fun hasValidMediaSignature(file: File, mimeType: String): Boolean {
    val header = ByteArray(12)
    return try {
        var count = 0
        FileInputStream(file).use { input ->
            while (count < header.size) {
                val read = input.read(header, count, header.size - count)
                if (read < 0) break
                count += read
            }
        }
        SharedMediaPolicy.hasExpectedSignature(mimeType, header, count)
    } finally {
        header.fill(0)
    }
}

/** Shared-file entry points accept only files created by the hardened Android share receiver. */
private fun requireTrustedSharedInboxFile(context: Context, file: File, maxBytes: Long) {
    val canonicalRoot = File(context.filesDir, "SharedInbox").canonicalFile
    val canonical = file.canonicalFile
    require(canonicalRoot.name == "SharedInbox" &&
        canonical.parentFile == canonicalRoot &&
        canonical.name.startsWith("share_") &&
        canonical.isFile && canonical.canRead() &&
        canonical.length() in 1L..maxBytes &&
        canonical.extension.lowercase() in setOf("jpg", "png", "webp", "gif", "mp4", "webm", "mov")) {
        "Choose a media file imported through Shraddha AI's private share inbox."
    }
}

class SocialPublishRequestException(message: String, val requiresManualReview: Boolean) : IOException(message)

/** Enforces the media cap even for SAF providers that report an unknown descriptor length. */
internal class BoundedMediaInputStream(input: InputStream, private val maxBytes: Long) : FilterInputStream(input) {
    private var consumed = 0L

    override fun read(): Int {
        val value = super.read()
        if (value >= 0) {
            consumed++
            if (consumed > maxBytes) throw IOException("Social media uploads are limited to 100 MiB.")
        }
        return value
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val allowed = minOf(length.toLong(), maxBytes - consumed + 1L).coerceAtLeast(1L).toInt()
        val count = super.read(buffer, offset, allowed)
        if (count > 0) {
            consumed += count
            if (consumed > maxBytes) throw IOException("Social media uploads are limited to 100 MiB.")
        }
        return count
    }
}


object SocialPublishingClient {
    private val firebaseSessionMutex = Mutex()
    private val activeStorageUploads = ConcurrentHashMap.newKeySet<UploadTask>()
    private val http = OkHttpClient.Builder()
        // Social requests carry the short-lived password session. Reject redirects rather
        // than forwarding that credential to a different origin.
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(75, TimeUnit.SECONDS)
        .build()

    /** Cancel in-flight social requests and private-media uploads during the privacy emergency stop. */
    fun emergencyStop() {
        http.dispatcher.cancelAll()
        activeStorageUploads.toList().forEach { task -> runCatching { task.cancel() } }
        http.connectionPool.evictAll()
    }

    /**
     * Exchanges the app's short-lived password session for a Firebase custom token.
     * This is a service identity bridge, not Google/Gmail sign-in; the UID is derived
     * server-side from the authenticated Shraddha password account.
     */
    private suspend fun ensurePasswordLinkedFirebaseUser(context: Context) = firebaseSessionMutex.withLock {
        val config = VoiceGatewaySettings.get(context)
        require(config.readError == null) { config.readError ?: "Encrypted backend settings could not be read." }
        val trustedToken = validateSocialGatewayToken(config.gatewayToken)
        val trustedBaseUrl = VoiceGatewaySettings.validateBaseUrl(config.baseUrl)
        val request = Request.Builder()
            .url(trustedBaseUrl + "/api/auth/firebase-custom-token")
            .header("Authorization", "Bearer " + trustedToken)
            .post("{}".toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        val tokenResponse = withContext(Dispatchers.IO) {
            http.newCall(request).execute().use { response ->
                val raw = BoundedHttpResponse.read(response.body)
                if (!response.isSuccessful) {
                    val message = runCatching { JSONObject(raw).optString("error") }.getOrDefault("")
                    throw IllegalStateException(
                        message.takeIf { it.isNotBlank() }?.let { safeBackgroundAgentError(IllegalStateException(it)) }
                            ?: "Secure media account setup failed (HTTP ${response.code})."
                    )
                }
                JSONObject(raw).let { body ->
                    val token = body.getString("customToken")
                    val expectedUid = body.getString("uid")
                    require(token.length in 32..4096 && expectedUid.matches(Regex("[A-Za-z0-9_-]{1,128}"))) {
                        "Backend returned an invalid password-linked media identity."
                    }
                    token to expectedUid
                }
            }
        }
        val user = FirebaseAuth.getInstance().signInWithCustomToken(tokenResponse.first).await().user
            ?: error("The password-linked media account could not be opened.")
        if (user.uid != tokenResponse.second) {
            FirebaseAuth.getInstance().signOut()
            error("The password-linked media identity did not match the authenticated account.")
        }
        user
    }

    /** Uploads selected media to the password-linked private Storage folder and returns its HTTPS URL for Meta fetch. */
    suspend fun uploadMedia(context: Context, uri: Uri, platform: String, mediaKind: String): String = withContext(Dispatchers.IO) {
        val user = ensurePasswordLinkedFirebaseUser(context)
        require(platform == "instagram" || platform == "facebook") { "Media URL upload is supported only for Instagram and Facebook Pages." }
        val normalizedKind = mediaKind.trim().lowercase()
        val supportedKinds = if (platform == "instagram") {
            setOf("image", "reel", "story_image", "story_video")
        } else {
            setOf("image", "video")
        }
        require(normalizedKind in supportedKinds) { "Choose a supported image, video, Reel or Story type for this platform." }
        val mime = context.contentResolver.getType(uri)?.lowercase() ?: error("The selected file has no recognized MIME type.")
        val video = normalizedKind in setOf("video", "reel", "story_video")
        val allowed = if (video) setOf("video/mp4") else setOf("image/jpeg", "image/png", "image/webp")
        require(mime in allowed) { if (video) "Choose an MP4 video for this post." else "Choose a JPEG, PNG or WebP image for this post." }
        val measuredSize = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        require(measuredSize == -1L || measuredSize in 1L..MAX_SOCIAL_MEDIA_BYTES) {
            "Social media uploads must be between 1 byte and 100 MiB."
        }
        val mediaId = UUID.randomUUID().toString().replace("-", "")
        val metadata = StorageMetadata.Builder().setContentType(mime)
            .setCustomMetadata("ownerUid", user.uid).setCustomMetadata("purpose", "social-publishing").build()
        val ref = FirebaseStorage.getInstance().reference.child("social-media/${user.uid}/$mediaId")
        try {
            val input = context.contentResolver.openInputStream(uri) ?: error("The selected media file could not be opened.")
            input.use { source ->
                val header = ByteArray(12)
                try {
                    var headerSize = 0
                    while (headerSize < header.size) {
                        val count = source.read(header, headerSize, header.size - headerSize)
                        if (count < 0) break
                        if (count == 0) {
                            val single = source.read()
                            if (single < 0) break
                            header[headerSize++] = single.toByte()
                        } else {
                            headerSize += count
                        }
                    }
                    require(SharedMediaPolicy.hasExpectedSignature(mime, header, headerSize)) {
                        "The selected file content does not match its declared media type."
                    }
                    val combined = SequenceInputStream(ByteArrayInputStream(header, 0, headerSize), source)
                    val upload = ref.putStream(BoundedMediaInputStream(combined, MAX_SOCIAL_MEDIA_BYTES), metadata)
                    activeStorageUploads.add(upload)
                    try {
                        upload.await()
                    } finally {
                        activeStorageUploads.remove(upload)
                    }
                } finally {
                    header.fill(0)
                }
            }
            // Keep the object after a successful upload: Meta fetches the URL asynchronously.
            ref.downloadUrl.await().toString()
        } catch (error: Throwable) {
            // Failed/cancelled uploads must not leave inaccessible partial media in Storage.
            withContext(NonCancellable + Dispatchers.IO) {
                runCatching { ref.delete().await() }
            }
            throw error
        }
    }

    /** Encodes bounded Telegram/Mastodon media for the backend's validated 8 MiB upload path. */
    suspend fun encodeBinaryMedia(context: Context, uri: Uri, platform: String, mediaKind: String): JSONObject = withContext(Dispatchers.IO) {
        require(platform in setOf("telegram", "mastodon", "x")) { "Binary media is supported only for Telegram, Mastodon and X." }
        val mime = context.contentResolver.getType(uri)?.lowercase() ?: error("The selected file has no recognized MIME type.")
        val allowed = when (platform) {
            "telegram" -> if (mediaKind == "image") setOf("image/jpeg", "image/png") else if (mediaKind == "video") setOf("video/mp4") else emptySet()
            "mastodon" -> if (mediaKind == "image") setOf("image/jpeg", "image/png", "image/webp") else if (mediaKind == "video") setOf("video/mp4", "video/quicktime") else emptySet()
            "x" -> when (mediaKind) {
                "image" -> setOf("image/jpeg", "image/png")
                "video" -> setOf("video/mp4")
                "gif" -> setOf("image/gif")
                else -> emptySet()
            }
            else -> emptySet()
        }
        require(mime in allowed) { "Choose a supported image or video file." }
        val declaredSize = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        require(declaredSize <= 8L * 1024L * 1024L) { "X, Telegram and Mastodon media uploads are limited to 8 MiB." }
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val output = WipingByteArrayOutputStream()
            val buffer = ByteArray(8192)
            try {
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (count == 0) {
                        val single = input.read()
                        if (single < 0) break
                        require(output.size() + 1 <= 8 * 1024 * 1024) { "Telegram and Mastodon media uploads are limited to 8 MiB." }
                        output.write(single)
                        continue
                    }
                    require(output.size() + count <= 8 * 1024 * 1024) { "Telegram and Mastodon media uploads are limited to 8 MiB." }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            } finally {
                buffer.fill(0)
                output.wipe()
            }
        } ?: error("The selected media file could not be read.")
        require(bytes.isNotEmpty()) { "The selected media file is empty." }
        val extension = when (mime) {
            "image/jpeg" -> "jpg"
            "image/png" -> "png"
            "image/webp" -> "webp"
            "video/mp4" -> "mp4"
            "video/quicktime" -> "mov"
            "image/gif" -> "gif"
            else -> error("Unsupported media type.")
        }
        require(hasValidMediaSignature(mime, bytes)) {
            "The selected file content does not match its declared media type."
        }
        val encoded = try { Base64.encodeToString(bytes, Base64.NO_WRAP) } finally { bytes.fill(0) }
        JSONObject()
            .put("mediaBase64", encoded)
            .put("mimeType", mime)
            .put("fileName", "shraddha-upload.$extension")
    }

    private fun mimeTypeForSharedFile(file: File): String = when (file.extension.lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "mp4" -> "video/mp4"
        "mov" -> "video/quicktime"
        else -> error("This shared file format is not supported by the selected social platform.")
    }

    /** Upload a file already copied into the private share inbox to the owner's Firebase Storage. */
    suspend fun uploadSharedMediaFile(context: Context, file: File, platform: String, mediaKind: String): String = withContext(Dispatchers.IO) {
        val user = ensurePasswordLinkedFirebaseUser(context)
        require(platform == "instagram" || platform == "facebook") { "Public media URL upload is supported only for Instagram and Facebook Pages." }
        requireTrustedSharedInboxFile(context, file, MAX_SOCIAL_MEDIA_BYTES)
        val normalizedKind = mediaKind.trim().lowercase()
        val supportedKinds = if (platform == "instagram") {
            setOf("image", "reel", "story_image", "story_video")
        } else {
            setOf("image", "video")
        }
        require(normalizedKind in supportedKinds) { "Choose a supported image, video, Reel or Story type for this platform." }
        val mime = mimeTypeForSharedFile(file)
        require(hasValidMediaSignature(file, mime)) {
            "The shared file content does not match its declared media type."
        }
        val video = normalizedKind in setOf("video", "reel", "story_video")
        val allowed = if (video) setOf("video/mp4") else setOf("image/jpeg", "image/png", "image/webp")
        require(mime in allowed) { "The shared file type does not match the selected post media type." }
        val mediaId = UUID.randomUUID().toString().replace("-", "")
        val metadata = StorageMetadata.Builder().setContentType(mime)
            .setCustomMetadata("ownerUid", user.uid).setCustomMetadata("purpose", "social-publishing").build()
        val ref = FirebaseStorage.getInstance().reference.child("social-media/${user.uid}/$mediaId")
        try {
            val upload = ref.putFile(Uri.fromFile(file), metadata)
            activeStorageUploads.add(upload)
            try {
                upload.await()
            } finally {
                activeStorageUploads.remove(upload)
            }
            // Keep successful uploads: the social provider fetches the URL asynchronously.
            ref.downloadUrl.await().toString()
        } catch (error: Throwable) {
            // Failed/cancelled uploads must not leave private orphaned objects behind.
            withContext(NonCancellable + Dispatchers.IO) {
                runCatching { ref.delete().await() }
            }
            throw error
        }
    }

    /** Prepare a bounded shared inbox file for Telegram/Mastodon binary publishing. */
    suspend fun encodeSharedBinaryMediaFile(context: Context, file: File, platform: String, mediaKind: String): JSONObject = withContext(Dispatchers.IO) {
        require(platform in setOf("telegram", "mastodon", "x")) { "Binary media is supported only for Telegram, Mastodon and X." }
        requireTrustedSharedInboxFile(context, file, 8L * 1024L * 1024L)
        val mime = mimeTypeForSharedFile(file)
        require(hasValidMediaSignature(file, mime)) {
            "The shared file content does not match its declared media type."
        }
        val allowed = when (platform) {
            "telegram" -> if (mediaKind == "image") setOf("image/jpeg", "image/png") else if (mediaKind == "video") setOf("video/mp4") else emptySet()
            "mastodon" -> if (mediaKind == "image") setOf("image/jpeg", "image/png", "image/webp") else if (mediaKind == "video") setOf("video/mp4", "video/quicktime") else emptySet()
            else -> when (mediaKind) {
                "image" -> setOf("image/jpeg", "image/png")
                "video" -> setOf("video/mp4")
                "gif" -> setOf("image/gif")
                else -> emptySet()
            }
        }
        require(mime in allowed) { "The shared file type is not supported for this platform and media type." }
        val bytes = file.inputStream().use { input ->
            val output = WipingByteArrayOutputStream()
            val buffer = ByteArray(8192)
            try {
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (count == 0) {
                        val single = input.read()
                        if (single < 0) break
                        require(output.size() + 1 <= 8 * 1024 * 1024) { "Telegram and Mastodon media uploads are limited to 8 MiB." }
                        output.write(single)
                        continue
                    }
                    require(output.size() + count <= 8 * 1024 * 1024) { "Telegram and Mastodon media uploads are limited to 8 MiB." }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            } finally {
                buffer.fill(0)
                output.wipe()
            }
        }
        val extension = when (mime) {
            "image/jpeg" -> "jpg"
            "image/png" -> "png"
            "image/webp" -> "webp"
            "video/mp4" -> "mp4"
            "video/quicktime" -> "mov"
            "image/gif" -> "gif"
            else -> error("Unsupported shared media type.")
        }
        require(hasValidMediaSignature(mime, bytes)) {
            "The shared file content does not match its declared media type."
        }
        val encoded = try { Base64.encodeToString(bytes, Base64.NO_WRAP) } finally { bytes.fill(0) }
        JSONObject().put("mediaBase64", encoded).put("mimeType", mime).put("fileName", file.name.take(100).ifBlank { "shraddha-upload.$extension" })
    }

    private fun publishFingerprint(
        platform: String, text: String, mediaKind: String?, mediaUrl: String?,
        mediaBase64: String?, mimeType: String?, fileName: String?
    ): String {
        val mediaDigest = mediaBase64?.let {
            MessageDigest.getInstance("SHA-256").digest(it.toByteArray(Charsets.UTF_8))
                .joinToString("") { byte -> "%02x".format(byte) }
        }.orEmpty()
        val identity = listOf(platform, text, mediaKind.orEmpty(), mediaUrl.orEmpty(), mediaDigest, mimeType.orEmpty(), fileName.orEmpty())
            .joinToString("\u0000")
        return MessageDigest.getInstance("SHA-256")
            .digest(identity.toByteArray(Charsets.UTF_8)).joinToString("") { byte -> "%02x".format(byte) }
    }

    private fun stablePublishRequestId(
        context: Context, platform: String, text: String, mediaKind: String?,
        mediaUrl: String?, mediaBase64: String?, mimeType: String?, fileName: String?
    ): String {
        val fingerprint = publishFingerprint(platform, text, mediaKind, mediaUrl, mediaBase64, mimeType, fileName)
        val preferences = context.getSharedPreferences("social_publish_replay_guard", Context.MODE_PRIVATE)
        val key = "request_$fingerprint"
        synchronized(SocialPublishingClient) {
            val existing = preferences.getString(key, null)
            if (!existing.isNullOrBlank()) return existing
            val created = UUID.randomUUID().toString().replace("-", "")
            check(preferences.edit().putString(key, created).commit()) {
                "Could not save the social publish request ID safely; no post was submitted."
            }
            return created
        }
    }

    /** Clear only after the user manually checked the provider account for an existing post. */
    fun clearUncertainPublishRequest(
        context: Context, platform: String, text: String, mediaKind: String?,
        mediaUrl: String?, mediaBase64: String?, mimeType: String?, fileName: String?
    ): Boolean {
        val fingerprint = publishFingerprint(platform, text, mediaKind, mediaUrl, mediaBase64, mimeType, fileName)
        val preferences = context.getSharedPreferences("social_publish_replay_guard", Context.MODE_PRIVATE)
        synchronized(SocialPublishingClient) {
            val rawPending = preferences.getString(PENDING_MANUAL_REVIEW_KEY, null)
            val editor = preferences.edit().remove("request_$fingerprint")
            if (!rawPending.isNullOrBlank()) {
                val pending = runCatching { JSONObject(rawPending) }.getOrNull() ?: return false
                if (pending.optString("fingerprint") != fingerprint) return false
                editor.remove(PENDING_MANUAL_REVIEW_KEY)
            }
            return editor.commit()
        }
    }

    fun pendingManualReviewPlatform(context: Context): String? {
        val preferences = context.getSharedPreferences("social_publish_replay_guard", Context.MODE_PRIVATE)
        val raw = preferences.getString(PENDING_MANUAL_REVIEW_KEY, null) ?: return null
        val record = runCatching { JSONObject(raw) }.getOrNull() ?: return "unknown platform"
        return record.optString("platform").takeIf { it.matches(Regex("[a-z]{1,16}")) } ?: "unknown platform"
    }

    /** Clears the one persisted in-flight publish only after the user confirms account inspection. */
    fun clearPersistedUncertainPublishRequest(context: Context): Boolean {
        val preferences = context.getSharedPreferences("social_publish_replay_guard", Context.MODE_PRIVATE)
        synchronized(SocialPublishingClient) {
            val raw = preferences.getString(PENDING_MANUAL_REVIEW_KEY, null) ?: return false
            val record = runCatching { JSONObject(raw) }.getOrNull() ?: return false
            val fingerprint = record.optString("fingerprint")
            val requestId = record.optString("requestId")
            if (!fingerprint.matches(Regex("[a-f0-9]{64}")) ||
                !requestId.matches(Regex("[A-Za-z0-9_-]{16,80}"))) return false
            return preferences.edit()
                .remove("request_$fingerprint")
                .remove(PENDING_MANUAL_REVIEW_KEY)
                .commit()
        }
    }


    private fun clearPendingManualReview(context: Context, requestId: String) {
        val preferences = context.getSharedPreferences("social_publish_replay_guard", Context.MODE_PRIVATE)
        synchronized(SocialPublishingClient) {
            val raw = preferences.getString(PENDING_MANUAL_REVIEW_KEY, null) ?: return
            val record = runCatching { JSONObject(raw) }.getOrNull() ?: return
            if (record.optString("requestId") == requestId) {
                if (!preferences.edit().remove(PENDING_MANUAL_REVIEW_KEY).commit()) {
                    throw SocialPublishRequestException(
                        "The provider response was received, but the local manual-review guard could not be cleared. Inspect the platform before retrying.",
                        requiresManualReview = true
                    )
                }
            }
        }
    }

    private fun clearStablePublishRequestId(context: Context, requestId: String) {
        val preferences = context.getSharedPreferences("social_publish_replay_guard", Context.MODE_PRIVATE)
        synchronized(SocialPublishingClient) {
            val editor = preferences.edit()
            for ((key, value) in preferences.all) {
                if (key.startsWith("request_") && value == requestId) editor.remove(key)
            }
            if (!editor.commit()) {
                throw SocialPublishRequestException(
                    "The provider accepted this post, but its local replay key could not be cleared. Inspect the platform before any retry.",
                    requiresManualReview = true
                )
            }
        }
    }

    suspend fun publish(context: Context, platform: String, text: String, mediaKind: String? = null, mediaUrl: String? = null, mediaBase64: String? = null, mimeType: String? = null, fileName: String? = null, requestId: String? = null): JSONObject {
        return withContext(Dispatchers.IO) {
            val fingerprint = publishFingerprint(platform, text, mediaKind, mediaUrl, mediaBase64, mimeType, fileName)
            val preferences = context.getSharedPreferences("social_publish_replay_guard", Context.MODE_PRIVATE)
            val stableRequestId = synchronized(SocialPublishingClient) {
                if (!preferences.getString(PENDING_MANUAL_REVIEW_KEY, null).isNullOrBlank()) {
                    val blockedPlatform = pendingManualReviewPlatform(context) ?: "another"
                    throw SocialPublishRequestException(
                        "A previous $blockedPlatform publish outcome requires manual account inspection before any new post can be sent.",
                        requiresManualReview = true
                    )
                }
                val id = requestId?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{16,80}")) }
                    ?: stablePublishRequestId(context, platform, text, mediaKind, mediaUrl, mediaBase64, mimeType, fileName)
                require(requestId == null || requestId == id) { "The supplied social request ID is invalid." }
                val marker = JSONObject()
                    .put("platform", platform)
                    .put("fingerprint", fingerprint)
                    .put("requestId", id)
                check(preferences.edit().putString(PENDING_MANUAL_REVIEW_KEY, marker.toString()).commit()) {
                    "Could not persist the manual-review guard safely. No new publish request was sent."
                }
                id
            }
            val body = JSONObject().put("platform", platform).put("text", text).put("preview", text)
                .put("confirmed", true).put("requestId", stableRequestId)
            if (platform == "instagram" || platform == "facebook") body.put("mediaKind", mediaKind).put("mediaUrl", mediaUrl)
            if (!mediaBase64.isNullOrBlank()) body.put("mediaKind", mediaKind).put("mediaBase64", mediaBase64).put("mimeType", mimeType).put("fileName", fileName)
            try {
                val result = request(context, "/api/social/publish", body)
                if (result.optString("replayState").isNotBlank()) {
                    throw SocialPublishRequestException(
                        "The provider request is still being reconciled. Inspect the platform account before another attempt.",
                        requiresManualReview = true
                    )
                }
                clearStablePublishRequestId(context, stableRequestId)
                clearPendingManualReview(context, stableRequestId)
                result
            } catch (error: SocialPublishRequestException) {
                if (!error.requiresManualReview) clearPendingManualReview(context, stableRequestId)
                throw error
            } catch (error: IllegalArgumentException) {
                clearPendingManualReview(context, stableRequestId)
                throw error
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                throw SocialPublishRequestException(
                    "Publish outcome is unknown. Inspect the selected platform account before any retry.",
                    requiresManualReview = true
                ).also { it.initCause(error) }
            }
        }
    }

    private fun stableScheduleIdempotencyKey(
        context: Context, platform: String, text: String, scheduledAt: String,
        mediaKind: String?, mediaUrl: String?
    ): String {
        val canonical = listOf(platform, text, scheduledAt, mediaKind.orEmpty(), mediaUrl.orEmpty())
            .joinToString("\u0000")
        val fingerprint = MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }
        val preferences = context.getSharedPreferences("social_publish_replay_guard", Context.MODE_PRIVATE)
        val key = "schedule_$fingerprint"
        synchronized(SocialPublishingClient) {
            preferences.getString(key, null)?.let { return it }
            val created = UUID.randomUUID().toString().replace("-", "")
            check(preferences.edit().putString(key, created).commit()) {
                "Could not save the scheduled-post request ID safely; no post was scheduled."
            }
            return created
        }
    }

    suspend fun schedule(
        context: Context, platform: String, text: String, scheduledAt: String,
        idempotencyKey: String? = null,
        mediaKind: String? = null, mediaUrl: String? = null
    ): JSONObject {
        require(platform in setOf("telegram", "mastodon", "bluesky", "linkedin", "facebook", "instagram", "x")) {
            "Unsupported social platform."
        }
        require(text.isNotBlank() && text.length <= 5000) { "Post text must contain 1-5000 characters." }
        require(runCatching { java.time.OffsetDateTime.parse(scheduledAt) }.isSuccess) {
            "Choose a valid schedule time with timezone."
        }
        if (platform == "instagram") {
            require(mediaKind in setOf("image", "reel", "story_image", "story_video") && !mediaUrl.isNullOrBlank()) {
                "Instagram scheduled posts require an uploaded image, Reel or Story."
            }
        }
        if (platform == "facebook" && (!mediaKind.isNullOrBlank() || !mediaUrl.isNullOrBlank())) {
            require(mediaKind in setOf("image", "video") && !mediaUrl.isNullOrBlank()) {
                "Facebook scheduled media posts require an uploaded image or video."
            }
        }
        require(idempotencyKey == null || idempotencyKey.matches(Regex("[A-Za-z0-9_-]{16,80}"))) {
            "Scheduled-post idempotency key is invalid."
        }
        return withContext(Dispatchers.IO) {
            val stableId = idempotencyKey
                ?: stableScheduleIdempotencyKey(context, platform, text, scheduledAt, mediaKind, mediaUrl)
            val result = request(context, "/api/social/schedule", JSONObject()
                .put("platform", platform).put("text", text).put("preview", text).put("confirmed", true)
                .put("scheduledAt", scheduledAt).put("idempotencyKey", stableId)
                .apply { if (platform == "instagram" || platform == "facebook") { put("mediaKind", mediaKind); put("mediaUrl", mediaUrl) } })
            // The backend has durably accepted the idempotent schedule request.
            // Clear only this local replay key after that acknowledgement.
            val fingerprint = listOf(platform, text, scheduledAt, mediaKind.orEmpty(), mediaUrl.orEmpty())
                .joinToString("\u0000")
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(fingerprint.toByteArray(Charsets.UTF_8))
                .joinToString("") { byte -> "%02x".format(byte) }
            if (!context.getSharedPreferences("social_publish_replay_guard", Context.MODE_PRIVATE)
                    .edit().remove("schedule_$digest").commit()) {
                throw SocialPublishRequestException(
                    "The scheduled post was accepted, but its local replay key could not be cleared. Inspect the schedule before retrying.",
                    requiresManualReview = true
                )
            }
            result
        }
    }

    suspend fun list(context: Context): JSONObject {
        return withContext(Dispatchers.IO) {
            request(context, "/api/social/schedule/list", JSONObject(), methodGet = true)
        }
    }

    suspend fun cancel(context: Context, id: String): JSONObject {
        return withContext(Dispatchers.IO) {
            request(context, "/api/social/schedule/cancel", JSONObject().put("id", id))
        }
    }

    suspend fun startXOAuth(context: Context): String {
        return withContext(Dispatchers.IO) {
            val config = VoiceGatewaySettings.get(context)
            require(config.readError == null) { config.readError ?: "Encrypted backend settings could not be read." }
            val expectedGatewayBaseUrl = VoiceGatewaySettings.validateBaseUrl(config.baseUrl)
            val result = request(context, "/api/social/x/oauth/start", JSONObject())
            validateXAuthorizationUrl(result.getString("authorizationUrl"), expectedGatewayBaseUrl)
        }
    }

    suspend fun xOAuthStatus(context: Context): Boolean {
        return withContext(Dispatchers.IO) {
            request(context, "/api/social/x/oauth/status", JSONObject(), methodGet = true).optBoolean("connected")
        }
    }

    suspend fun disconnectXOAuth(context: Context) {
        withContext(Dispatchers.IO) { request(context, "/api/social/x/oauth/disconnect", JSONObject()) }
    }

    private fun request(context: Context, path: String, payload: JSONObject, firebaseIdToken: String? = null, methodGet: Boolean = false): JSONObject {
        require(isAllowedSocialGatewayMethod(path, methodGet)) {
            "Social gateway endpoint or HTTP method is not allowed."
        }
        val config = VoiceGatewaySettings.get(context)
        require(config.readError == null) { config.readError ?: "Gateway settings could not be read." }
        val trustedToken = validateSocialGatewayToken(config.gatewayToken)
        val trustedBaseUrl = VoiceGatewaySettings.validateBaseUrl(config.baseUrl)
        val builder = Request.Builder().url(trustedBaseUrl + path)
            .header("Authorization", "Bearer " + trustedToken)
        if (methodGet) builder.get() else builder.post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
        if (!firebaseIdToken.isNullOrBlank()) builder.header("X-Firebase-ID-Token", firebaseIdToken)
        http.newCall(builder.build()).execute().use { response ->
            val raw = BoundedHttpResponse.read(response.body, 1_048_576)
            val json = runCatching { JSONObject(raw) }.getOrElse { error("Social gateway returned invalid JSON.") }
            if (!response.isSuccessful) {
                val safeMessage = safeBackgroundAgentError(
                    IllegalStateException(json.optString("error"))
                ).take(240)
                throw SocialPublishRequestException(
                    safeMessage.ifBlank { "Social request failed (HTTP ${response.code})." },
                    requiresManualReview = json.optString("outcome") == "uncertain" || json.optBoolean("duplicate")
                )
            }
            return json
        }
    }
}
