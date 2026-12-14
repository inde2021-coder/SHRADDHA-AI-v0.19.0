package `in`.shraddha.ai.future

import java.util.Locale

/** Validation boundary for user-requested Android Download Manager downloads. */
object DownloadUrlPolicy {
    data class ValidatedDownload(val httpsUrl: String, val fileName: String)

    fun validate(rawUrl: String, rawFileName: String): ValidatedDownload? {
        val trimmedName = rawFileName.trim()
        if (trimmedName.contains("/") || trimmedName.contains(92.toChar())) return null
        val name = trimmedName.replace(Regex("[^A-Za-z0-9._ -]"), "_").take(120)
        val uri = runCatching { java.net.URI(rawUrl.trim()).normalize() }.getOrNull() ?: return null
        val host = uri.host?.lowercase(Locale.ROOT)?.removeSuffix(".") ?: return null
        val labels = host.split(".")
        val numericAddress = labels.all { label ->
            label.matches(Regex("(?i)(?:0x[0-9a-f]+|[0-9]+)"))
        }
        val invalidSuffixes = setOf(
            ".localhost", ".local", ".localdomain", ".internal", ".lan",
            ".home", ".home.arpa", ".test", ".invalid", ".example", ".onion", ".arpa",
            ".corp", ".intranet"
        )
        val validDnsName = host.length <= 253 && labels.size >= 2 && labels.all { label ->
            label.length in 1..63 &&
                label.matches(Regex("[a-z0-9](?:[a-z0-9-]*[a-z0-9])?"))
        }
        if (!uri.scheme.equals("https", true) || !validDnsName || numericAddress ||
            invalidSuffixes.any { host == it.removePrefix(".") || host.endsWith(it) } ||
            host.contains(":") || uri.userInfo != null || uri.fragment != null ||
            uri.port != -1 && uri.port != 443 ||
            name.isBlank() || name == "." || name == ".." ||
            name.contains("/") || name.contains(92.toChar())) return null
        return ValidatedDownload(uri.toASCIIString(), name)
    }
}