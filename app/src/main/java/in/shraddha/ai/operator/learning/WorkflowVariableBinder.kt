package `in`.shraddha.ai.operator.learning

import java.util.Locale

/**
 * Binds only explicitly labelled, non-sensitive values from the current user command.
 * No guessing, model extraction, secret capture, or persistence is performed here.
 */
internal object WorkflowVariableBinder {
    private val forbiddenKey = Regex(
        "(?i)(password|passwd|passcode|otp|one.?time|pin|cvv|cvc|secret|token|credential|api.?key|private.?key|recovery|seed|bank|upi|पासवर्ड|ओटीपी|पिन|गुप्त|यूपीआई)"
    )
    private val forbiddenValue = Regex(
        "(?i)(password|passwd|passcode|otp|one.?time code|cvv|cvc|api.?key|access.?token|refresh.?token|bearer|authorization|secret key|recovery phrase|seed phrase|पासवर्ड|ओटीपी|पिन|गुप्त कुंजी)"
    )

    fun bind(command: String, steps: List<LearnedStep>): Map<String, String> {
        if (command.isBlank() || command.length > 4_000) return emptyMap()
        val result = linkedMapOf<String, String>()
        steps.asSequence()
            .filter { it.action.equals("TYPE", ignoreCase = true) }
            .map { it.inputTemplate.trim() }
            .distinct()
            .forEach { key ->
                if (!isBindableKey(key)) return@forEach
                val escaped = Regex.escape(key)
                val pattern = Regex(
                    "(?i)(?:^|[\\s,;])$escaped\\s*[:=]\\s*([^,;\\n\\r]{1,160})"
                )
                val match = pattern.find(command) ?: return@forEach
                val value = match.groupValues.getOrNull(1)?.trim()?.trim('"', '\'')?.trim().orEmpty()
                if (value.isBlank() || value.length > 160 ||
                    value.any { it.isISOControl() } ||
                    forbiddenValue.containsMatchIn(value) ||
                    value.contains("://") ||
                    value.contains("@") && value.substringAfter("@").contains(".")) return@forEach
                result[key] = value
            }
        return result
    }

    fun isBindableKey(key: String): Boolean =
        key.length in 1..80 &&
            key.matches(Regex("[A-Za-z][A-Za-z0-9_.-]*")) &&
            !forbiddenKey.containsMatchIn(key)

    fun isSafeValue(value: String): Boolean =
        value.isNotBlank() && value.length <= 160 &&
            value.none { it.isISOControl() } &&
            !forbiddenValue.containsMatchIn(value)
}
