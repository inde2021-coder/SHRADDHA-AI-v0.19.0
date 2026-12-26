package `in`.shraddha.ai.operator

/** Validates app transitions; each transition must be explicitly requested by the user. */
internal object ExplicitServiceWorkflowPolicy {
    fun validate(
        foregroundPackage: String,
        allowedPackages: Set<String>,
        requiredAppName: String,
        firstAction: String,
        firstTarget: String,
        plannedAppLaunches: List<String>,
        userCommand: String = ""
    ): String? {
        if (allowedPackages.isEmpty() || requiredAppName.isBlank()) {
            return "Service app identity उपलब्ध नहीं है; workflow रोका गया।"
        }
        val alreadyInRequestedApp = foregroundPackage in allowedPackages
        if (!alreadyInRequestedApp &&
            (firstAction != "OPEN_APP" || !firstTarget.trim().equals(requiredAppName, ignoreCase = true))) {
            return "${requiredAppName} command दिया गया है, लेकिन foreground app ${foregroundPackage} है। पहले सही app खोलें; दूसरे app में कोई action नहीं होगा।"
        }
        if (plannedAppLaunches.size > 3) {
            return "एक workflow में अधिकतम तीन स्पष्ट app transitions स्वीकार हैं।"
        }
        val uniqueLaunches = plannedAppLaunches.distinctBy { it.trim().lowercase(java.util.Locale.ROOT) }
        if (uniqueLaunches.size != plannedAppLaunches.size) {
            return "दूसरे app पर switch या एक ही app को बार-बार launch करने वाला plan रोका गया।"
        }
        val crossAppLaunches = plannedAppLaunches.filterNot {
            it.trim().equals(requiredAppName, ignoreCase = true)
        }
        if (crossAppLaunches.isNotEmpty()) {
            val command = userCommand.lowercase(java.util.Locale.ROOT)
            val transitionIntent = listOf(
                "then open", "then switch", "switch to", "open next", "after that open",
                "फिर खोल", "इसके बाद खोल", "बदलकर खोल", "दूसरे ऐप में"
            ).any { command.contains(it) }
            val allNamed = crossAppLaunches.all { target ->
                target.isNotBlank() && command.contains(target.lowercase(java.util.Locale.ROOT))
            }
            if (!transitionIntent || !allNamed) {
                return "दूसरे app पर switch करने के लिए हर app का नाम और स्पष्ट transition command आवश्यक है।"
            }
        }
        if (alreadyInRequestedApp && plannedAppLaunches.any {
                it.trim().equals(requiredAppName, ignoreCase = true)
            }) {
            return "पहले से खुले app को workflow के बीच दोबारा launch नहीं किया जा सकता।"
        }
        return null
    }
}
