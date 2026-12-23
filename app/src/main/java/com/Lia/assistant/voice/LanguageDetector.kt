package com.Lia.assistant.voice

import java.text.Normalizer
import java.util.Locale

/** Detects only languages configured in this app. The AI model resolves ambiguous turns. */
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
            append(". Supported app languages only: Hindi, Hinglish, English, Marathi, Sanskrit, and Powari. Treat this as a hint, not ground truth.")
            val hasLatinAndDevanagari = scripts.contains("LATIN") && scripts.contains("DEVANAGARI")
            if (isCodeSwitched && (languages.size >= 2 || (hasLatinAndDevanagari && languages.isNotEmpty()))) {
                append(" This message mixes supported language markers or scripts. Mirror the user's evident language mixture; preserve any unresolved phrase as written, do not force it into Hindi or English, and avoid requesting clarification when the mixture is clear.")
            } else if (primaryLanguage == "UNKNOWN" && scripts.contains("DEVANAGARI")) {
                append(" Devanagari language is unresolved; it may be Hindi, Marathi, Sanskrit, or Powari. Do not assume Hindi from script alone; preserve uncertain wording and ask briefly only if the response language cannot otherwise be chosen.")
            }
            if (!isCodeSwitched && primaryLanguage == "UNKNOWN" && scripts.contains("LATIN")) {
                append(" Latin-script language is unresolved; it may be English, Hinglish, Marathi/Powari transliteration, or another language. Do not assume English from script alone; preserve uncertain wording and ask briefly only if the response language cannot otherwise be chosen.")
            }
            if (primaryLanguage == "UNKNOWN" && scripts.any { it != "LATIN" && it != "DEVANAGARI" }) {
                append(" This turn contains a script outside the app's supported automatic language markers. Do not infer the whole language from a recognized fragment; ask briefly if needed.")
            }
        }
    }

    private val HINDI_LATIN_MARKERS = setOf(
        "hai", "hain", "ho", "kya", "kyun", "kaise", "haan", "mujhe",
        "tumhe", "aap", "mera", "meri", "mere", "yaar", "bhai", "accha", "theek",
        "matlab", "karna", "karo", "raha", "rahi", "rahe", "chahiye", "batao",
        "suno", "dekho", "abhi", "phir", "lekin", "bahut", "thoda", "kuch", "sab",
        "wala", "wali", "wale", "hoga", "hogi", "hoge", "bolo", "samjha", "arre",
        "namaste", "dost", "kaun", "kab", "kahan", "bhi", "toh", "aur", "pe",
        "se", "ko", "ne", "ka", "ki", "ke"
    )
    private val ENGLISH_LATIN_MARKERS = setOf(
        "hello", "hi", "hey", "what", "what's", "when", "where", "why", "how", "who", "which",
        "the", "is", "are", "am", "was", "were", "be", "been", "being", "can", "could",
        "would", "should", "will", "please", "thanks", "thank", "you", "your", "we", "they",
        "he", "she", "this", "that", "these", "those", "have", "has", "had", "do", "does",
        "did", "open", "show", "tell", "find", "help", "need", "want", "like", "weather",
        "today", "tomorrow", "yesterday", "good", "great", "bad", "time", "name", "app",
        "for", "with", "from", "about", "because", "and", "but", "or"
    )
    private val MARATHI_LATIN_MARKERS = setOf(
        "ahe", "aahe", "aahes", "aahat", "aahot", "mala", "tula", "tumhi",
        "majha", "majhi", "majhe", "majhya", "tumhala", "aapan", "kay", "kaay",
        "kasa", "kashi", "kuthe", "kiti", "ithe", "tithe", "ata", "udya", "pahije",
        "nako", "zala", "zali", "zale", "kar", "kara", "pan", "mhanje", "mhanun",
        "chhan", "bara", "kas", "ahe"
    )
    private val HINDI_DEVANAGARI_MARKERS = setOf("आप", "कैसे", "हैं", "क्या", "है", "नमस्ते", "नहीं", "मुझे", "मैं", "तुम", "कहाँ", "क्यों", "करना", "करो", "बताओ", "अभी", "फिर", "बहुत", "चाहिए", "मेरा", "मेरी", "मेरे", "और", "लेकिन", "कौन", "कब")
    private val MARATHI_DEVANAGARI_MARKERS = setOf("आहे", "आहेत", "नाही", "मला", "तुला", "तुम्ही", "माझा", "माझी", "माझे", "काय", "कसा", "कशी", "कुठे", "पाहिजे", "पण", "म्हणजे", "आणि", "झाले", "होते", "करा", "करतो", "करते", "आहोत")
    private val SANSKRIT_DEVANAGARI_MARKERS = setOf("अस्ति", "भवति", "भवन्ति", "अहम्", "त्वम्", "भवान्", "भवती", "किम्", "कथम्", "कुत्र", "गच्छामि", "करोति", "विद्या", "धर्मः", "नमः", "अस्मि", "वदतु")

    private fun isCombiningMark(ch: Char): Boolean = when (Character.getType(ch)) {
        Character.NON_SPACING_MARK.toInt(),
        Character.COMBINING_SPACING_MARK.toInt(),
        Character.ENCLOSING_MARK.toInt() -> true
        else -> false
    }

    private fun isWordInScript(word: String, script: Character.UnicodeScript): Boolean {
        var hasLetter = false
        for (ch in word) {
            when {
                Character.isLetter(ch) -> {
                    if (Character.UnicodeScript.of(ch.code) != script) return false
                    hasLetter = true
                }
                ch == '\'' || isCombiningMark(ch) -> Unit
                else -> return false
            }
        }
        return hasLetter
    }

    /** Only languages with configured, verified voice models may reach the TTS gateway. */
    fun toVoiceModelLanguage(language: String): String? = when (language.trim().uppercase(Locale.ROOT)) {
        "HI", "HINDI", "HI-IN" -> "hi"
        "EN", "ENGLISH" -> "en"
        else -> null
    }

    fun detect(text: String): String = analyze(text).primaryLanguage

    fun analyze(text: String): Detection {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return Detection("UNKNOWN", emptyList(), emptyList(), false, "none")
        if (trimmed.length > 5_000) return Detection("UNKNOWN", emptyList(), emptyList(), false, "low")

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
                else -> "OTHER"
            }
            if (script != null && Character.isLetter(ch)) scriptCounts[script] = (scriptCounts[script] ?: 0) + 1
        }

        // Indic vowel signs, virama and nasalization marks are Unicode marks,
        // not letters. Keep them attached to their words or Devanagari markers
        // such as "हैं", "मला" and "गच्छामि" are split into unusable fragments.
        val normalized = Normalizer.normalize(trimmed, Normalizer.Form.NFC).lowercase(Locale.ROOT)
        val words = normalized
            .split(Regex("[^\\p{L}\\p{M}']+")).filter { it.isNotBlank() }
        val latinWords = words.filter { word -> isWordInScript(word, Character.UnicodeScript.LATIN) }
        val devanagariWords = words.filter { word -> isWordInScript(word, Character.UnicodeScript.DEVANAGARI) }
        val hasDevanagari = scriptCounts.containsKey("DEVANAGARI")
        val markerScores = linkedMapOf<String, Int>()
        fun score(name: String, tokens: List<String>, markers: Set<String>) {
            val count = tokens.count { it in markers }
            if (count > 0) markerScores[name] = (markerScores[name] ?: 0) + count
        }
        score("HINGLISH", latinWords, HINDI_LATIN_MARKERS)
        score("MARATHI", latinWords, MARATHI_LATIN_MARKERS)
        score("ENGLISH", latinWords, ENGLISH_LATIN_MARKERS)
        score("HINDI", devanagariWords, HINDI_DEVANAGARI_MARKERS)
        score("MARATHI", devanagariWords, MARATHI_DEVANAGARI_MARKERS)
        score("SANSKRIT", devanagariWords, SANSKRIT_DEVANAGARI_MARKERS)

        val rankedMarkers = markerScores.entries.sortedByDescending { it.value }
        val topMarker = rankedMarkers.firstOrNull()
        val secondMarker = rankedMarkers.getOrNull(1)
        val markerPrimary = topMarker?.takeIf { it.value > (secondMarker?.value ?: 0) }?.key
        val hasUnsupportedScript = scriptCounts.keys.any { it != "LATIN" && it != "DEVANAGARI" }
        val supportedScriptCount = scriptCounts.keys.count { it == "LATIN" || it == "DEVANAGARI" }
        val hasMixedScripts = supportedScriptCount > 1
        val hasMultipleLanguageMarkers = markerScores.keys.size > 1
        val hasHindiEvidence = (markerScores["HINDI"] ?: 0) > 0 || (markerScores["HINGLISH"] ?: 0) > 0
        val hasEnglishEvidence = (markerScores["ENGLISH"] ?: 0) > 0
        val hasThirdLanguageEvidence = (markerScores["MARATHI"] ?: 0) > 0 || (markerScores["SANSKRIT"] ?: 0) > 0
        val clearHindiEnglishMix = hasHindiEvidence && hasEnglishEvidence && !hasThirdLanguageEvidence
        val primary = when {
            hasUnsupportedScript -> "UNKNOWN"
            clearHindiEnglishMix -> "HINGLISH"
            hasMixedScripts || hasMultipleLanguageMarkers -> "UNKNOWN"
            markerPrimary != null -> markerPrimary
            latinWords.isNotEmpty() && !hasDevanagari && markerScores["ENGLISH"] != null -> "ENGLISH"
            else -> "UNKNOWN"
        }
        val languages = rankedMarkers
            .filter { it.value > 0 }
            .map { it.key }
            .distinct()
            .toMutableList()
            .apply {
                if (primary == "ENGLISH" && "ENGLISH" !in this) add("ENGLISH")
            }
        val scriptMix = scriptCounts.keys.filter { it == "LATIN" || it == "DEVANAGARI" }
        val codeSwitched = languages.size > 1 || scriptMix.size > 1
        val confidence = when {
            primary == "UNKNOWN" -> "low"
            (markerScores[primary] ?: 0) >= 2 -> "medium"
            else -> "low"
        }
        return Detection(primary, languages, scriptCounts.keys.toList(), codeSwitched, confidence)
    }
}
