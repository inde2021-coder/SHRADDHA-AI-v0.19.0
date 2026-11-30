package com.Lia.assistant.voice

object LanguageDetector {

    private val HINGLISH_MARKERS = setOf(
        "hai", "hain", "ho", "kya", "kyun", "kaise", "nahi", "haan",
        "mujhe", "tumhe", "aap", "mera", "meri", "mere", "yaar", "bhai",
        "accha", "theek", "matlab", "karna", "karo", "raha", "rahi", "rahe",
        "chahiye", "batao", "suno", "dekho", "abhi", "phir", "lekin", "bahut",
        "thoda", "kuch", "sab", "wala", "wali", "wale", "hoga", "hogi", "hoge",
        "bolo", "samjha", "samjhe", "arre", "namaste", "dost", "kaun", "kab",
        "kahan", "bhi", "toh", "aur", "pe", "se", "ko", "ne", "ka", "ki", "ke"
    )

    // Strong, language-specific written forms. These are conservative clues, not
    // a claim that short or mixed-script text can always be identified correctly.
    private val MARATHI_MARKERS = setOf(
        "आहे", "आहेत", "होता", "होती", "होते", "मला", "तुम्ही", "आम्ही",
        "माझा", "माझी", "माझे", "काय", "कुठे", "झाले", "झाली", "करतो", "करते",
        "नाही", "पाहिजे", "म्हणजे", "आणि", "त्याला", "तिला"
    )
    private val SANSKRIT_MARKERS = setOf(
        "अस्ति", "भवति", "भवन्ति", "किम्", "कः", "का", "नमः", "धर्मः",
        "योगः", "कर्म", "ज्ञानम्", "एव", "च", "ततः", "अहम्", "त्वम्",
        "वदति", "गच्छति", "शान्तिः", "स्वाहा"
    )
    private val HINDI_MARKERS = setOf(
        "हैं", "है", "था", "थी", "थे", "आप", "कैसे", "कहाँ", "क्यों",
        "मुझे", "तुम्हें", "मेरा", "मेरी", "और", "लेकिन", "नमस्ते", "क्या",
        "करना", "चाहिए", "बताइए", "धन्यवाद", "कृपया", "यह", "वह"
    )

    /**
     * Resolve only languages for which a matching local voice folder is defined.
     * Pawari deliberately returns null until a reviewed, consented voice pack exists.
     */
    fun voiceModelFolderOrNull(language: String): String? = when (language.trim().lowercase()) {
        "hi", "hi-in", "hindi" -> "hi"
        "mr", "mr-in", "marathi" -> "mr"
        "sa", "sa-in", "sanskrit" -> "sa"
        "en", "en-in", "english", "hinglish" -> "en"
        "pav", "pawari", "powari", "devanagari_unresolved", "unknown", "" -> null
        else -> null
    }

    /** Backward-compatible adapter. Unsupported languages return an explicit sentinel, never Hindi. */
    fun toVoiceModelLanguage(language: String): String =
        voiceModelFolderOrNull(language) ?: "unsupported"

    fun detect(text: String): String {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return "UNKNOWN"

        val devanagariWords = trimmed.lowercase()
            .split(Regex("[^\\u0900-\\u097F]+"))
            .filter { it.isNotBlank() }
        if (devanagariWords.isNotEmpty()) {
            val marathiScore = devanagariWords.count { it in MARATHI_MARKERS }
            val sanskritScore = devanagariWords.count { it in SANSKRIT_MARKERS }
            val hindiScore = devanagariWords.count { it in HINDI_MARKERS }
            return when {
                marathiScore >= 2 && marathiScore > sanskritScore -> "MARATHI"
                sanskritScore >= 2 && sanskritScore > marathiScore -> "SANSKRIT"
                hindiScore > 0 -> "HINDI"
                // Do not label every Devanagari language as Hindi. Ask the user or
                // retain the previously selected language for ambiguous text.
                else -> "DEVANAGARI_UNRESOLVED"
            }
        }

        val words = trimmed.lowercase()
            .split(Regex("[^a-zA-Z']+"))
            .filter { it.isNotBlank() }
        if (words.isEmpty()) return "UNKNOWN"

        val hits = words.count { HINGLISH_MARKERS.contains(it) }
        val wordCount = words.size
        val hitRatio = hits.toDouble() / wordCount.toDouble()
        return if (wordCount <= 4) {
            if (hits >= 1) "HINGLISH" else "ENGLISH"
        } else {
            if (hits >= 2 || hitRatio >= 0.15) "HINGLISH" else "ENGLISH"
        }
    }
}
