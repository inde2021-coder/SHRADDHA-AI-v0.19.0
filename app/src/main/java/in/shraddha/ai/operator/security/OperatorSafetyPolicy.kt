package `in`.shraddha.ai.operator.security

import java.text.Normalizer
import java.util.Locale

/** Central guardrails for actions planned by local or remote AI models. */
object OperatorSafetyPolicy {
    enum class Risk { LOW, CONFIRM, BLOCK }
    data class Decision(val risk: Risk, val reason: String)

    // Conservative by design: a generic "code" field may be an OTP or verification code.
    private val secretPattern = Regex(
        "(?i)(?:^|[^a-z0-9])(?:password|passcode|otp|code|one[\\s-]*time[\\s-]*(?:password|code)|onetime(?:password|code)|pin|cvv|cvc|security[\\s-]*code|verification[\\s-]*code|api[\\s-]*key|access[\\s-]*token|bearer[\\s-]*token|private[\\s-]*key|secret[\\s-]*key|recovery[\\s-]*(?:phrase|code)|seed[\\s-]*phrase|client[\\s-]*secret|refresh[\\s-]*token|two[\\s-]*factor|2fa|mfa|captcha|account[\\s-]*number|bank[\\s-]*account|payment[\\s-]*account|card[\\s-]*number|routing[\\s-]*number|sort[\\s-]*code|iban|swift[\\s-]*code|ifsc|aadhaar|aadhar|pan[\\s-]*number|passport[\\s-]*number|security[\\s-]*answer|recovery[\\s-]*key|wallet|upi)(?:$|[^a-z0-9])|पासवर्ड|ओटीपी|पिन|खाता[\\s-]*संख्या|कार्ड[\\s-]*नंबर|यूपीआई|आधार|पैन[\\s-]*नंबर|पासपोर्ट|बँक|बैंक|खाते|कार्ड|वॉलेट|गुप्त[\\s-]*कोड|सत्यापन[\\s-]*कोड"
    )
    // Keep this independent of the composite pattern: generic UI labels such as "Code" are sensitive too.
    private val genericCodePattern = Regex("""(?i)\bcode\b""")
    private val separatedSecretTokens = setOf("otp", "pin", "cvv", "ओटीपी", "पिन")
    private val zeroWidthCharacters = Regex("[\\u200B-\\u200D\\uFEFF]")
    private val destructiveWords = listOf("delete", "remove", "send", "pay", "transfer", "purchase", "buy", "publish", "post", "submit", "confirm", "place order", "share", "forward", "follow", "unfollow", "comment", "like", "लाइक", "हटाओ", "मिटाओ", "भुगतान", "पैसे भेज", "खरीद", "पोस्ट करो", "भेजो", "पुष्टि करो", "जमा करो", "हटवा", "मिटवा", "पेमेंट", "भरणा", "पैसे पाठवा", "खरेदी", "पोस्ट करा", "पाठवा", "पुष्टी करा", "जमा करा", "सामायिक करा")
    private val finalButtonLabels = setOf(
        "send", "send message", "submit", "pay", "pay now", "confirm", "delete", "remove", "publish", "post", "share", "forward", "follow", "unfollow", "comment", "like", "लाइक",
        "भेजें", "भेजो", "सबमिट", "भुगतान", "अभी भुगतान करें", "पुष्टि करें", "हटाएं", "मिटाएं", "प्रकाशित करें",
        "पाठवा", "भरा", "पुष्टी करा", "हटवा", "मिटवा", "प्रकाशित करा", "सामायिक करा"
    )
    private fun hasBoundedSafeInputs(
        action: String,
        target: String,
        value: String,
        expectedVisibleText: String,
        requiredContextText: String
    ): Boolean {
        val fields = listOf(
            action to 48,
            target to 200,
            value to 2_000,
            expectedVisibleText to 500,
            requiredContextText to 1_000
        )
        return fields.all { (text, limit) ->
            text.length <= limit && text.none {
                val type = Character.getType(it.code)
                (type == Character.CONTROL.toInt() && it !in charArrayOf('\n', '\r', '\t')) ||
                    type == Character.FORMAT.toInt()
            }
        }
    }

    private fun normalize(value: String): String =
        Normalizer.normalize(value, Normalizer.Form.NFKC)
            // Strip all Unicode control/format characters, not only common zero-width
            // marks, so bidi controls cannot split sensitive labels or action keywords.
            .replace(Regex("""[\p{Cc}\p{Cf}]"""), "")
            .replace(zeroWidthCharacters, "")
            .lowercase(Locale.ROOT)

