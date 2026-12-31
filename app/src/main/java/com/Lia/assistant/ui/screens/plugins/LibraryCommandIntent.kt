package com.Lia.assistant.ui.screens.plugins

import java.util.Locale

/** Only an explicit download/install command at the start of an utterance may leave chat. */
internal object LibraryCommandIntent {
    private val command = Regex(
        "^(?:(?:please|कृपया)\\s+)?(?:download|install|डाउनलोड|इंस्टॉल)(?=\\s|$)",
        RegexOption.IGNORE_CASE
    )
    private val noun = Regex("(?i)\\blibrary\\b|लाइब्रेरी")
    fun requestedName(text: String): String? {
        val raw = text.trim()
        if (!command.containsMatchIn(raw) || !noun.containsMatchIn(raw)) return null
        return raw.replace(command, " ")
            .replace(Regex("(?i)\\blibrary\\b|\\bplease\\b"), " ")
            .replace(Regex("(?i)\\b(?:please|karo|kijiye|karein|karen|kar do|karna|the|please)\\b|लाइब्रेरी|कीजिए|करो|करें|को|कृपया"), " ")
            .replace(Regex("[\\s?!.]+"), " ")
            .trim().lowercase(Locale.ROOT)
    }
}
