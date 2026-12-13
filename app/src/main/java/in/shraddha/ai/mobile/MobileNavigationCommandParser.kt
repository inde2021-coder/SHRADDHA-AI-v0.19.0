package `in`.shraddha.ai.mobile

import java.util.Locale

/** Small offline allowlist for reversible Android navigation commands. */
object MobileNavigationCommandParser {
    enum class Action { BACK, HOME, SCROLL_FORWARD, SCROLL_BACKWARD }
    private val commands = mapOf(
        "back" to Action.BACK,
        "go back" to Action.BACK,
        "press back" to Action.BACK,
        "वापस जाओ" to Action.BACK,
        "पीछे जाओ" to Action.BACK,
        "बैक दबाओ" to Action.BACK,
        "home" to Action.HOME,
        "go home" to Action.HOME,
        "home screen" to Action.HOME,
        "होम खोलो" to Action.HOME,
        "होम स्क्रीन खोलो" to Action.HOME,
        "मुख्य स्क्रीन पर जाओ" to Action.HOME,
        "scroll down" to Action.SCROLL_FORWARD,
        "scroll forward" to Action.SCROLL_FORWARD,
        "नीचे स्क्रॉल करो" to Action.SCROLL_FORWARD,
        "नीचे जाओ" to Action.SCROLL_FORWARD,
        "आगे स्क्रॉल करो" to Action.SCROLL_FORWARD,
        "scroll up" to Action.SCROLL_BACKWARD,
        "scroll backward" to Action.SCROLL_BACKWARD,
        "ऊपर स्क्रॉल करो" to Action.SCROLL_BACKWARD,
        "ऊपर जाओ" to Action.SCROLL_BACKWARD,
        "पीछे स्क्रॉल करो" to Action.SCROLL_BACKWARD
    )

    fun parse(raw: String): Action? {
        if (raw.length !in 1..100 || raw.any { it.isISOControl() }) return null
        return commands[raw.trim().lowercase(Locale.ROOT)]
    }
}
