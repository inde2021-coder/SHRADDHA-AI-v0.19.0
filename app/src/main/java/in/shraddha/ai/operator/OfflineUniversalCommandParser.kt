package `in`.shraddha.ai.operator

import java.text.Normalizer
import java.util.Locale

/**
 * Offline fast-path for unambiguous, low-risk commands.
 *
 * This deliberately handles only launching an explicitly named installed app.
 * Unknown commands continue to the consent-gated Universal AI planner; this parser
 * never guesses targets or fabricates text values.
 */
internal object OfflineUniversalCommandParser {
    data class Result(
        val step: OperatorStep? = null,
        val message: String = ""
    )

    private val prefixes = listOf(
        Regex("^(?:please\\s+)?(?:open|launch|start)\\s+(?:app\\s+)?(.+?)[.!?]*$", RegexOption.IGNORE_CASE),
        Regex("^(?:कृपया\\s+)?(.+?)\\s+(?:app)?\\s*(?:खोलो|खोलना|खोल\\s+दो|खोलिए|चालू\\s+करो)[.!?]*$", RegexOption.IGNORE_CASE),
        Regex("^(?:please\\s+)?(.+?)\\s+(?:kholo|kholna|khol\\s+do|chalu\\s+karo)[.!?]*$", RegexOption.IGNORE_CASE),
        Regex("^(?:open|launch|start)\\s+(.+?)\\s+(?:app|application)[.!?]*$", RegexOption.IGNORE_CASE)
    )

    fun parse(command: String): Result {
        val raw = Normalizer.normalize(command.trim(), Normalizer.Form.NFKC)
        if (raw.isBlank() || raw.length > 240) return Result(message = "कमांड खाली या बहुत लंबी है।")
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
        val blocked = listOf(
            "settings", "permission", "accessibility", "developer options",
            "सेटिंग", "अनुमति", "डेवलपर विकल्प"
        )
        if (blocked.any { normalized == it || normalized.startsWith("$it ") }) {
            return Result(message = "सिस्टम सेटिंग खोलने का offline shortcut उपलब्ध नहीं है।")
        }
        return Result(
            step = OperatorStep(action = OperatorActionType.OPEN_APP, target = target),
            message = "ऑफलाइन कमांड: '$target' ऐप खोलना। कोई cloud planning या App Training आवश्यक नहीं।"
        )
    }
}
