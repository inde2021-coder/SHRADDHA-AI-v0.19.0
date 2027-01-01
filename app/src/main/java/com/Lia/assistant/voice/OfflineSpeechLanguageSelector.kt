package com.Lia.assistant.voice

/** Script and common-word heuristic for choosing between the two offline ASR transcripts. */
internal object OfflineSpeechLanguageSelector {
    private val hindiWords = setOf("है", "हैं", "और", "मैं", "आप", "क्या", "को", "का", "की", "से", "में", "नहीं", "करो", "बताओ", "मुझे", "यह", "वह", "हो", "था", "थी", "थे", "कृपया")
    private val englishWords = setOf("the", "a", "an", "is", "are", "you", "i", "we", "please", "what", "how", "can", "could", "open", "close", "show", "play", "turn", "off", "on", "hello", "hi", "thanks", "tell", "me", "about", "do", "does", "where", "when", "why")

    fun select(hindiText: String, englishText: String): IndicConformerRuntime.Language? {
        if (hindiText.isBlank() && englishText.isBlank()) return null
        val hindiScript = hindiText.count { it in '\u0900'..'\u097F' }
        val hindiLatin = hindiText.count { it in 'A'..'Z' || it in 'a'..'z' }
        val englishLatin = englishText.count { it in 'A'..'Z' || it in 'a'..'z' }
        val englishDevanagari = englishText.count { it in '\u0900'..'\u097F' }
        val hindiLexical = hindiText.split(Regex("\\s+"))
            .count { it.trim('।', ',', '.', '?', '!') in hindiWords }
        val englishLexical = englishText.lowercase().split(Regex("\\s+"))
            .count { it.trim(',', '.', '?', '!', '\\'', '"') in englishWords }

        val hindiScore = if (hindiText.isBlank()) -1.0 else
            hindiScript.toDouble() / (hindiScript + hindiLatin).coerceAtLeast(1) +
                (hindiLexical * 0.2).coerceAtMost(0.8)
        val englishScore = if (englishText.isBlank()) -1.0 else
            englishLatin.toDouble() / (englishLatin + englishDevanagari).coerceAtLeast(1) +
                (englishLexical * 0.2).coerceAtMost(0.8)

        return when {
            englishScore > hindiScore -> IndicConformerRuntime.Language.ENGLISH
            hindiScore > englishScore -> IndicConformerRuntime.Language.HINDI
            hindiScript > 0 -> IndicConformerRuntime.Language.HINDI
            else -> IndicConformerRuntime.Language.ENGLISH
        }
    }
}
