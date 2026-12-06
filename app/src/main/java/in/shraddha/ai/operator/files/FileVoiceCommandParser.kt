package `in`.shraddha.ai.operator.files

/** Parses scoped voice requests; destructive actions are still confirmed by the file manager UI. */
object FileVoiceCommandParser {
    data class SearchRequest(
        val fileName: String,
        val folderHint: String = "",
        val action: String = "SEARCH",
        val newName: String = ""
    )

    private val searchPrefix = Regex(
        "^(?:find|search(?:\\s+for)?|locate|खोजो|ढूंढो|ढूँढो|फ़ाइल\\s+खोजो|फाइल\\s+खोजो)\\s+",
        RegexOption.IGNORE_CASE
    )
    private val actionPrefix = Regex(
        "^(create\\s+folder|new\\s+folder|open\\s+folder|open(?:\\s+file)?|फ़ोल्डर\\s+खोलो|फोल्डर\\s+खोलो|delete(?:\\s+file)?|remove(?:\\s+file)?|share(?:\\s+file)?|copy(?:\\s+file)?|move(?:\\s+file)?|फ़ोल्डर\\s+बनाओ|फोल्डर\\s+बनाओ|खोलो|खोलें|हटाओ|मिटाओ|डिलीट\\s+करो|शेयर\\s+करो|कॉपी(?:\\s+करो)?|मूव\\s+करो|ले\\s+जाओ)\\s+(.+)$",
        RegexOption.IGNORE_CASE
    )
    private val renamePattern = Regex(
        "^(?:rename|नाम\\s+बदलो|नाम\\s+बदलें)\\s+(.+?)\\s+(?:to|as|करके)\\s+(.+)$",
        RegexOption.IGNORE_CASE
    )

    fun parse(raw: String): SearchRequest? {
        if (raw.length !in 1..260 || raw.any { it.isISOControl() }) return null
        val text = raw.trim().replace(Regex("\\s+"), " ")
        if (text.isBlank()) return null

        if (Regex(
                "^(?:list folder|show folder contents|show files in current folder|list current folder|इस फ़ोल्डर की सूची दिखाओ|इस फोल्डर की सूची दिखाओ|फ़ोल्डर की फ़ाइलें दिखाओ|फोल्डर की फाइलें दिखाओ)$",
                RegexOption.IGNORE_CASE
            ).matches(text)) {
            return SearchRequest("", action = "LIST_FOLDER")
        }

        if (Regex(
                "^(?:parent folder|go to parent folder|back to parent folder|ऊपर वाला फ़ोल्डर|ऊपर वाला फोल्डर|पिछले फ़ोल्डर में जाओ|पिछले फोल्डर में जाओ|एक फ़ोल्डर पीछे|एक फोल्डर पीछे)$",
                RegexOption.IGNORE_CASE
            ).matches(text)) {
            return SearchRequest("", action = "PARENT_FOLDER")
        }

        val rename = renamePattern.matchEntire(text)
        if (rename != null) {
            val source = cleanName(rename.groupValues[1]) ?: return null
            val destination = cleanName(rename.groupValues[2]) ?: return null
            if (source.equals(destination, true)) return null
            return SearchRequest(source, action = "RENAME", newName = destination)
        }

        val searchMatch = searchPrefix.find(text)
        val actionMatch = actionPrefix.matchEntire(text)
        val action: String
        val remainder: String
        if (searchMatch != null) {
            action = "SEARCH"
            remainder = text.substring(searchMatch.range.last + 1).trim()
        } else if (actionMatch != null) {
            action = when (actionMatch.groupValues[1].lowercase()) {
                "create folder", "new folder", "फ़ोल्डर बनाओ", "फोल्डर बनाओ" -> "CREATE_FOLDER"
                "open folder", "फ़ोल्डर खोलो", "फोल्डर खोलो" -> "OPEN_FOLDER"
                "open", "open file", "खोलो", "खोलें" -> "OPEN"
                "delete", "delete file", "remove", "remove file", "हटाओ", "मिटाओ", "डिलीट करो" -> "DELETE"
                "share", "share file", "शेयर करो" -> "SHARE"
                "copy", "copy file", "कॉपी", "कॉपी करो" -> "COPY"
                else -> "MOVE"
            }
            remainder = actionMatch.groupValues[2].trim()
        } else {
            return null
        }
        if (remainder.isBlank()) return null

        val split = Regex("^(.+?)\\s+(?:in|from|में|से)\\s+(.+)$", RegexOption.IGNORE_CASE)
            .matchEntire(remainder)
        val alternate = if (split == null) {
            Regex("^([^\\s]+)\\s+(.+?)\\s+में$", RegexOption.IGNORE_CASE).matchEntire(remainder)
        } else null
        val fileName = cleanName(split?.groupValues?.get(1) ?: alternate?.groupValues?.get(1) ?: remainder) ?: return null
        var folder = (split?.groupValues?.get(2) ?: alternate?.groupValues?.get(2).orEmpty()).trim()
        folder = folder.replace(Regex("(?i)^(?:folder|फ़ोल्डर|फोल्डर)\\s+"), "").trim()
        if (folder.length > 100 || folder.contains('/') || folder.contains('\\') ||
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
        return SearchRequest(fileName, canonicalFolder, action)
    }

    private fun cleanName(raw: String): String? {
        val value = raw.trim().trimEnd('.', ',', ';')
        if (value.isBlank() || value.length > 180 || value in setOf(".", "..") ||
            value.contains('/') || value.contains('\\') || value.any { it.isISOControl() }) return null
        return value
    }
}
