package com.Lia.assistant.ui.screens.plugins

import java.net.URI

/** Allowlist for official library pages and their known release/CDN hosts. */
object OfficialLibraryDownloadPolicy {
    private val allowedHosts = setOf(
        "developers.google.com", "developer.android.com", "ai.google.dev", "dl.google.com",
        "storage.googleapis.com", "opencv.org", "alphacephei.com", "github.com",
        "release-assets.githubusercontent.com", "objects.githubusercontent.com", "raw.githubusercontent.com",
        "onnxruntime.ai", "pypi.org", "files.pythonhosted.org", "playwright.dev",
        "nodejs.org", "cdn.playwright.dev", "playwright.download.prss.microsoft.com",
        "ktor.io", "square.github.io"
    )

    private val allowedExtensions = setOf(
        "zip", "7z", "gz", "tgz", "tar", "bz2", "xz", "whl", "aar", "jar",
        "msi", "exe", "dmg", "pkg", "tar", "gguf", "onnx", "tflite", "task",
        "model", "bin", "pb", "pt", "safetensors", "data", "json", "txt"
    )

    fun isAllowedHttpsUrl(raw: String): Boolean = runCatching {
        if (raw.length !in 1..4_096 || raw.any {
                it.isWhitespace() || it.isISOControl() ||
                    Character.getType(it.code) == Character.FORMAT.toInt() || it == '\\'
            }) return@runCatching false
        val uri = URI(raw)
        val host = uri.host?.lowercase() ?: return@runCatching false
        val authority = uri.rawAuthority.orEmpty()
        uri.scheme.equals("https", true) &&
            host in allowedHosts &&
            (authority.equals(host, true) || authority.equals("$host:443", true)) &&
            uri.rawUserInfo == null &&
            (uri.port == -1 || uri.port == 443)
    }.getOrDefault(false)

    const val MAX_DOWNLOAD_BYTES = 2L * 1024L * 1024L * 1024L
    const val MAX_REDIRECTS = 5

    fun isAllowedRedirect(rawUrl: String, redirectCount: Int): Boolean =
        redirectCount in 1..MAX_REDIRECTS && isAllowedHttpsUrl(rawUrl)

    fun isAllowedDownloadSize(bytes: Long): Boolean =
        bytes == -1L || bytes in 1L..MAX_DOWNLOAD_BYTES

    /** SAF document destinations must be content URIs, never arbitrary paths or web URLs. */
    fun isSafeSavedDocumentUri(raw: String): Boolean = runCatching {
        if (raw.length !in 1..4_096 || raw.any {
                it.isWhitespace() || it.isISOControl() ||
                    Character.getType(it.code) == Character.FORMAT.toInt()
            }) return@runCatching false
        val uri = URI(raw)
        val authority = uri.rawAuthority.orEmpty()
        uri.scheme.equals("content", ignoreCase = true) &&
            authority.isNotBlank() && ':' !in authority && '@' !in authority &&
            uri.port == -1 &&
            !uri.rawPath.isNullOrBlank() &&
            uri.rawUserInfo == null &&
            uri.rawQuery == null &&
            uri.rawFragment == null
    }.getOrDefault(false)

    fun isValidSha256(value: String): Boolean = value.matches(Regex("^[a-fA-F0-9]{64}$"))

    fun safeDownloadFileName(rawName: String): String? {
        val name = rawName.take(512).substringAfterLast('/').substringAfterLast('\\')
            .filterNot { it.isISOControl() || Character.getType(it.code) == Character.FORMAT.toInt() }
            .replace(Regex("[^\\p{L}\\p{N}._() -]"), "_")
            .trim().take(120)
        if (name.isBlank() || name in setOf(".", "..")) return null
        val extension = name.substringAfterLast('.', "").lowercase()
        if (extension !in allowedExtensions) return null
        return name
    }
}
