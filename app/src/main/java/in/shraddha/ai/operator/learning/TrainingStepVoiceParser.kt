package `in`.shraddha.ai.operator.learning

import java.util.Locale

data class TrainingStepDraft(
    val action: String,
    val targetLabel: String = "",
    val inputKey: String = "",
    val targetRole: String = "button",
    val scrollDirection: String = "DOWN",
    val swipeDirection: String = "UP"
)

/**
 * Parses reviewable, value-free voice instructions for App Training Lab.
 * Parsing only fills a draft; it never executes an action or stores live values.
 */
object TrainingStepVoiceParser {
    private val sensitiveTrainingText = Regex(
        "(?i)\\b(password|passcode|otp|pin|cvv|cvc|captcha|bank|payment|secret|recovery|security code|verification code)\\b|पासवर्ड|ओटीपी|पिन|बैंक|भुगतान|पेमेंट|गुप्त कुंजी|सुरक्षा कोड|सत्यापन कोड"
    )

    fun parse(raw: String): TrainingStepDraft? {
        if (raw.length > 240 || raw.any { it.isISOControl() }) return null
        val text = raw.trim().replace(Regex("\\s+"), " ")
        if (text.isBlank() || text.length > 240) return null
        val normalized = text.lowercase(Locale.ROOT)

        // Long press is separate because it can expose context menus and always requires approval.
        val longPressPatterns = listOf(
            Regex("^(?:long\\s+press|long\\s+click|press\\s+and\\s+hold)\\s+(?:on\\s+)?(.+)$", RegexOption.IGNORE_CASE),
            Regex("^(?:देर\\s+तक\\s+दबाओ|लंबा\\s+दबाओ|लंबे\\s+समय\\s+तक\\s+दबाओ)\\s+(.+)$", RegexOption.IGNORE_CASE)
        )
        for (pattern in longPressPatterns) {
            pattern.matchEntire(text)?.let { match ->
                val label = cleanLabel(match.groupValues[1]) ?: return null
                return TrainingStepDraft("LONG_CLICK", label, targetRole = "button")
            }
        }

        // Button commands: "click Search", "tap the Save button", "बटन सेव दबाओ".
        val clickPatterns = listOf(
            Regex("^(?:click|tap|press)(?:\\s+on)?(?:\\s+(?:the|button))?(?:\\s+करो)?\\s+(.+)$", RegexOption.IGNORE_CASE),
            Regex("^(?:क्लिक|टैप)(?:\\s+(?:करो|करें))?(?:\\s+(?:पर|बटन))?\\s+(.+)$", RegexOption.IGNORE_CASE),
            Regex("^(?:बटन|लिंक)\\s+(.+?)\\s+(?:दबाओ|दबाएँ|क्लिक करो|खोलो)$", RegexOption.IGNORE_CASE),
            Regex("^बटन\\s+(.+?)\\s+(?:दबाओ|दबाएँ|क्लिक करो)$", RegexOption.IGNORE_CASE),
            Regex("^(.+?)\\s+बटन\\s+(?:दबाओ|दबाएँ)$", RegexOption.IGNORE_CASE)
        )
        for (pattern in clickPatterns) {
            pattern.matchEntire(text)?.let { match ->
                val label = cleanLabel(match.groupValues[1]) ?: return null
                return TrainingStepDraft("CLICK", label, targetRole = "button")
            }
        }

        val swipeDirection = when (normalized) {
            "swipe up", "ऊपर स्वाइप", "स्वाइप ऊपर" -> "UP"
            "swipe down", "नीचे स्वाइप", "स्वाइप नीचे" -> "DOWN"
            "swipe left", "बाएँ स्वाइप", "बाएं स्वाइप", "स्वाइप बाएँ", "स्वाइप बाएं" -> "LEFT"
            "swipe right", "दाएँ स्वाइप", "दाएं स्वाइप", "स्वाइप दाएँ", "स्वाइप दाएं" -> "RIGHT"
            else -> null
        }
        if (swipeDirection != null) {
            return TrainingStepDraft("SWIPE", targetRole = "label", swipeDirection = swipeDirection)
        }

        // Variable keys represent values supplied at run time; actual spoken values are rejected.
        val typePatterns = listOf(
            Regex("^(?:type|enter|fill)\\s+([A-Za-z][A-Za-z0-9_.-]{0,99})\\s+(?:in|into)\\s+(?:the\\s+)?(.+?)(?:\\s+field)?$", RegexOption.IGNORE_CASE),
            Regex("^(?:fill|type|enter)\\s+(?:the\\s+)?(.+?)\\s+field\\s+with\\s+([A-Za-z][A-Za-z0-9_.-]{0,99})$", RegexOption.IGNORE_CASE),
            Regex("^(?:टाइप|लिखो|भरें|भरो)\\s+([A-Za-z][A-Za-z0-9_.-]{0,99})\\s+(?:फील्ड|क्षेत्र)\\s+(.+?)(?:\\s+में)?$", RegexOption.IGNORE_CASE),
            Regex("^(?:फील्ड|क्षेत्र)\\s+(.+?)\\s+में\\s+([A-Za-z][A-Za-z0-9_.-]{0,99})\\s+(?:भरो|भरें|लिखो)$", RegexOption.IGNORE_CASE)
        )
        for ((index, pattern) in typePatterns.withIndex()) {
            pattern.matchEntire(text)?.let { match ->
                val reversed = index == 1 || index == 3
                val key = cleanVariable(if (reversed) match.groupValues[2] else match.groupValues[1]) ?: return null
                val label = cleanLabel(if (reversed) match.groupValues[1] else match.groupValues[2]) ?: return null
                return TrainingStepDraft("TYPE", label, key, "field")
            }
        }

        Regex("^(?:select file|choose file|attach file|फ़ाइल चुनो|फाइल चुनो|फ़ाइल लगाओ|फाइल लगाओ)\\s+([A-Za-z][A-Za-z0-9_.-]{0,99})$", RegexOption.IGNORE_CASE)
            .matchEntire(text)?.let { match ->
                val key = cleanVariable(match.groupValues[1]) ?: return null
                return TrainingStepDraft("SELECT_FILE", inputKey = key, targetRole = "upload")
            }

        if (normalized in setOf("back", "go back", "वापस", "पीछे जाओ", "एक कदम पीछे")) {
            return TrainingStepDraft("BACK", targetRole = "menu")
        }
        if (normalized in setOf("scroll", "scroll down", "नीचे स्क्रॉल", "नीचे जाओ", "स्क्रॉल नीचे")) {
            return TrainingStepDraft("SCROLL", targetRole = "label", scrollDirection = "DOWN")
        }
        if (normalized in setOf("scroll up", "ऊपर स्क्रॉल", "ऊपर जाओ", "स्क्रॉल ऊपर")) {
            return TrainingStepDraft("SCROLL", targetRole = "label", scrollDirection = "UP")
        }
        return null
    }

    private fun cleanLabel(raw: String): String? {
        val value = raw.trim().trimEnd('.', ',', ';')
        if (value.isBlank() || value.length > 100 || value.any { it.isISOControl() } || sensitiveTrainingText.containsMatchIn(value)) return null
        // A label must identify a UI target, not contain a literal value to be typed.
        if (value.split(Regex("\\s+")).size > 12) return null
        return value
    }

    private fun cleanVariable(raw: String): String? {
        val value = raw.trim()
        val words = value.replace(Regex("[_.-]"), " ")
        if (!Regex("^[A-Za-z][A-Za-z0-9]*[_.-][A-Za-z0-9_.-]{0,98}$").matches(value) ||
            sensitiveTrainingText.containsMatchIn(words)) return null
        return value
    }
}
