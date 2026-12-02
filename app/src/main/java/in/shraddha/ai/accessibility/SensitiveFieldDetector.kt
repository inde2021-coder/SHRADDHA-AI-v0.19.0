package `in`.shraddha.ai.accessibility

/** Shared conservative label detector for password, payment and verification controls. */
internal object SensitiveFieldDetector {
    // Keep English security keywords on token boundaries: "shipping" is not a PIN field.
    private val labels = Regex(
        """(?i)(?<![A-Za-z0-9])(?:password|passcode|one[ -]?time|otp|pin|cvv|cvc|security code|verification code|api[ -]?key|access[ -]?token|bearer[ -]?token|private[ -]?key|secret[ -]?key|recovery[ -]?phrase|seed[ -]?phrase|captcha|two[ -]?factor|2fa|mfa|upi|account number|card number|bank|payment|account|card|wallet)(?![A-Za-z0-9])|पासवर्ड|ओटीपी|पिन|गुप्त कोड|गुप्त कुंजी|सत्यापन कोड|सुरक्षा कोड|कैप्चा|यूपीआई|बैंक|बँक|भुगतान|पेमेंट|भरणा|खाता|खाते|कार्ड|वॉलेट"""
    )

    private val privateIdentifiers = Regex(
        """(?<!\d)\d{12}(?!\d)|\b[A-Z]{5}\d{4}[A-Z]\b"""
    )
    private val cardNumberCandidates = Regex("""(?<!\d)(?:\d[ -]?){12,18}\d(?!\d)""")

    /** Redact national identifiers and Luhn-valid payment-card numbers from OCR output. */
    fun containsPrivateIdentifier(value: String): Boolean {
        if (privateIdentifiers.containsMatchIn(value)) return true
        return cardNumberCandidates.findAll(value).any { match ->
            val digits = match.value.filter(Char::isDigit)
            if (digits.length !in 13..19) return@any false
            var sum = 0
            var doubleDigit = false
            for (index in digits.indices.reversed()) {
                var digit = digits[index].digitToInt()
                if (doubleDigit) {
                    digit *= 2
                    if (digit > 9) digit -= 9
                }
                sum += digit
                doubleDigit = !doubleDigit
            }
            sum % 10 == 0
        }
    }

    fun isSensitive(password: Boolean, nearbyLabels: Iterable<String>): Boolean {
        if (password) return true
        return nearbyLabels.any { it.isNotBlank() && labels.containsMatchIn(it) }
    }
}
