package `in`.shraddha.ai.operator.website

/**
 * Conservative local-only OCR field extractor for farmer cards.
 *
 * Supports both "Label: value" and the common OCR layout where a label and
 * its value are on adjacent lines. It accepts only explicit label/value pairs;
 * it never infers IDs or personal details.
 */
object AkkpsFarmerCardOcrParser {
    data class Result(val assignments: Map<String, String>, val missing: List<String>) {
        val readyForUserReview: Boolean get() = assignments.isNotEmpty()
        fun toRunnerCommand(): String = assignments.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    private val labels = linkedMapOf(
        "farmerName" to listOf("farmer name", "name", "किसान का नाम", "कृषक का नाम", "नाम"),
        "farmerId" to listOf("farmer id", "farmer code", "registration no", "registration number", "किसान आईडी", "पंजीयन क्रमांक", "पंजीयन संख्या"),
        "village" to listOf("village", "gram", "ग्राम", "गांव", "गाँव"),
        "block" to listOf("block", "विकासखंड", "तहसील"),
        "district" to listOf("district", "जिला"),
        "state" to listOf("state", "राज्य")
    )

    private val required = listOf("farmerName", "farmerId", "village", "district")
    private val allAliases = labels.values.flatten().sortedByDescending { it.length }

    fun parse(ocrText: String): Result {
        val lines = ocrText.lineSequence().take(120)
            .map { it.replace(Regex("\\s+"), " ").trim().take(300) }
            .toList()
        val found = linkedMapOf<String, String>()
        var index = 0
        while (index < lines.size) {
            val line = lines[index]
            if (line.isBlank()) {
                index++
                continue
            }
            val match = findLabel(line)
            if (match == null) {
                index++
                continue
            }
            val (key, alias) = match
            if (key in found) {
                index++
                continue
            }
            var value = line.substring(alias.length).trim()
                .trimStart(':', '-', '—', '|').trim()

            // Many printed farmer cards put the field label on one line and
            // its value immediately below it. Never consume another label.
            if (value.isBlank()) {
                val next = lines.getOrNull(index + 1).orEmpty()
                if (next.isNotBlank() && findLabel(next) == null && !looksSensitive(next)) {
                    value = next
                    index++
                }
            }
            sanitizeValue(value)?.let { found[key] = it }
            index++
        }
        return Result(found, required.filterNot { found[it].orEmpty().isNotBlank() })
    }

    private fun findLabel(line: String): Pair<String, String>? {
        for (alias in allAliases) {
            if (!line.startsWith(alias, ignoreCase = true)) continue
            val boundary = line.getOrNull(alias.length)
            if (boundary != null && boundary !in charArrayOf(':', '-', '—', '|', ' ')) continue
            val key = labels.entries.firstOrNull { (_, aliases) ->
                aliases.any { it.equals(alias, ignoreCase = true) }
            }?.key ?: continue
            return key to alias
        }
        return null
    }

    private fun looksSensitive(value: String): Boolean =
        value.contains(Regex("(?i)aadhaar|aadhar|आधार|otp|पासवर्ड|password|pin|verification code"))

    private fun sanitizeValue(raw: String): String? {
        val value = raw.trim().trimStart(':', '-', '—', '|').trim()
            .replace(Regex("[;=\\r\\n\\u0000-\\u001F]"), " ")
            .replace(Regex("\\s+"), " ").trim()
        val digitsOnlyOrSeparated = value.all { it.isDigit() || it.isWhitespace() || it in "-./" }
        val looksLikeAadhaar = digitsOnlyOrSeparated && value.count { it.isDigit() } == 12
        if (value.length !in 2..100 || looksLikeAadhaar || looksSensitive(value)) return null
        return value
    }
}
