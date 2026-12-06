package `in`.shraddha.ai.future

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.util.UUID

/**
 * Downloads an untrusted manifest and APK over a configured HTTPS origin.
 * Authenticity comes only from AndroidSignedReleaseManager's pinned-key signature
 * and SHA-256 checks; transport security is defense in depth, never the trust root.
 */
class AndroidSignedReleaseDownloader(
    context: Context,
    private val releaseManager: AndroidSignedReleaseManager,
    private val manifestUrl: String
) {
    private val app = context.applicationContext
    private val maxManifestBytes = 64L * 1024L
    private val maxArtifactBytes = 200L * 1024L * 1024L

    data class StagedRelease(val version: String, val artifact: File, val sha256: String)

    init {
        validateHttpsUri(URI(manifestUrl))
    }

    fun checkAndStage(): StagedRelease {
        val manifestUri = validateHttpsUri(URI(manifestUrl))
        val manifestBytes = requestBytes(manifestUri, maxManifestBytes)
        val manifest = try {
            val json = JSONObject(String(manifestBytes, Charsets.UTF_8))
            AndroidSignedReleaseManager.Manifest(
                version = json.getString("version"),
                artifactName = json.getString("artifactName"),
                sha256 = json.getString("sha256"),
                signingKeyId = json.getString("signingKeyId"),
                signatureBase64 = json.getString("signatureBase64")
            )
        } finally {
            manifestBytes.fill(0)
        }
        require(manifest.artifactName.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")) &&
            !manifest.artifactName.contains("..") && manifest.artifactName.endsWith(".apk", true)) {
            "Release manifest must name one safe APK artifact."
        }
        val artifactUri = validateHttpsUri(manifestUri.resolve(manifest.artifactName))
        require(sameOrigin(manifestUri, artifactUri)) {
            "Release artifact must be served from the same configured HTTPS origin as its manifest."
        }
        val downloaded = File(app.cacheDir, "shraddha-release-${UUID.randomUUID()}.apk")
        try {
            downloadArtifact(artifactUri, downloaded)
            val staged = releaseManager.verifyAndStage(manifest, downloaded)
            return StagedRelease(manifest.version, staged, sha256(staged))
        } finally {
            downloaded.delete()
        }
    }

    private fun requestBytes(uri: URI, limit: Long): ByteArray {
        val connection = open(uri)
        try {
            val length = connection.contentLengthLong
            if (length > limit) throw IllegalArgumentException("Release manifest exceeds the size limit.")
            val output = java.io.ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(8 * 1024)
                var total = 0L
                try {
                    while (true) {
                        if (Thread.currentThread().isInterrupted) {
                            throw java.io.InterruptedIOException("Release manifest download was cancelled.")
                        }
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > limit) throw IllegalArgumentException("Release manifest exceeds the size limit.")
                        output.write(buffer, 0, count)
                    }
                } finally {
                    buffer.fill(0)
                }
            }
            return output.toByteArray()
        } finally {
            connection.disconnect()
        }
    }

    private fun downloadArtifact(uri: URI, destination: File) {
        val connection = open(uri)
        try {
            val length = connection.contentLengthLong
            if (length !in -1L..maxArtifactBytes) throw IllegalArgumentException("Release APK exceeds the size limit.")
            connection.inputStream.use { input ->
                FileOutputStream(destination).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    try {
                        while (true) {
                            if (Thread.currentThread().isInterrupted) {
                                throw java.io.InterruptedIOException("Release APK download was cancelled.")
                            }
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (count > maxArtifactBytes - total) {
                                throw IllegalArgumentException("Release APK exceeds the size limit.")
                            }
                            total += count
                            output.write(buffer, 0, count)
                        }
                        output.fd.sync()
                    } finally {
                        buffer.fill(0)
                    }
                }
            }
            require(destination.isFile && destination.length() > 0L) { "Release APK download was empty." }
        } finally {
            connection.disconnect()
        }
    }

    private fun open(uri: URI): HttpURLConnection {
        val connection = URL(uri.toASCIIString()).openConnection() as? HttpURLConnection
            ?: throw IllegalArgumentException("Unsupported release transport.")
        connection.instanceFollowRedirects = false
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = READ_TIMEOUT_MS
        connection.requestMethod = "GET"
        connection.setRequestProperty("Accept-Encoding", "identity")
        connection.setRequestProperty("Cache-Control", "no-cache")
        val status = connection.responseCode
        if (status != HttpURLConnection.HTTP_OK) {
            connection.disconnect()
            throw IllegalStateException("Release server returned HTTP $status; redirects are not followed.")
        }
        return connection
    }

    private fun validateHttpsUri(uri: URI): URI {
        require(uri.scheme.equals("https", true) && !uri.host.isNullOrBlank() &&
            uri.userInfo == null && uri.fragment == null) {
            "Release manifest and artifact URLs must be absolute HTTPS URLs without user info or fragments."
        }
        require(uri.port == -1 || uri.port in 1..65535) { "Release URL port is invalid." }
        return uri.normalize()
    }

    private fun sameOrigin(first: URI, second: URI): Boolean =
        first.scheme.equals(second.scheme, true) &&
            first.host.equals(second.host, true) &&
            effectivePort(first) == effectivePort(second)

    private fun effectivePort(uri: URI): Int = if (uri.port == -1) 443 else uri.port

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            try {
                while (true) {
                    if (Thread.currentThread().isInterrupted) {
                        throw java.io.InterruptedIOException("Release digest verification was cancelled.")
                    }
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

    companion object {
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS = 20_000

        /** Uses only the manifest endpoint supplied by the trusted signed app build. */
        fun fromBuildConfig(context: Context): AndroidSignedReleaseDownloader? {
            val endpoint = `in`.shraddha.ai.BuildConfig.RELEASE_MANIFEST_URL.trim()
            if (endpoint.isBlank()) return null
            val manager = AndroidSignedReleaseManager.fromBuildConfig(context) ?: return null
            return AndroidSignedReleaseDownloader(context, manager, endpoint)
        }
    }
}
