package `in`.shraddha.ai.operator.website

data class AkkpsRunnerCommand(
    val assignments: List<Pair<String, String>>,
    val submit: Boolean,
    val issues: List<String> = emptyList()
)

/**
 * Deterministic Hindi/English/Hinglish parser.
 * It never guesses field values, silently overwrites duplicate keys or infers missing data.
 */
object AkkpsRunnerCommandParser {
    private val submitAliases = setOf(
        "submit", "save", "send", "जमा", "जमा करें", "जमा करो", "सबमिट", "सबमिट करें",
        "भेजो", "भेज दें", "भेजें", "सहेजें", "सेव", "सेव करें"
    )

    fun parse(raw: String): AkkpsRunnerCommand {
        if (raw.isBlank()) return AkkpsRunnerCommand(emptyList(), false, listOf("कमांड खाली है।"))
        if (raw.length > MAX_COMMAND_CHARS) {
            return AkkpsRunnerCommand(emptyList(), false, listOf("कमांड बहुत लंबी है; अधिकतम $MAX_COMMAND_CHARS अक्षर।"))
        }
        // Reject hidden control characters before trimming/normalization can erase them.
        // Newline, carriage return and tab remain valid command separators/formatting.
        if (raw.any { it.code < 0x20 && it != '\n' && it != '\r' && it != '\t' || it.code == 0x7f }) {
            return AkkpsRunnerCommand(emptyList(), false, listOf("कमांड में control character मान्य नहीं है।"))
        }

        val values = linkedMapOf<String, Pair<String, String>>()
        val issues = mutableListOf<String>()
        var submit = AkkpsRunnerSubmitIntentPolicy.isExplicit(raw)
        var body = AkkpsRunnerSubmitIntentPolicy.stripSuffix(raw)
        val createModule = AkkpsRunnerCreateCommandPolicy.resolve(body)
        if (createModule != null) {
            val prefix = when (createModule) {
                AkkpsRunnerModule.FARMERS -> Regex("(?i)^(?:create|new|add|register|नया|नई|जोड़ो|जोड़ें|बनाएं|बनाओ|पंजीकरण)\\s+(?:a\\s+)?(?:new\\s+)?(?:farmer|farmers|kisan|किसान|किसानों)\\s*(?:[;,:]\\s*)?")
                AkkpsRunnerModule.PLOTS -> Regex("(?i)^(?:create|new|add|register|नया|नई|जोड़ो|जोड़ें|बनाएं|बनाओ|पंजीकरण)\\s+(?:a\\s+)?(?:new\\s+)?(?:plot|plots|land|khet|खेत|प्लॉट|खसरा)\\s*(?:[;,:]\\s*)?")
                AkkpsRunnerModule.AWD_REPORTS -> Regex("(?i)^(?:create|new|add|register|नया|नई|जोड़ो|जोड़ें|बनाएं|बनाओ|पंजीकरण)\\s+(?:an?\\s+)?(?:new\\s+)?(?:awd\\s+reports?|reports?|रिपोर्ट|एडब्ल्यूडी)\\s*(?:[;,:]\\s*)?")
                else -> null
            }
            if (prefix != null) body = body.replaceFirst(prefix, "").trim()
        }

        body.split(';', '\n').map { it.trim() }.filter { it.isNotBlank() }.forEach { part ->
            val normalized = AkkpsFieldAliasCatalog.normalizeLabel(part)
            if (normalized in submitAliases) {
                submit = true
                return@forEach
            }
            val splitAt = part.indexOf('=').takeIf { it >= 0 } ?: part.indexOf(':')
            if (splitAt <= 0) {
                issues += "यह हिस्सा समझ नहीं आया: ${part.take(60)}"
                return@forEach
            }
            val suppliedKey = part.substring(0, splitAt).trim()
            val key = AkkpsFieldAliasCatalog.canonicalKey(suppliedKey)
            val value = part.substring(splitAt + 1).trim()
            if ((suppliedKey + value).any { it.code < 0x20 || it.code == 0x7f }) {
                issues += "फील्ड नाम या मान में control character मान्य नहीं है।"
                return@forEach
            }
            if (key.length !in 1..MAX_KEY_CHARS || value.isBlank() || value.length > MAX_VALUE_CHARS) {
                issues += "फील्ड नाम या मान की लंबाई अमान्य है।"
                return@forEach
            }
            if (values.size >= MAX_ASSIGNMENTS) {
                issues += "एक कमांड में अधिकतम $MAX_ASSIGNMENTS fields दी जा सकती हैं।"
                return@forEach
            }
            if (values.values.sumOf { it.first.length + it.second.length } + key.length + value.length > MAX_TOTAL_ASSIGNMENT_CHARS) {
                issues += "कमांड में कुल field data 20,000 अक्षरों से अधिक है।"
                return@forEach
            }
            val identity = AkkpsFieldAliasCatalog.normalizeLabel(key)
            val previous = values[identity]
            if (previous != null) {
                if (previous.second != value) issues += "एक ही फील्ड के लिए अलग-अलग मान दिए गए हैं: $key"
                else issues += "फील्ड दो बार दी गई है: $key"
                values.remove(identity)
            } else {
                values[identity] = key to value
            }
        }

        return AkkpsRunnerCommand(
            assignments = if (issues.isEmpty()) values.values.toList() else emptyList(),
            submit = submit,
            issues = issues.distinct().take(20)
        )
    }

    private const val MAX_COMMAND_CHARS = 4_000
    private const val MAX_KEY_CHARS = 70
    private const val MAX_VALUE_CHARS = 500
    private const val MAX_ASSIGNMENTS = 100
    private const val MAX_TOTAL_ASSIGNMENT_CHARS = 20_000
}
