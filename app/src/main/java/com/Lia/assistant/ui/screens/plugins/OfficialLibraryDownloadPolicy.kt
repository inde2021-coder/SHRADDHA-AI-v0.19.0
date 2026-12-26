package com.Lia.assistant.ui.screens.plugins

import android.content.Intent

import java.net.URI
import java.util.Locale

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


    /** Stable catalog key used to associate saved downloads with their exact library item. */
    fun catalogItemId(name: String): String {
        val id = name.trim().lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(96)
        require(id.isNotBlank()) { "Library catalog name must contain an ASCII letter or digit." }
        return id
    }

    /** Require a persistable URI grant with both read and write access before saving. */
    fun hasRequiredPersistableDocumentGrant(grantedFlags: Int): Boolean {
        val required = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val persistable = Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        return (grantedFlags and required) == required && (grantedFlags and persistable) != 0
    }

    fun isAllowedHttpsUrl(raw: String): Boolean = runCatching {
        if (raw.length !in 1..4_096 || raw.any {
                it.isWhitespace() || it.isISOControl() ||
                    Character.getType(it.code) == Character.FORMAT.toInt() || it == '\\'
            }) return@runCatching false
        val uri = URI(raw)
        val host = uri.host?.lowercase(Locale.ROOT) ?: return@runCatching false
        val authority = uri.rawAuthority.orEmpty()
        uri.scheme.equals("https", true) &&
            host in allowedHosts &&
            (authority.equals(host, true) || authority.equals("$host:443", true)) &&
            uri.rawUserInfo == null &&
            (uri.port == -1 || uri.port == 443)
    }.getOrDefault(false)

    /** Public HTTPS-only subresources; main-frame navigation remains restricted to allowedHosts. */
    fun isAllowedWebViewResourceUrl(raw: String): Boolean = runCatching {
        if (raw.length !in 1..4_096 || raw.any {
                it.isWhitespace() || it.isISOControl() ||
                    Character.getType(it.code) == Character.FORMAT.toInt() || it == '\\'
            }) return@runCatching false
        if (raw.startsWith("data:", true)) {
            val metadata = raw.substringBefore(',', "")
            val mimeType = metadata.substringAfter("data:", "").substringBefore(';').lowercase()
            val safeDataTypes = setOf(
                "image/png", "image/jpeg", "image/gif", "image/webp", "image/avif",
                "font/woff", "font/woff2", "application/font-woff", "application/font-woff2"
            )
            return@runCatching metadata.isNotBlank() && mimeType in safeDataTypes &&
                raw.length <= 512 * 1024
        }
        if (raw.startsWith("blob:", true)) {
            val origin = runCatching { URI(raw.substringAfter(':')) }.getOrNull()
                ?: return@runCatching false
            val blobHost = origin.host?.lowercase() ?: return@runCatching false
            return@runCatching origin.scheme.equals("https", true) &&
                blobHost in allowedHosts && origin.rawUserInfo == null &&
                origin.port in listOf(-1, 443) && origin.rawFragment == null &&
                (origin.rawAuthority.equals(blobHost, true) ||
                    origin.rawAuthority.equals("$blobHost:443", true))
        }
        val uri = URI(raw)
        val rawHost = uri.host?.lowercase() ?: return@runCatching false
        val host = rawHost.removeSuffix(".")
        val authority = uri.rawAuthority.orEmpty()
        val labels = host.split('.')
        val validDnsName = host.length in 1..253 && labels.size >= 2 &&
            labels.all { label ->
                label.length in 1..63 && label.matches(Regex("[a-z0-9](?:[a-z0-9-]*[a-z0-9])?"))
            }
        val numericAddress = host.matches(
            Regex("(?i)(?:0x[0-9a-f]+|[0-9]+)(?:\\.(?:0x[0-9a-f]+|[0-9]+))*")
        )
        val blockedSuffixes = listOf(
            ".localhost", ".local", ".internal", ".lan", ".home", ".home.arpa",
            ".localdomain", ".test", ".invalid", ".example", ".onion", ".arpa", ".corp", ".intranet"
        )
        uri.scheme.equals("https", true) && validDnsName &&
            (authority.equals(rawHost, true) || authority.equals("$rawHost:443", true)) &&
            uri.rawUserInfo == null && uri.port in listOf(-1, 443) &&
            host != "localhost" && blockedSuffixes.none { host.endsWith(it) } &&
            !numericAddress && !host.contains(":")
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
