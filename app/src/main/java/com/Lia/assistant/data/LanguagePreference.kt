package com.Lia.assistant.data

enum class LanguagePreference(val displayName: String, val description: String) {
    AUTO("Auto-detect", "Follows whatever you speak (Hindi, Hinglish or English)"),
    HINDI("Hindi", "Always responds in natural Hindi"),
    HINGLISH("Hinglish", "Conversational blend of Hindi and English"),
    ENGLISH("English", "Clear and natural English"),
    MARATHI("Marathi", "Native Marathi speech; model verification required"),
    SANSKRIT("Sanskrit", "Sanskrit speech; pronunciation review required"),
    PAWARI(PawariLanguagePack.DISPLAY_NAME, "36 कुल परमार/पंवार समाज की पोवारी • बालाघाट, सिवनी, गोंदिया, भंडारा • मूल वॉइस मॉडल का सत्यापन बाकी");

    companion object {
        fun fromString(value: String): LanguagePreference {
            return entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: AUTO
        }
    }
}
