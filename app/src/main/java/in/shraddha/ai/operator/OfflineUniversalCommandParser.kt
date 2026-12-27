package `in`.shraddha.ai.operator

import java.text.Normalizer
import java.util.Locale

/**
 * Offline fast-path for unambiguous, low-risk commands.
 *
 * Handles explicit app launches and simple Home/Back navigation in Hindi, Sanskrit,
 * English and Hinglish. Unknown or sensitive commands continue to the consent-gated
 * Universal AI planner; this parser never guesses targets or fabricates text values.
 */
internal object OfflineUniversalCommandParser {
    data class Result(
        val step: OperatorStep? = null,
        val message: String = ""
    )

    private val prefixes = listOf(
        Regex("^(?:please\\s+)?(?:open|launch|start)\\s+(?:app\\s+)?(.+?)[.!?।॥]*$", RegexOption.IGNORE_CASE),
        Regex("^(?:कृपया\\s+)?(.+?)\\s+(?:app)?\\s*(?:खोलो|खोलना|खोल\\s+दो|खोलिए|चालू\\s+करो)[.!?।॥]*$", RegexOption.IGNORE_CASE),
        Regex("^(?:please\\s+)?(.+?)\\s+(?:kholo|kholna|khol\\s+do|chalu\\s+karo)[.!?।॥]*$", RegexOption.IGNORE_CASE),
        Regex("^(?:open|launch|start)\\s+(.+?)\\s+(?:app|application)[.!?।॥]*$", RegexOption.IGNORE_CASE)
    )

