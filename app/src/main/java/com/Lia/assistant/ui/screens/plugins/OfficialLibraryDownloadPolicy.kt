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
        val uri = URI(raw)
        uri.scheme.equals("https", true) &&
            uri.host?.lowercase() in allowedHosts &&
            uri.rawUserInfo == null &&
            (uri.port == -1 || uri.port == 443)
    }.getOrDefault(false)

    const val MAX_DOWNLOAD_BYTES = 2L * 1024L * 1024L * 1024L
    const val MAX_REDIRECTS = 5

    fun isAllowedRedirect(rawUrl: String, redirectCount: Int): Boolean =
        redirectCount in 1..MAX_REDIRECTS && isAllowedHttpsUrl(rawUrl)

    fun isAllowedDownloadSize(bytes: Long): Boolean =
        bytes == -1L || bytes in 0L..MAX_DOWNLOAD_BYTES

    /** SAF document destinations must be content URIs, never arbitrary paths or web URLs. */
    fun isSafeSavedDocumentUri(raw: String): Boolean = runCatching {
        val uri = URI(raw)
        uri.scheme.equals("content", ignoreCase = true) &&
            !uri.rawAuthority.isNullOrBlank() &&
            uri.host?.isNotBlank() == true &&
            uri.port == -1 &&
            !uri.rawPath.isNullOrBlank() &&
            uri.rawUserInfo == null &&
            uri.rawQuery == null &&
            uri.rawFragment == null
    }.getOrDefault(false)

    fun isValidSha256(value: String): Boolean = value.matches(Regex("^[a-fA-F0-9]{64}$"))

    fun safeDownloadFileName(rawName: String): String? {
        val name = rawName.substringAfterLast('/').substringAfterLast('\\')
            .filterNot { it.isISOControl() }
            .replace(Regex("[^\\p{L}\\p{N}._() -]"), "_")
            .trim().take(120)
        if (name.isBlank() || name in setOf(".", "..")) return null
        val extension = name.substringAfterLast('.', "").lowercase()
        if (extension !in allowedExtensions) return null
        return name
    }
}
