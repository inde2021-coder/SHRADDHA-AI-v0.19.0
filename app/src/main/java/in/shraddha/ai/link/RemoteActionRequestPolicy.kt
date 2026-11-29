package \`in\`.shraddha.ai.link

/**
 * Strict Android-side allowlist for actions received from a paired Windows device.
 * Keep this contract aligned with ShraddhaAccessibilityService.applyRemoteAction.
 */
object RemoteActionRequestPolicy {
    private val allowedFields = mapOf(
        "tap" to setOf("kind", "x", "y"),
        "swipe" to setOf("kind", "x1", "y1", "x2", "y2"),
        "type" to setOf("kind", "text"),
        "click_text" to setOf("kind", "text"),
        "open_app" to setOf("kind", "appName"),
        "home" to setOf("kind"),
        "back" to setOf("kind"),
        "scroll" to setOf("kind"),
    )

    private val sensitiveText = Regex(
        "(?i)(password|passcode|one[- ]time\\s*(password|code|pin)|\\botp\\b|\\bpin\\b|cvv|cvc|verification code|security code|captcha|recovery phrase|पासवर्ड|ओटीपी|पिन|कैप्चा)"
    )

    fun isValid(action: Map<String, Any?>): Boolean {
        val kind = action["kind"] as? String ?: return false
        val fields = allowedFields[kind] ?: return false
        if (action.keys != fields) return false

        return when (kind) {
            "tap" -> normalized(action["x"]) && normalized(action["y"])
            "swipe" -> listOf("x1", "y1", "x2", "y2").all { normalized(action[it]) }
            "type" -> safeText(action["text"], 2000, rejectSensitive = true)
            "click_text" -> safeText(action["text"], 120, rejectSensitive = false)
            "open_app" -> {
                val name = action["appName"] as? String
                name != null && name.isNotBlank() && name.length <= 80 &&
                    name.none { it == '/' || it == '\\' || it == ':' || it.code == 0 } &&
                    !name.contains("..")
            }
            "home", "back", "scroll" -> true
            else -> false
        }
    }

    private fun normalized(value: Any?): Boolean {
        val number = value as? Number ?: return false
        val double = number.toDouble()
        return double.isFinite() && double in 0.0..1.0
    }

    private fun safeText(value: Any?, maxLength: Int, rejectSensitive: Boolean): Boolean {
        val text = value as? String ?: return false
        if (text.isBlank() || text.length > maxLength) return false
        return !rejectSensitive || !sensitiveText.containsMatchIn(text)
    }
}
