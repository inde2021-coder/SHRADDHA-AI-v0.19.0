package `in`.shraddha.ai.operator.website

/** Prevents authentication, verification and personal-identifier controls from entering AI-visible Runner inventory. */
internal object AkkpsSensitiveFieldPolicy {
    private val sensitiveLabel = Regex(
        "(?i)\\b(password|passcode|otp|one.?time|pin|cvv|cvc|captcha|verification|security.?code|api.?key|access.?token|bearer.?token|private.?key|client.?secret|refresh.?token|secret.?key|recovery.?phrase|seed.?phrase|two.?factor|2fa|mfa|bank|payment|upi|account|card|wallet|aadhaar|aadhar|pan|national.?id|identity.?number|farmer.?id|registration.?number|phone|mobile|voter.?id|driving.?licen[cs]e)\\b|" +
            "पासवर्ड|ओटीपी|पिन|कैप्चा|सुरक्षा कोड|गुप्त कुंजी|सत्यापन कोड|" +
            "बैंक|बँक|भुगतान|पेमेंट|भरणा|यूपीआई|खाता|खाते|कार्ड|वॉलेट|" +
            "आधार|मोबाइल|फोन|किसान आईडी|पंजीयन क्रमांक|पंजीकरण संख्या|मतदाता पहचान"
    )
    private val sensitiveTypes = setOf("password", "hidden", "file")

    fun isSensitive(type: String?, label: String?): Boolean =
        type.orEmpty().trim().lowercase() in sensitiveTypes ||
            sensitiveLabel.containsMatchIn(label.orEmpty())
}