    fun parse(command: String): Result {
        val raw = Normalizer.normalize(command.trim(), Normalizer.Form.NFKC)
        if (raw.isBlank() || raw.length > 240 || raw.any { it.isISOControl() }) return Result(message = "कमांड खाली, बहुत लंबी या control characters वाली है।")
        val normalizedCommand = raw.lowercase(Locale.ROOT).replace(Regex("[\\p{Punct}\\s\\u0964\\u0965\\u200B-\\u200F\\uFEFF]+"), " ").trim()
        val swipe = Regex(
            "^(?:please\\s+)?swipe\\s+(up|down|left|right)\\s+(?:until|to reveal|until you see)\\s+(.+)$",
            RegexOption.IGNORE_CASE
        ).matchEntire(normalizedCommand)
        if (swipe != null) {
            val action = when (swipe.groupValues[1]) {
                "up" -> OperatorActionType.SWIPE_UP
                "down" -> OperatorActionType.SWIPE_DOWN
                "left" -> OperatorActionType.SWIPE_LEFT
                else -> OperatorActionType.SWIPE_RIGHT
            }
            val expected = swipe.groupValues[2].trim()
            if (expected.isNotBlank() && expected.length <= 120) return Result(
                step = OperatorStep(action, expectedVisibleText = expected),
                message = "ऑफलाइन swipe कमांड पहचानी गई। नई स्क्रीन पर दिए गए टेक्स्ट की पुष्टि होगी।"
            )
        }
        val hindiSwipe = Regex(
            "^(?:कृपया\\s+)?(ऊपर|नीचे|बाएँ|बाएं|दाएँ|दाएं)\\s+स्वाइप\\s+(?:करो|करें)?\\s*(?:जब\\s+तक|जब\\s+तक\\s+कि)\\s+(.+)$",
            RegexOption.IGNORE_CASE
        ).matchEntire(normalizedCommand)
        if (hindiSwipe != null) {
            val action = when (hindiSwipe.groupValues[1]) {
                "ऊपर" -> OperatorActionType.SWIPE_UP
                "नीचे" -> OperatorActionType.SWIPE_DOWN
                "बाएँ", "बाएं" -> OperatorActionType.SWIPE_LEFT
                else -> OperatorActionType.SWIPE_RIGHT
            }
            val expected = hindiSwipe.groupValues[2].trim()
            if (expected.isNotBlank() && expected.length <= 120) return Result(
                step = OperatorStep(action, expectedVisibleText = expected),
                message = "ऑफलाइन swipe कमांड पहचानी गई। नई स्क्रीन पर दिए गए टेक्स्ट की पुष्टि होगी।"
            )
        }
        val longPress = Regex(
            "^(?:please\\s+)?(?:long\\s+press|long\\s+click)\\s+(?:on\\s+)?(.+?)\\s+(?:until|and\\s+wait\\s+for)\\s+(.+)$",
            RegexOption.IGNORE_CASE
        ).matchEntire(normalizedCommand)
        if (longPress != null) {
            val target = longPress.groupValues[1].trim()
            val expected = longPress.groupValues[2].trim()
            if (target.isNotBlank() && target.length <= 120 && expected.isNotBlank() && expected.length <= 120) {
                return Result(
                    step = OperatorStep(OperatorActionType.LONG_CLICK, target = target,
                        expectedVisibleText = expected, requiresConfirmation = true),
                    message = "Long-press कमांड पहचानी गई। Target की uniqueness और आपकी पुष्टि आवश्यक है।"
                )
            }
        }
        val hindiLongPress = Regex(
            "^(?:कृपया\\s+)?(.+?)\\s+(?:पर|को)\\s+(?:देर\\s+तक\\s+दबाओ|देर\\s+तक\\s+दबाएँ|देर\\s+तक\\s+दबाएं|देर\\s+तक\\s+दबाकर\\s+रखो|देर\\s+तक\\s+दबाकर\\s+रखें|दबाकर\\s+रखो|दबाकर\\s+रखें|दबाकर\\s+रखिए|लंबे\\s+समय\\s+तक\\s+दबाओ|लंबे\\s+समय\\s+तक\\s+दबाएँ|लंबे\\s+समय\\s+तक\\s+दबाएं|लॉन्ग\\s+प्रेस\\s+करो|लॉन्ग\\s+प्रेस\\s+करें)\\s+(?:जब\\s+तक|और\\s+फिर)\\s+(.+)$",
            RegexOption.IGNORE_CASE
        ).matchEntire(normalizedCommand)
        if (hindiLongPress != null) {
            val target = hindiLongPress.groupValues[1].trim()
            val expected = hindiLongPress.groupValues[2].trim()
            if (target.isNotBlank() && target.length <= 120 && expected.isNotBlank() && expected.length <= 120) {
                return Result(
                    step = OperatorStep(OperatorActionType.LONG_CLICK, target = target,
                        expectedVisibleText = expected, requiresConfirmation = true),
                    message = "Hindi long-press कमांड पहचानी गई। Target की uniqueness और आपकी पुष्टि आवश्यक है।"
                )
            }
        }
        val navigation = when (normalizedCommand) {
            "go home", "home", "go to home screen", "home screen par jao", "होम", "होम स्क्रीन", "होम स्क्रीन पर जाओ", "घर चलो", "गृहपृष्ठं गच्छ", "गृहं गच्छ" ->
                OperatorStep(OperatorActionType.HOME)
            "go back", "back", "back jao", "पीछे जाओ", "वापस जाओ", "वापस चलो", "प्रतिगच्छ", "पृष्ठतः गच्छ" ->
                OperatorStep(OperatorActionType.BACK)
            else -> null
        }
        if (navigation != null) return Result(step = navigation, message = "ऑफलाइन नेविगेशन कमांड पहचानी गई। कार्रवाई चलाने के लिए पुष्टि करें।")
        val sanskritApp = when (normalizedCommand) {
            "चित्रग्राहकं उद्घाटय", "चित्रयन्त्रं उद्घाटय" -> "Camera"
            "यूट्यूब उद्घाटय" -> "YouTube"
            "व्हाट्सएप उद्घाटय", "व्हाट्सऐप उद्घाटय" -> "WhatsApp"
            else -> null
        }
        if (sanskritApp != null) return Result(
            step = OperatorStep(OperatorActionType.OPEN_APP, target = sanskritApp),
            message = "Sanskrit offline app command recognized. Review and tap कमांड चलाएँ to confirm."
        )
        // Strip only explicit polite wrappers, never arbitrary words from an app name.
        // Voice recognition often returns "please" at the end or Hindi request wrappers.
        val launchText = raw
            .replace(Regex("^(?:मुझे\\s+|मेरे\\s+लिए\\s+)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+(?:please|प्लीज|कृपया)[.!?।]*$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+(?:है|हैं)[.!?।]*$", RegexOption.IGNORE_CASE), "")
        val target = prefixes.firstNotNullOfOrNull { pattern ->
            pattern.matchEntire(launchText)?.groupValues?.getOrNull(1)?.trim()
        }?.trim(' ', '.', '!', '?', '"', '\'', '“', '”', '।')
            ?.replace(Regex("\\s+"), " ")
            .orEmpty()
        if (target.isBlank()) return Result(message = "यह ऑफलाइन कमांड स्पष्ट नहीं है।")
        if (target.length > 80 || target.any { it.isISOControl() }) {
            return Result(message = "ऐप का नाम मान्य सीमा में नहीं है।")
        }
        val normalized = target.lowercase(Locale.ROOT)
        val canonicalTarget = when (normalized) {
            "कैमरा", "चित्रग्राहक", "चित्रयन्त्र" -> "Camera"
            "व्हाट्सएप", "व्हाट्सऐप" -> "WhatsApp"
            "यूट्यूब" -> "YouTube"
            else -> target
        }
        val blocked = listOf(
            "settings", "permission", "accessibility", "developer options",
            "सेटिंग", "अनुमति", "डेवलपर विकल्प"
        )
        if (blocked.any { normalized == it || normalized.startsWith("$it ") }) {
            return Result(message = "सिस्टम सेटिंग खोलने का offline shortcut उपलब्ध नहीं है।")
        }
        return Result(
            step = OperatorStep(action = OperatorActionType.OPEN_APP, target = canonicalTarget),
            message = "ऑफलाइन कमांड: '$canonicalTarget' ऐप खोलना। कोई cloud planning या App Training आवश्यक नहीं।"
        )
    }
}
