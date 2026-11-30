package `in`.shraddha.ai.operator.website

import java.text.Normalizer
import java.util.Locale

internal object AkkpsRunnerSearchCommandPolicy {
    private val prefix = Regex("^(?:search(?:\\s+(?:for|karo))?|find(?:\\s+karo)?|खोजो|खोजें|ढूंढो|ढूँढो|ढूंढें|ढूँढें|dhundo|dhoondo|khojo|talash(?:\\s+karo)?)\\s+(.+)$")
    private val suffix = Regex("^(.+?)\\s+(?:ko\\s+)?(?:dhundo|dhoondo|khojo|talash\\s+karo)$")

    fun parse(raw: String): String? {
        if (raw.isBlank() || raw.length > 300 || raw.contains('\n')) return null
        val normalized = Normalizer.normalize(raw, Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT).trim().replace(Regex("\\s+"), " ")
        val match = prefix.matchEntire(normalized) ?: suffix.matchEntire(normalized) ?: return null
        val query = match.groupValues[1].trim()
        if (query.isBlank() || query.length > 120) return null
        if (Regex("(?:^|\\s)(?:submit|delete|payment|bhugtan|paise|भुगतान|हटाएं|हटाओ|मिटाएं|मिटाओ|hatao|mitao)(?:\\s|$)").containsMatchIn(query)) return null
        return query
    }
}
