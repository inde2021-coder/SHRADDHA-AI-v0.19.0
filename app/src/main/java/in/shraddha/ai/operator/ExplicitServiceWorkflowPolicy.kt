package `in`.shraddha.ai.operator

/** Keeps service-scoped actions from silently switching to another app mid-plan. */
internal object ExplicitServiceWorkflowPolicy {
    fun validate(
        foregroundPackage: String,
        allowedPackages: Set<String>,
        requiredAppName: String,
        firstAction: String,
        firstTarget: String,
        plannedAppLaunches: List<String>
    ): String? {
        if (allowedPackages.isEmpty() || requiredAppName.isBlank()) {
            return "Service app identity उपलब्ध नहीं है; workflow रोका गया।"
        }
        val alreadyInRequestedApp = foregroundPackage in allowedPackages
        if (!alreadyInRequestedApp &&
            (firstAction != "OPEN_APP" || !firstTarget.trim().equals(requiredAppName, ignoreCase = true))) {
            return "${requiredAppName} command दिया गया है, लेकिन foreground app ${foregroundPackage} है। पहले सही app खोलें; दूसरे app में कोई action नहीं होगा।"
        }
        if (plannedAppLaunches.size > 1 ||
            plannedAppLaunches.any { !it.equals(requiredAppName, ignoreCase = true) } ||
            (alreadyInRequestedApp && plannedAppLaunches.isNotEmpty())) {
            return "Service workflow के बीच दूसरे app पर switch करने का अनुरोध मिला। सुरक्षा के लिए पूरा plan रोका गया।"
        }
        return null
    }
}
