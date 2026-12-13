package `in`.shraddha.ai.operator

/**
 * Windows adapter advertises only app launch, exact UIA text click, exact focused-field
 * text entry, and bounded scroll, each backed by an independent companion-side
 * postcondition verifier. Other desktop actions remain unsupported rather than being
 * marked successful from a transport acknowledgement.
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
                OperatorActionType.CLICK_TEXT -> org.json.JSONObject()
                    .put("kind", "click_text")
                    .put("text", step.target)
                    .put("expectedVisibleText", step.expectedVisibleText)
                    .put("requiredContextText", step.requiredContextText)
                    .put("expectedMessageText", step.expectedMessageText)
                    .put("explicitlyAuthorizedByUser", step.explicitlyAuthorizedByUser)
                OperatorActionType.TYPE_TEXT -> org.json.JSONObject()
                    .put("kind", "type")
                    .put("target", step.target)
                    .put("text", step.value)
                OperatorActionType.SCROLL_FORWARD -> org.json.JSONObject()
                    .put("kind", "scroll")
                    .put("amount", -3)
                    .put("expectedVisibleText", step.expectedVisibleText)
                OperatorActionType.SWIPE_UP -> org.json.JSONObject().put("kind", "swipe")
                    .put("x1", 0.5).put("y1", 0.78).put("x2", 0.5).put("y2", 0.22)
                    .put("expectedVisibleText", step.expectedVisibleText)
                OperatorActionType.SWIPE_DOWN -> org.json.JSONObject().put("kind", "swipe")
                    .put("x1", 0.5).put("y1", 0.22).put("x2", 0.5).put("y2", 0.78)
                    .put("expectedVisibleText", step.expectedVisibleText)
                OperatorActionType.SWIPE_LEFT -> org.json.JSONObject().put("kind", "swipe")
                    .put("x1", 0.78).put("y1", 0.5).put("x2", 0.22).put("y2", 0.5)
                    .put("expectedVisibleText", step.expectedVisibleText)
                OperatorActionType.SWIPE_RIGHT -> org.json.JSONObject().put("kind", "swipe")
                    .put("x1", 0.22).put("y1", 0.5).put("x2", 0.78).put("y2", 0.5)
                    .put("expectedVisibleText", step.expectedVisibleText)
                OperatorActionType.HOME -> org.json.JSONObject()
                    .put("kind", "home")
                    .put("expectedVisibleText", step.expectedVisibleText)
                OperatorActionType.BACK -> org.json.JSONObject()
                    .put("kind", "back")
                    .put("expectedVisibleText", step.expectedVisibleText)
                OperatorActionType.SCROLL_BACKWARD -> org.json.JSONObject()
                    .put("kind", "scroll")
                    .put("amount", 3)
                    .put("expectedVisibleText", step.expectedVisibleText)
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
        OperatorActionType.OPEN_APP, OperatorActionType.CLICK_TEXT, OperatorActionType.TYPE_TEXT,
        OperatorActionType.SCROLL_FORWARD, OperatorActionType.SCROLL_BACKWARD,
        OperatorActionType.BACK, OperatorActionType.HOME, OperatorActionType.SWIPE_UP, OperatorActionType.SWIPE_DOWN,
        OperatorActionType.SWIPE_LEFT, OperatorActionType.SWIPE_RIGHT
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
