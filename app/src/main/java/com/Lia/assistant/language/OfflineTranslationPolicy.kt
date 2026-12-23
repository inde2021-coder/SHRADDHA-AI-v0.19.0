package com.Lia.assistant.language

/** Pure guards shared by the Android translation UI and runtime. */
internal object OfflineTranslationPolicy {
    const val MAX_INPUT_CHARS = 5_000
    const val MAX_OUTPUT_CHARS = 10_000
    private val supportedCodes = setOf("en", "hi", "mr")

    fun isSupported(code: String): Boolean = code.lowercase() in supportedCodes

    fun canTranslate(source: String, target: String, installedCodes: Set<String>): Boolean =
        isSupported(source) && isSupported(target) &&
            source != target && source in installedCodes && target in installedCodes

    fun normalizeInput(value: String): String {
        val normalized = value.trim()
        require(normalized.isNotEmpty()) { "अनुवाद के लिए पहले टेक्स्ट लिखें।" }
        require(normalized.length <= MAX_INPUT_CHARS) {
            "एक बार में अधिकतम $MAX_INPUT_CHARS अक्षर अनुवाद किए जा सकते हैं।"
        }
        return normalized
    }

    fun validateOutput(value: String): String {
        require(value.isNotBlank()) { "स्थानीय अनुवाद ने खाली परिणाम दिया।" }
        require(value.length <= MAX_OUTPUT_CHARS) { "अनुवाद परिणाम निर्धारित सीमा से बड़ा है।" }
        return value
    }
}
