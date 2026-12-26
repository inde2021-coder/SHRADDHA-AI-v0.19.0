package `in`.shraddha.ai.operator.website

import java.text.Normalizer
import java.util.Locale

/** Submit intent must be a standalone final command segment, never part of a field value. */
internal object AkkpsRunnerSubmitIntentPolicy {
    private val submitCommands = setOf(
        "submit", "submit now", "save", "save record", "record save", "send",
        "जमा", "जमा करें", "जमा करो", "सबमिट", "सबमिट करें",
        "भेजो", "भेज दें", "भेजें", "सहेजें", "सेव", "सेव करें"
    )

    private fun normalize(raw: String): String =
        Normalizer.normalize(raw, Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)
            .replace(Regex("[\\p{Punct}\\u0964\\u0965\\uFF0C\\u3001]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun finalSegment(raw: String): Pair<String, Int> {
        val hardSeparator = maxOf(raw.lastIndexOf(';'), raw.lastIndexOf('\n'))
        if (hardSeparator >= 0) return raw.substring(hardSeparator + 1).trim() to hardSeparator
        // A comma may separate a standalone voice instruction, but never split an assignment
        // value where commas are ordinary data.
        if ('=' !in raw && ':' !in raw) {
            val softSeparator = maxOf(raw.lastIndexOf(','), raw.lastIndexOf('，'), raw.lastIndexOf('、'))
            if (softSeparator >= 0) return raw.substring(softSeparator + 1).trim() to softSeparator
        }
        return raw.trim() to -1
    }

    fun isExplicit(raw: String): Boolean {
        if (raw.isBlank() || raw.length > 4_000) return false
        return normalize(finalSegment(raw).first) in submitCommands
    }

    fun stripSuffix(raw: String): String {
        if (!isExplicit(raw)) return raw
        val (segment, separator) = finalSegment(raw)
        if (separator < 0) return if (segment.isNotBlank()) "" else raw
        return raw.substring(0, separator).trim()
    }
}
