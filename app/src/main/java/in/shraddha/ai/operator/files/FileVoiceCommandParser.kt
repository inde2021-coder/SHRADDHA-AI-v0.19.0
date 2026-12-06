package `in`.shraddha.ai.operator.files

/** Parses read-only voice search requests. It never opens, shares, moves or deletes a file. */
object FileVoiceCommandParser {
    data class SearchRequest(val fileName: String, val folderHint: String = "")

    private val commandPrefix = Regex(
        "^(?:find|search(?:\\s+for)?|locate|खोजो|ढूंढो|ढूँढो|फ़ाइल\\s+खोजो|फाइल\\s+खोजो)\\s+",
        RegexOption.IGNORE_CASE
    )

    fun parse(raw: String): SearchRequest? {
        if (raw.length !in 1..260 || raw.any { it.isISOControl() }) return null
        val text = raw.trim().replace(Regex("\\s+"), " ")
        val match = commandPrefix.find(text) ?: return null
        val remainder = text.substring(match.range.last + 1).trim()
        if (remainder.isBlank()) return null

        val split = Regex("^(.+?)\\s+(?:in|from|में|से)\\s+(.+)$", RegexOption.IGNORE_CASE)
            .matchEntire(remainder)
        val alternate = if (split == null) {
            Regex("^([^\\s]+)\\s+(.+?)\\s+में$", RegexOption.IGNORE_CASE).matchEntire(remainder)
        } else null
        val fileName = (split?.groupValues?.get(1) ?: alternate?.groupValues?.get(1) ?: remainder).trim()
        var folder = (split?.groupValues?.get(2) ?: alternate?.groupValues?.get(2).orEmpty()).trim()
        folder = folder.replace(Regex("(?i)^(?:folder|फ़ोल्डर|फोल्डर)\\s+"), "").trim()
        if (fileName.isBlank() || fileName.length > 180 ||
            fileName in setOf(".", "..") || fileName.contains('/') || fileName.contains('\\\\') ||
            fileName.any { it.isISOControl() }) return null
        if (folder.length > 100 || folder.contains('/') || folder.contains('\\\\') ||
            folder.any { it.isISOControl() }) return null
        val canonicalFolder = when (folder.lowercase()) {
            "downloads", "download", "डाउनलोड" -> "Download"
            "documents", "document", "दस्तावेज़", "दस्तावेज" -> "Documents"
            "pictures", "picture", "photos", "तस्वीरें", "चित्र" -> "Pictures"
            "dcim", "camera", "कैमरा" -> "DCIM"
            "desktop" -> "Desktop"
            "music", "संगीत" -> "Music"
            "videos", "video", "movies", "वीडियो" -> "Movies"
            else -> folder
        }
        return SearchRequest(fileName, canonicalFolder)
    }
}
