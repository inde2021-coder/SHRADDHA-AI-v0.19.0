package `in`.shraddha.ai.link

/**
 * Android receiver allowlist for authenticated phone-to-phone remote actions.
 * Keep this contract aligned with ShraddhaAccessibilityService.applyRemoteAction.
 */
object PhoneRemoteActionPolicy {
    private val allowedFields = mapOf(
        "tap" to setOf("kind", "x", "y"),
        "swipe" to setOf("kind", "x1", "y1", "x2", "y2"),
        "type" to setOf("kind", "text"),
        "click_text" to setOf("kind", "text"),
        "open_app" to setOf("kind", "appName"),
        "home" to setOf("kind"),
        "back" to setOf("kind"),
        "scroll" to setOf("kind")
    )

    fun isValid(fields: Map<String, Any?>): Boolean {
        val kind = fields["kind"] as? String ?: return false
        val expected = allowedFields[kind] ?: return false
        if (fields.keys != expected) return false

        fun normalizedCoordinate(key: String): Boolean {
            val value = fields[key] as? Number ?: return false
            val number = value.toDouble()
            return number.isFinite() && number in 0.0..1.0
        }

        return when (kind) {
            "tap" -> normalizedCoordinate("x") && normalizedCoordinate("y")
            "swipe" -> listOf("x1", "y1", "x2", "y2").all(::normalizedCoordinate)
            "type" -> {
                val value = fields["text"] as? String ?: return false
                value.isNotBlank() && value.length <= 2000 && !containsSecretPrompt(value)
            }
            "click_text" -> {
                val value = fields["text"] as? String ?: return false
                value.isNotBlank() && value.length <= 120
            }
            "open_app" -> {
                val value = fields["appName"] as? String ?: return false
                value.isNotBlank() && value.length <= 80 &&
                    value.none { it == '/' || it == '\\' || it == ':' || it == '\u0000' } &&
                    !value.contains("..")
            }
            "home", "back", "scroll" -> true
            else -> false
        }
    }

    private fun containsSecretPrompt(value: String): Boolean {
        val normalized = value.lowercase()
        val blocked = listOf(
            "password", "passcode", "one-time password", "one time password",
            "verification code", "security code", "captcha", "recovery phrase",
            "upi pin", "bank pin", "cvv", "cvc", "otp"
        )
        return blocked.any { normalized.contains(it) } ||
            Regex("\\bpin\\b", RegexOption.IGNORE_CASE).containsMatchIn(value)
    }
}
