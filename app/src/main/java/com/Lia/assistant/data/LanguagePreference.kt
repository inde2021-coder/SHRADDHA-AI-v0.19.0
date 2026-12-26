package com.Lia.assistant.data

enum class LanguagePreference(val displayName: String, val description: String) {
    AUTO("Auto-detect", "Automatically follows the app languages: Hindi, Hinglish, English, Marathi, Sanskrit and Powari"),
    HINDI("Hindi", "Always responds in natural Hindi"),
    HINGLISH("Hinglish", "Conversational blend of Hindi and English; verified bilingual voice model not installed"),
    ENGLISH("English", "Clear and natural English"),
    MARATHI("Marathi", "Marathi text responses; verified Marathi voice model not installed"),
    SANSKRIT("Sanskrit", "Sanskrit text responses; verified Sanskrit voice model not installed"),
    PAWARI(PawariLanguagePack.DISPLAY_NAME, "36 कुल परमार/पंवार समाज की पोवारी • बालाघाट, सिवनी, गोंदिया, भंडारा • मूल वॉइस मॉडल का सत्यापन बाकी");

    companion object {
        fun fromString(value: String): LanguagePreference {
            val normalized = value.trim().replace('_', '-').lowercase(java.util.Locale.ROOT)
            return when (normalized) {
                "auto", "auto-detect" -> AUTO
                "hindi", "hi", "hi-in", "hin" -> HINDI
                "hinglish", "hi-en", "hindi-english", "hindi english", "hindi+english" -> HINGLISH
                "english", "en", "en-in", "eng" -> ENGLISH
                "marathi", "mr", "mr-in", "mar" -> MARATHI
                "sanskrit", "sa", "sa-in", "san" -> SANSKRIT
                "pawari", "pawri", "powari", "powri", "pawaro", "powaro", "pav", "pwr", "पवारी", "पोवारी" -> PAWARI
                else -> when (normalized.substringBefore('-')) {
                    "hi" -> HINDI
                    "en" -> ENGLISH
                    "mr" -> MARATHI
                    "sa" -> SANSKRIT
                    else -> entries.firstOrNull { it.name.equals(value.trim(), ignoreCase = true) } ?: AUTO
                }
            }
        }
    }
}
