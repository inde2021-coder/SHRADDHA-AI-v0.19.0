package `in`.shraddha.ai.operator.learning

/** Detects likely interactive sign-in gates without reading editable field contents. */
internal object AuthenticationScreenPolicy {
    private val loginPrompt = Regex(
        "(?i)(sign\\s*in|log\\s*in|login|enter credentials|welcome back|account access|साइन.?इन|लॉग.?इन|खाते में प्रवेश|प्रवेश करें)"
    )
    private val verificationPrompt = Regex(
        "(?i)(verification code|one.?time code|two.?factor|two.?step|security code|verify your identity|otp|ओटीपी|सत्यापन कोड|पहचान सत्यापित)"
    )
    private val identityField = Regex(
        "(?i)(email|e-mail|username|user.?id|phone number|mobile number|ईमेल|यूज़र.?नेम|उपयोगकर्ता नाम|मोबाइल नंबर|फोन नंबर)"
    )
    private val otpField = Regex(
        "(?i)(otp|one.?time|verification code|security code|passcode|ओटीपी|सत्यापन कोड)"
    )

    fun requiresManualSignIn(
        visibleNonEditableText: Collection<String>,
        hasPasswordField: Boolean,
        editableFieldLabels: Collection<String>
    ): Boolean {
        val visible = visibleNonEditableText.filter { it.isNotBlank() }.joinToString(" ")
        val labels = editableFieldLabels.filter { it.isNotBlank() }
        val hasIdentityField = labels.any { identityField.containsMatchIn(it) }
        val hasOtpField = labels.any { otpField.containsMatchIn(it) }
        return (loginPrompt.containsMatchIn(visible) && (hasPasswordField || hasIdentityField)) ||
            (verificationPrompt.containsMatchIn(visible) && hasOtpField)
    }
}
