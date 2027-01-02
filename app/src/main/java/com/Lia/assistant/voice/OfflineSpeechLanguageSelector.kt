package com.Lia.assistant.voice

/** Script and common-word heuristic for choosing between the two offline ASR transcripts. */
internal object OfflineSpeechLanguageSelector {
    private val hindiWords = setOf("है", "हैं", "और", "मैं", "आप", "क्या", "को", "का", "की", "से", "में", "नहीं", "करो", "बताओ", "मुझे", "यह", "वह", "हो", "था", "थी", "थे", "कृपया")
    private val romanHindiWords = setOf("hai", "hain", "aur", "main", "aap", "kya", "ko", "ka", "ki", "se", "mein", "nahi", "karo", "batao", "mujhe", "yeh", "woh", "ho", "tha", "thi", "the", "kripya", "suno", "sunao")
    private val englishWords = setOf("the", "a", "an", "is", "are", "you", "i", "we", "please", "what", "how", "can", "could", "open", "close", "show", "play", "turn", "off", "on", "hello", "hi", "thanks", "tell", "me", "about", "do", "does", "where", "when", "why")

    fun select(hindiText: String, englishText: String): IndicConformerRuntime.Language? {
        if (hindiText.isBlank() && englishText.isBlank()) return null
        val hindiScript = hindiText.count { it in '\u0900'..'\u097F' }
        val hindiLatin = hindiText.count { it in 'A'..'Z' || it in 'a'..'z' }
        val englishLatin = englishText.count { it in 'A'..'Z' || it in 'a'..'z' }
        val englishDevanagari = englishText.count { it in '\u0900'..'\u097F' }
        val hindiTokens = hindiText.lowercase().split(Regex("\\s+")).map { it.trim(',', '.', '?', '!') }
        val englishTokens = englishText.lowercase().split(Regex("\\s+")).map { it.trim(',', '.', '?', '!') }
        val hindiLexical = hindiTokens.count { it in hindiWords }
        val romanHindiLexical = hindiTokens.count { it in romanHindiWords }
        val englishLexical = englishTokens.count { it in englishWords }

        val hindiScore = if (hindiText.isBlank()) -1.0 else
            hindiScript.toDouble() / (hindiScript + hindiLatin).coerceAtLeast(1) +
                (hindiLexical * 0.2).coerceAtMost(0.8) +
                (romanHindiLexical * 0.25).coerceAtMost(1.25)
        val englishScore = if (englishText.isBlank()) -1.0 else
            englishLatin.toDouble() / (englishLatin + englishDevanagari).coerceAtLeast(1) +
                (englishLexical * 0.2).coerceAtMost(0.8)

        return when {
            hindiLatin > 0 && romanHindiLexical >= 2 -> IndicConformerRuntime.Language.HINDI
            englishScore > hindiScore -> IndicConformerRuntime.Language.ENGLISH
            hindiScore > englishScore -> IndicConformerRuntime.Language.HINDI
            hindiScript > 0 -> IndicConformerRuntime.Language.HINDI
            else -> IndicConformerRuntime.Language.ENGLISH
        }
    }
}
