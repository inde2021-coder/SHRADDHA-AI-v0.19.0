package `in`.shraddha.ai.operator.learning

import java.util.Locale

data class TrainingStepDraft(
    val action: String,
    val targetLabel: String = "",
    val inputKey: String = "",
    val targetRole: String = "button"
)

/**
 * Parses a deliberately small, reviewable voice grammar for App Training Lab.
 * It only fills the form; it never performs the described action or stores live values.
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

        Regex("^(?:click|tap|क्लिक|टैप)(?: करो)?\\s+(.+)$", RegexOption.IGNORE_CASE)
            .matchEntire(text)?.let { match ->
                val label = cleanLabel(match.groupValues[1]) ?: return null
                return TrainingStepDraft("CLICK", label, targetRole = "button")
            }

        Regex("^(?:type|enter)\\s+([A-Za-z][A-Za-z0-9_]{0,79})\\s+(?:in|into)\\s+(.+)$", RegexOption.IGNORE_CASE)
            .matchEntire(text)?.let { match ->
                val key = cleanVariable(match.groupValues[1]) ?: return null
                val label = cleanLabel(match.groupValues[2]) ?: return null
                return TrainingStepDraft("TYPE", label, key, "field")
            }

        Regex("^(?:टाइप|लिखो)\\s+([A-Za-z][A-Za-z0-9_]{0,79})\\s+(?:फील्ड|क्षेत्र)\\s+(.+?)(?:\\s+में)?$", RegexOption.IGNORE_CASE)
            .matchEntire(text)?.let { match ->
                val key = cleanVariable(match.groupValues[1]) ?: return null
                val label = cleanLabel(match.groupValues[2]) ?: return null
                return TrainingStepDraft("TYPE", label, key, "field")
            }

        Regex("^(?:select file|choose file|फ़ाइल चुनो|फाइल चुनो)\\s+([A-Za-z][A-Za-z0-9_.-]{0,99})$", RegexOption.IGNORE_CASE)
            .matchEntire(text)?.let { match ->
                val key = cleanVariable(match.groupValues[1]) ?: return null
                return TrainingStepDraft("SELECT_FILE", inputKey = key, targetRole = "upload")
            }

        if (normalized in setOf("back", "go back", "वापस", "पीछे जाओ")) {
            return TrainingStepDraft("BACK", targetRole = "menu")
        }
        if (normalized in setOf("scroll", "scroll down", "स्क्रॉल", "नीचे स्क्रॉल")) {
            return TrainingStepDraft("SCROLL", targetRole = "label")
        }
        return null
    }

    private fun cleanLabel(raw: String): String? {
        val value = raw.trim().trimEnd('.', ',', ';')
        if (value.isBlank() || value.length > 100 || value.any { it.isISOControl() } || sensitiveTrainingText.containsMatchIn(value)) return null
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
