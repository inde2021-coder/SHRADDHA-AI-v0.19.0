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
        if (raw.isBlank() || raw.length > 240) return Result(message = "कमांड खाली या बहुत लंबी है।")
        val normalizedCommand = raw.lowercase(Locale.ROOT).replace(Regex("[\\p{Punct}\\s\\u0964\\u0965\\u200B-\\u200F\\uFEFF]+"), " ").trim()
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
        val target = prefixes.firstNotNullOfOrNull { pattern ->
            pattern.matchEntire(raw)?.groupValues?.getOrNull(1)?.trim()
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
