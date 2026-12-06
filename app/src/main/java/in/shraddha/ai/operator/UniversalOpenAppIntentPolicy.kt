package `in`.shraddha.ai.operator

import java.util.Locale

/** Positive intent gate: naming an app is not by itself permission to launch it. */
internal object UniversalOpenAppIntentPolicy {
    private val englishLaunchVerbs = Regex("(?iu)\\b(?:open|launch|start)\\b")
    private val hindiLaunchPhrases = listOf("खोल", "चालू करो", "शुरू करो", "ओपन करो", "लॉन्च करो")

    fun isExplicitlyRequested(command: String): Boolean {
        if (command.isBlank() || command.length > 3_000) return false
        val normalized = command.lowercase(Locale.ROOT)
        return englishLaunchVerbs.containsMatchIn(normalized) ||
            hindiLaunchPhrases.any { normalized.contains(it) }
    }
}