    private fun containsSeparatedSecretLabel(value: String): Boolean {
        val tokens = value.split(Regex("[^\\p{L}\\p{M}\\p{N}]+")).filter { it.isNotBlank() }
        if (tokens.windowed(2, 1, partialWindows = false).any { pair ->
                pair.joinToString("") in separatedSecretTokens
            }) return true
        if (tokens.windowed(3, 1, partialWindows = false).any { group ->
                group.joinToString("") in separatedSecretTokens
            }) return true
        return false
    }

    fun assess(
        action: String,
        target: String = "",
        value: String = "",
        expectedVisibleText: String = "",
        explicitlyAuthorizedByUser: Boolean = false,
        requiredContextText: String = ""
    ): Decision {
        if (!hasBoundedSafeInputs(action, target, value, expectedVisibleText, requiredContextText)) {
            return Decision(Risk.BLOCK, "इनपुट बहुत लंबा है या उसमें छिपे नियंत्रण अक्षर हैं।")
        }
        val all = normalize("$action $target $value $expectedVisibleText $requiredContextText")
        // Message/body text is data, not an instruction to perform another side effect.
        // Classify destructive intent from the action and its target control only.
        val intent = normalize("$action $target")
        val tokens = all.split(Regex("[^\\p{L}\\p{N}]+"))
        if (secretPattern.containsMatchIn(all) || genericCodePattern.containsMatchIn(all) ||
            "code" in tokens || containsSeparatedSecretLabel(all)) {
            return Decision(Risk.BLOCK, "पासवर्ड, OTP, PIN या भुगतान-सुरक्षा जानकारी AI द्वारा नहीं भरी जाएगी।")
        }
        // A clearly dictated one-to-one message may proceed without an extra approval
        // prompt only when the planner binds an exact recipient and the live Operator
        // independently verifies that recipient immediately before dispatch. Broadcast
        // controls, generic "send" requests and every other side effect remain gated.
        val normalizedTarget = normalize(target).trim()
        val normalizedAction = normalize(action).trim()
        if (normalizedAction in setOf("long_click", "long press", "long_press")) {
            return Decision(Risk.CONFIRM, "Long press context menu खोल सकता है या item action बदल सकता है; पहले स्पष्ट पुष्टि आवश्यक है।")
        }
        val exactSendControl = normalizedTarget in setOf(
            "send", "send message", "send now", "send message now",
            "भेजें", "भेजो", "अभी भेजें", "सेंड", "अभी सेंड करें"
        )
        val normalizedRecipient = normalize(requiredContextText).trim()
        val broadcastOrGroupContext = Regex(
            """(?iu)(?:\b(?:all|everyone|everybody|group|broadcast|team|and|or)\b|सभी|सबको|ग्रुप|समूह|सर्व|सर्वांना|गट|टीम|आणि|और|[,/&;+])"""
        ).containsMatchIn(normalizedRecipient)
        val verifiedSendIntent = normalizedAction in setOf("click_text", "click", "tap") &&
            exactSendControl &&
            explicitlyAuthorizedByUser &&
            expectedVisibleText.isNotBlank() &&
            requiredContextText.isNotBlank() &&
            requiredContextText.length <= 160 &&
            !broadcastOrGroupContext &&
            !secretPattern.containsMatchIn(normalizedRecipient) &&
            !genericCodePattern.containsMatchIn(normalizedRecipient)
        val exactLikeControl = normalizedTarget in setOf("like", "like button", "लाइक", "पसंद")
        val verifiedLikeIntent = normalizedAction in setOf("click_text", "click", "tap") &&
            exactLikeControl &&
            explicitlyAuthorizedByUser &&
            normalize(expectedVisibleText).trim() in setOf("unlike", "liked", "पसंद किया", "पसंद किया गया") &&
            normalizedRecipient.isNotBlank() &&
            requiredContextText.length <= 160 &&
            !broadcastOrGroupContext &&
            !secretPattern.containsMatchIn(normalizedRecipient) &&
            !genericCodePattern.containsMatchIn(normalizedRecipient)
        val hasUngatedDestructiveAction = destructiveWords.any { word ->
            intent.contains(word) &&
                !(word == "send" && verifiedSendIntent) &&
                !(word in setOf("like", "लाइक") && verifiedLikeIntent)
        }
        if (hasUngatedDestructiveAction) return Decision(Risk.CONFIRM, "इस कार्रवाई से संदेश, भुगतान, खरीद, प्रकाशन या डेटा हट सकता है; स्पष्ट पुष्टि आवश्यक है।")
        if (intent.contains("accessibility settings") || intent.contains("unknown sources") || intent.contains("install apk")) return Decision(Risk.BLOCK, "सुरक्षा सेटिंग/अनजान APK की अनुमति AI स्वयं नहीं बदलेगा।")
        return Decision(Risk.LOW, "सामान्य कार्रवाई")
    }
}
