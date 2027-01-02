package com.Lia.assistant.ui.screens.plugins

import java.util.Locale

/** Only an explicit download/install command may leave chat; explanatory questions stay in chat. */
internal object LibraryCommandIntent {
    private val leadingCommand = Regex(
        "^(?:(?:please|कृपया)\\s+)?(?:download|install|डाउनलोड|इंस्टॉल)(?=\\s|$)",
        RegexOption.IGNORE_CASE
    )
    private val noun = Regex("(?i)\\blibrary\\b|लाइब्रेरी")
    private val action = Regex("(?i)\\b(?:download|install)\\b|डाउनलोड|इंस्टॉल")
    private val imperativeEnding = Regex(
        "(?i)(?:\\b(?:please|karo|kijiye|karein|karen|kar\\s+do)\\b|करो|कीजिए|करें|कर\\s*दो)[।.!?\\s]*$"
    )
    private val question = Regex("(?i)\\b(?:how|what|why|explain|tell\\s+me|kaise|kya|kyon|kyu|batao|samjhao|samjha[o]?|can\\s+you|could\\s+you)\\b|कैसे|क्या|क्यों|बताओ|समझाओ")

    fun requestedName(text: String): String? {
        val raw = text.trim()
        if (!noun.containsMatchIn(raw)) return null
        // A question must remain a chat turn even when it begins with the word
        // "download" or "install" (for example, "download library kaise kare?").
        if (question.containsMatchIn(raw) || raw.endsWith("?")) return null

        val startsWithAction = leadingCommand.containsMatchIn(raw)
        val isNounFirstImperative = action.containsMatchIn(raw) &&
            imperativeEnding.containsMatchIn(raw) &&
            !question.containsMatchIn(raw) &&
            !raw.endsWith("?")
        if (!startsWithAction && !isNounFirstImperative) return null

        return raw.replace(leadingCommand, " ")
            .replace(action, " ")
            .replace(Regex("(?i)\\blibrary\\b|\\bplease\\b"), " ")
            .replace(Regex("(?i)\\b(?:karo|kijiye|karein|karen|kar\\s+do|the)\\b|लाइब्रेरी|कीजिए|करो|करें|कर\\s*दो|को|कृपया"), " ")
            .replace(Regex("[\\s?!.]+"), " ")
            .trim().lowercase(Locale.ROOT)
    }
}
