package com.Lia.assistant.language

import java.text.Normalizer

/** Pure guards shared by the Android translation UI and runtime. */
internal object OfflineTranslationPolicy {
    const val MAX_INPUT_CHARS = 5_000
    const val MAX_OUTPUT_CHARS = 10_000
    private val supportedCodes = setOf("en", "hi", "mr")

    fun isSupported(code: String): Boolean = code.lowercase() in supportedCodes

    fun resolveSourceCode(selection: String, detectedLanguage: String): String {
        val selected = selection.trim().lowercase()
        if (selected != "auto") {
            require(isSupported(selected)) { "चुनी गई स्रोत भाषा इस ऑफ़लाइन अनुवाद इंजन में उपलब्ध नहीं है।" }
            return selected
        }
        val detected = when (detectedLanguage.trim().uppercase()) {
            "ENGLISH" -> "en"
            "HINDI" -> "hi"
            "MARATHI" -> "mr"
            "SANSKRIT" -> throw IllegalArgumentException("Sanskrit की पहचान हुई, लेकिन Android ऑफ़लाइन अनुवाद में अभी Sanskrit उपलब्ध नहीं है।")
            "POWARI", "PAWARI" -> throw IllegalArgumentException("Powari के लिए प्रमाणित ऑफ़लाइन अनुवाद मॉडल उपलब्ध नहीं है।")
            else -> throw IllegalArgumentException("भाषा स्पष्ट नहीं है या मिश्रित है। स्रोत भाषा स्वयं चुनें।")
        }
        return detected
    }

    private val pcSupportedCodes = setOf("hi", "en", "mr", "sa")

    /** Resolve the source for the paired Windows IndicTrans2 runtime without guessing mixed text. */
    fun resolvePcSourceCode(selection: String, detectedLanguage: String): String {
        val selected = selection.trim().lowercase()
        if (selected != "auto") {
            require(selected in pcSupportedCodes) { "चुनी गई स्रोत भाषा Windows offline translation में उपलब्ध नहीं है।" }
            return selected
        }
        return when (detectedLanguage.trim().uppercase()) {
            "HINDI" -> "hi"
            "ENGLISH" -> "en"
            "MARATHI" -> "mr"
            "SANSKRIT" -> "sa"
            else -> throw IllegalArgumentException("Auto पहचान स्पष्ट नहीं है या text मिश्रित है। स्रोत भाषा स्वयं चुनें।")
        }
    }

    fun canUsePcTranslation(source: String, target: String): Boolean =
        source in pcSupportedCodes && target in pcSupportedCodes && source != target

    fun canTranslate(source: String, target: String, installedCodes: Set<String>): Boolean =
        isSupported(source) && isSupported(target) &&
            source != target && source in installedCodes && target in installedCodes

    fun normalizeInput(value: String): String {
        val normalized = Normalizer.normalize(value.trim(), Normalizer.Form.NFC)
        require(normalized.isNotEmpty()) { "अनुवाद के लिए पहले टेक्स्ट लिखें।" }
        require('\u0000' !in normalized) { "अनुवाद टेक्स्ट में अमान्य null character है।" }
        require(normalized.length <= MAX_INPUT_CHARS) {
            "एक बार में अधिकतम $MAX_INPUT_CHARS अक्षर अनुवाद किए जा सकते हैं।"
        }
        return normalized
    }

    fun validateOutput(value: String): String {
        require(value.isNotBlank()) { "स्थानीय अनुवाद ने खाली परिणाम दिया।" }
        require('\u0000' !in value) { "स्थानीय अनुवाद परिणाम में अमान्य null character है।" }
        require(value.length <= MAX_OUTPUT_CHARS) { "अनुवाद परिणाम निर्धारित सीमा से बड़ा है।" }
        return Normalizer.normalize(value, Normalizer.Form.NFC)
    }
}
