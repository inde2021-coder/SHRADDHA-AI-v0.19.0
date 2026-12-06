package `in`.shraddha.ai.mobile

/** Bounded offline parser for explicit app-launch and app-list voice commands. */
internal object MobileAppCommandParser {
    sealed class Action {
        object SHOW_LAUNCHER : Action()
        data class LAUNCH_APP(val name: String) : Action()
    }

    private val showCommands = setOf("show apps", "list apps", "open app launcher", "app launcher", "ऐप दिखाओ", "एप्स दिखाओ", "सभी ऐप दिखाओ", "ऐप लिस्ट खोलो")

    fun parse(raw: String): Action? {
        if (raw.length !in 1..120 || raw.any { it.isISOControl() }) return null
        val value = raw.trim().lowercase(java.util.Locale.ROOT)
        if (value in showCommands) return Action.SHOW_LAUNCHER
        val prefixes = listOf("open app " to 9, "launch app " to 11, "open " to 5, "launch " to 7, "खोलो " to 5, "ऐप खोलो " to 8, "एप खोलो " to 8)
        val prefix = prefixes.firstOrNull { value.startsWith(it.first) } ?: return null
        val name = raw.trim().drop(prefix.first.length).trim()
        if (name.length !in 1..60 || name.any { it.isISOControl() }) return null
        if (name.lowercase(java.util.Locale.ROOT) in setOf("app", "apps", "settings", "notes", "files", "file manager", "browser")) return null
        return Action.LAUNCH_APP(name)
    }
}
