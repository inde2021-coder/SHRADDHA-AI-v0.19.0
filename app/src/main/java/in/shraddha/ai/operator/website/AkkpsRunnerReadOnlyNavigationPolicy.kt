package `in`.shraddha.ai.operator.website

import java.net.URI
import java.util.Locale

/**
 * Narrow allowlist for generic, read-only Runner navigation.
 * Detail links are limited to one record segment; edit/create/workflow routes are excluded.
 */
object AkkpsRunnerReadOnlyNavigationPolicy {
    private val readOnlyPath = Regex("^/runner(?:/(?:farmers|plots|awd-reports)(?:/[A-Za-z0-9_-]{1,64})?)?$")
    private val deniedSegments = setOf(".", "..", "new", "create", "edit", "delete", "upload", "sync", "settings", "logout")

    fun resolve(rawUrl: String, currentUrl: String): String? {
        if (rawUrl.isBlank() || rawUrl.length > 2048 ||
            !AkkpsWebsiteProfile.acceptsUrl(currentUrl)) return null
        return runCatching {
            val current = URI(currentUrl)
            val target = current.resolve(rawUrl)
            if (!AkkpsWebsiteProfile.acceptsUrl(target.toString()) ||
                !target.host.equals(current.host, true) ||
                target.userInfo != null || target.rawQuery != null || target.rawFragment != null) return null
            val rawPath = target.rawPath.orEmpty()
            if (rawPath.contains('%') || rawPath.contains('\\') || rawPath.contains("//") ||
                rawPath.any { it.code < 0x20 || it.code == 0x7f }) return null
            val path = target.path.orEmpty().trimEnd('/').ifBlank { "/" }
            val segments = path.split('/').filter { it.isNotBlank() }
            if (segments.any { it.lowercase(Locale.ROOT) in deniedSegments } ||
                !readOnlyPath.matches(path)) return null
            target.toString()
        }.getOrNull()
    }
}
