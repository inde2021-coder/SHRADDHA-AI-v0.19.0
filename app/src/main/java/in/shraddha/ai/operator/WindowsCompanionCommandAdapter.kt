package `in`.shraddha.ai.operator

/**
 * The current Desktop Companion verifier independently confirms only a fresh
 * foreground app-open state. Do not advertise click/type/scroll/navigation until
 * the Windows receiver emits action-specific postcondition evidence for them.
 */
class WindowsCompanionCommandAdapter(
    private val executeVerified: (OperatorStep, Boolean) -> Boolean
) : UniversalCommandAdapter {
    constructor(executeVerified: (OperatorStep) -> Boolean) : this({ step, _ ->
        executeVerified(step)
    })

    constructor() : this({ step, confirmed ->
        val eligible = `in`.shraddha.ai.link.DeviceLinkManager.pairedDevices().filter {
            it.online && it.platform.contains("windows", ignoreCase = true) &&
                `in`.shraddha.ai.link.DeviceLinkManager.isE2ETrusted(it.id)
        }
        if (eligible.size != 1) false else {
            val action = when (step.action) {
                OperatorActionType.OPEN_APP -> org.json.JSONObject()
                    .put("kind", "open_app")
                    .put("appName", step.target)
                else -> null
            }
            if (action == null) false else {
                val result = `in`.shraddha.ai.link.DeviceLinkManager.sendActionAndAwaitResult(
                    eligible.single().id, action, timeoutMs = 45_000L,
                    requiresUserConfirmation = confirmed
                )
                result?.ok == true && result.outcome == "VERIFIED"
            }
        }
    })

    override val id: String = "windows_companion"
    override val platform: UniversalCommandPlatform = UniversalCommandPlatform.WINDOWS_COMPANION
    override val supportedActions: Set<OperatorActionType> = setOf(
        OperatorActionType.OPEN_APP
    )

    private val verifiedAppTargets = setOf(
        "notepad", "calculator", "paint", "task manager",
        "edge", "chrome", "powershell", "terminal", "settings"
    )

    override fun execute(step: OperatorStep, confirmed: Boolean): Boolean {
        if (step.action !in supportedActions) return false
        if (step.action == OperatorActionType.OPEN_APP &&
            step.target.trim().lowercase(java.util.Locale.ROOT) !in verifiedAppTargets) return false
        if (step.action == OperatorActionType.CLICK_TEXT &&
            (step.target.isBlank() || step.expectedVisibleText.isBlank())) return false
        if (step.action == OperatorActionType.TYPE_TEXT &&
            (step.target.isBlank() || step.value.isBlank())) return false
        if (step.action in setOf(OperatorActionType.SCROLL_FORWARD, OperatorActionType.SCROLL_BACKWARD, OperatorActionType.BACK,
            OperatorActionType.HOME, OperatorActionType.SWIPE_UP, OperatorActionType.SWIPE_DOWN,
            OperatorActionType.SWIPE_LEFT, OperatorActionType.SWIPE_RIGHT) &&
            step.expectedVisibleText.isBlank()) return false
        return runCatching { executeVerified(step, confirmed) }.getOrDefault(false)
    }
}
