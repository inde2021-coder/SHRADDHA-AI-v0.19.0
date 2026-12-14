package com.Lia.assistant.voice

import java.util.Locale

/** Best-effort script and phrase detector. The AI model remains the final language judge. */
object LanguageDetector {
    data class Detection(
        val primaryLanguage: String,
        val languages: List<String>,
        val scripts: List<String>,
        val isCodeSwitched: Boolean,
        val confidence: String
    ) {
        fun promptHint(): String = buildString {
            append("Best-effort language analysis: primary=").append(primaryLanguage)
            if (languages.isNotEmpty()) append("; possible languages=").append(languages.joinToString(", "))
            if (scripts.isNotEmpty()) append("; scripts=").append(scripts.joinToString(", "))
            append("; code-switched=").append(isCodeSwitched)
            append("; confidence=").append(confidence)
            append(". Treat this as a hint, not ground truth.")
        }
    }

    private val HINDI_LATIN_MARKERS = setOf(
        "hai", "hain", "ho", "kya", "kyun", "kaise", "nahi", "haan", "mujhe",
        "tumhe", "aap", "mera", "meri", "mere", "yaar", "bhai", "accha", "theek",
        "matlab", "karna", "karo", "raha", "rahi", "rahe", "chahiye", "batao",
        "suno", "dekho", "abhi", "phir", "lekin", "bahut", "thoda", "kuch", "sab",
        "wala", "wali", "wale", "hoga", "hogi", "hoge", "bolo", "samjha", "arre",
        "namaste", "dost", "kaun", "kab", "kahan", "bhi", "toh", "aur", "pe",
        "se", "ko", "ne", "ka", "ki", "ke"
    )
    private val MARATHI_LATIN_MARKERS = setOf("ahe", "aahe", "nahi", "mala", "tula", "tumhi", "majha", "majhi", "kay", "kasa", "kashi", "kuthe", "kar", "kara", "ho", "pan", "mhanje")
    private val SPANISH_MARKERS = setOf("hola", "gracias", "porque", "como", "quiero", "puedes", "buenos", "dias", "por", "favor")
    private val FRENCH_MARKERS = setOf("bonjour", "merci", "pourquoi", "comment", "avec", "vous", "nous", "suis", "est", "une")
    private val GERMAN_MARKERS = setOf("hallo", "danke", "bitte", "warum", "nicht", "und", "ich", "deutsch", "guten")
    private val PORTUGUESE_MARKERS = setOf("ola", "obrigado", "obrigada", "voce", "porque", "como", "nao", "bom", "dia")
    private val ITALIAN_MARKERS = setOf("ciao", "grazie", "perche", "come", "buongiorno", "sono", "che", "non")

    fun toVoiceModelLanguage(language: String): String =
        if (language.equals("HI", true) || language.equals("HINDI", true) || language.equals("hi-IN", true)) "hi" else "en"

    fun detect(text: String): String = analyze(text).primaryLanguage

    fun analyze(text: String): Detection {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return Detection("UNKNOWN", emptyList(), emptyList(), false, "none")

        val scriptCounts = linkedMapOf<String, Int>()
        trimmed.forEach { ch ->
            val script = when (Character.UnicodeScript.of(ch.code)) {
                Character.UnicodeScript.DEVANAGARI -> "DEVANAGARI"
                Character.UnicodeScript.BENGALI -> "BENGALI"
                Character.UnicodeScript.GUJARATI -> "GUJARATI"
                Character.UnicodeScript.GURMUKHI -> "GURMUKHI"
                Character.UnicodeScript.TAMIL -> "TAMIL"
                Character.UnicodeScript.TELUGU -> "TELUGU"
                Character.UnicodeScript.KANNADA -> "KANNADA"
                Character.UnicodeScript.MALAYALAM -> "MALAYALAM"
                Character.UnicodeScript.ARABIC -> "ARABIC"
                Character.UnicodeScript.CYRILLIC -> "CYRILLIC"
                Character.UnicodeScript.GREEK -> "GREEK"
                Character.UnicodeScript.HAN -> "HAN"
                Character.UnicodeScript.HIRAGANA -> "HIRAGANA"
                Character.UnicodeScript.KATAKANA -> "KATAKANA"
                Character.UnicodeScript.HANGUL -> "HANGUL"
                Character.UnicodeScript.LATIN -> "LATIN"
                else -> null
            }
            if (script != null && Character.isLetter(ch)) scriptCounts[script] = (scriptCounts[script] ?: 0) + 1
        }

        val words = trimmed.lowercase(Locale.ROOT)
            .split(Regex("[^\\p{L}']+")).filter { it.isNotBlank() }
        val latinWords = words.filter { word -> word.all { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.LATIN } }
        val markerScores = linkedMapOf<String, Int>()
        fun score(name: String, markers: Set<String>) {
            val count = latinWords.count { it in markers }
            if (count > 0) markerScores[name] = count
        }
        score("HINGLISH", HINDI_LATIN_MARKERS)
        score("MARATHI", MARATHI_LATIN_MARKERS)
        score("SPANISH", SPANISH_MARKERS)
        score("FRENCH", FRENCH_MARKERS)
        score("GERMAN", GERMAN_MARKERS)
        score("PORTUGUESE", PORTUGUESE_MARKERS)
        score("ITALIAN", ITALIAN_MARKERS)

        val scriptLanguages = scriptCounts.keys.mapNotNull { script ->
            when (script) {
                "DEVANAGARI" -> "HINDI_OR_MARATHI_OR_SANSKRIT_OR_POWARI"
                "BENGALI" -> "BENGALI_OR_ASSAMESE"
                "GUJARATI" -> "GUJARATI"
                "GURMUKHI" -> "PUNJABI"
                "TAMIL" -> "TAMIL"
                "TELUGU" -> "TELUGU"
                "KANNADA" -> "KANNADA"
                "MALAYALAM" -> "MALAYALAM"
                "ARABIC" -> "ARABIC_SCRIPT_LANGUAGE"
                "CYRILLIC" -> "CYRILLIC_SCRIPT_LANGUAGE"
                "GREEK" -> "GREEK"
                "HAN" -> "CHINESE_OR_JAPANESE"
                "HIRAGANA", "KATAKANA" -> "JAPANESE"
                "HANGUL" -> "KOREAN"
                else -> null
            }
        }.distinct()

        val rankedMarkers = markerScores.entries.sortedByDescending { it.value }
        val markerPrimary = rankedMarkers.firstOrNull()?.key
        val scriptPrimary = scriptLanguages.firstOrNull()
        val primary = when {
            markerPrimary == "HINGLISH" && scriptPrimary == null -> "HINGLISH"
            markerPrimary != null && (scriptPrimary == null || markerScores.values.sum() >= 2) -> markerPrimary
            scriptPrimary != null -> scriptPrimary
            markerPrimary != null -> markerPrimary
            latinWords.isNotEmpty() -> "ENGLISH_OR_OTHER_LATIN_LANGUAGE"
            else -> "UNKNOWN"
        }
        val languages = (scriptLanguages + rankedMarkers.map { it.key }).distinct()
        val scriptMix = scriptCounts.filterValues { it >= 2 }.keys.toList()
        val codeSwitched = languages.size > 1 || scriptMix.size > 1
        val confidence = when {
            primary == "UNKNOWN" -> "low"
            scriptLanguages.size == 1 && rankedMarkers.isEmpty() -> "medium"
            rankedMarkers.sumOf { it.value } >= 2 || scriptLanguages.size > 1 -> "medium"
            else -> "low"
        }
        return Detection(primary, languages, scriptCounts.keys.toList(), codeSwitched, confidence)
    }
}
