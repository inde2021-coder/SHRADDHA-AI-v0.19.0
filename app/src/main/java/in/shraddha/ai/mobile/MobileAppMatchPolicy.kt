package `in`.shraddha.ai.mobile

import java.text.Normalizer
import java.util.Locale

/** Deterministic, fail-closed matching for voice requests that launch installed apps. */
internal object MobileAppMatchPolicy {
    sealed class Result {
        object NoMatch : Result()
        data class Unique(val index: Int) : Result()
        data class Ambiguous(val indices: List<Int>) : Result()
        data class TooManyMatches(val count: Int) : Result()
    }

    fun resolve(query: String, labels: List<String>, maxChoices: Int = 8): Result {
        if (query.isBlank() || query.length > 60 || maxChoices !in 1..20) return Result.NoMatch
        val wanted = normalize(query)
        if (wanted.isBlank()) return Result.NoMatch
        val exact = labels.indices.filter { normalize(labels[it]) == wanted }
        val candidates = if (exact.isNotEmpty()) exact else labels.indices.filter {
            normalize(labels[it]).contains(wanted)
        }
        return when {
            candidates.isEmpty() -> Result.NoMatch
            candidates.size == 1 -> Result.Unique(candidates.single())
            candidates.size > maxChoices -> Result.TooManyMatches(candidates.size)
            else -> Result.Ambiguous(candidates)
        }
    }

    private fun normalize(value: String): String =
        Normalizer.normalize(value.trim(), Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)
            .replace(Regex("[\\p{Punct}\\s]+"), " ")
            .trim()
}
