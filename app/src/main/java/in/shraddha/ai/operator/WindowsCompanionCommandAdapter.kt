package `in`.shraddha.ai.operator

/**
 * Windows actions are exposed only when the companion has an action-specific,
 * fresh UI Automation postcondition. Dispatch acknowledgements are never success.
 */
internal fun windowsActionPayload(step: OperatorStep): Map<String, Any?>? {
    val expected = step.expectedVisibleText.trim()
    return when (step.action) {
        OperatorActionType.OPEN_APP -> mapOf("kind" to "open_app", "appName" to step.target)
        OperatorActionType.CLICK_TEXT -> if (step.target.isBlank() || expected.isBlank()) null else mapOf(
            "kind" to "click_text",
            "text" to step.target,
            "expectedVisibleText" to expected,
            "requiredContextText" to step.requiredContextText,
            "expectedMessageText" to step.expectedMessageText,
            "explicitlyAuthorizedByUser" to step.explicitlyAuthorizedByUser
        )
        OperatorActionType.TYPE_TEXT -> if (step.target.isBlank() || step.value.isBlank()) null else mapOf(
            "kind" to "type",
            "target" to step.target,
            "text" to step.value
        )
        OperatorActionType.SCROLL_FORWARD, OperatorActionType.SCROLL_BACKWARD ->
            if (expected.isBlank()) null else mapOf(
                "kind" to "scroll",
                // The PC UIA adapter uses negative values for downward/increment scrolling.
                "amount" to if (step.action == OperatorActionType.SCROLL_FORWARD) -3 else 3,
                "expectedVisibleText" to expected
            )
        OperatorActionType.BACK, OperatorActionType.HOME ->
            if (expected.isBlank()) null else mapOf(
                "kind" to if (step.action == OperatorActionType.BACK) "back" else "home",
                "expectedVisibleText" to expected
            )
        else -> null
    }
}

class WindowsCompanionCommandAdapter(
    private val executeVerified: (OperatorStep, Boolean) -> Boolean,
    private val executeVerifiedCancellable: ((OperatorStep, Boolean, () -> Boolean) -> Boolean)? = null
) : UniversalCommandAdapter {
    constructor(executeVerified: (OperatorStep) -> Boolean) : this({ step, _ ->
        executeVerified(step)
    })

    constructor() : this({ _, _ -> false }, { step, _, isCancelled ->
        val eligible = `in`.shraddha.ai.link.DeviceLinkManager.pairedDevices().filter {
            it.online && it.platform.contains("windows", ignoreCase = true) &&
                `in`.shraddha.ai.link.DeviceLinkManager.isE2ETrusted(it.id)
        }
        val payload = windowsActionPayload(step)
        if (eligible.size != 1 || payload == null) false else {
            val result = `in`.shraddha.ai.link.DeviceLinkManager.sendActionAndAwaitResult(
                eligible.single().id, org.json.JSONObject(payload), timeoutMs = 45_000L,
                // The Windows receiver always requires its own local approval.
                requiresUserConfirmation = true,
                shouldCancel = isCancelled
            )
            result?.ok == true && result.outcome == "VERIFIED"
        }
    })

    override val id: String = "windows_companion"
    override val platform: UniversalCommandPlatform = UniversalCommandPlatform.WINDOWS_COMPANION
    override val supportedActions: Set<OperatorActionType> = setOf(
        OperatorActionType.OPEN_APP,
        OperatorActionType.CLICK_TEXT,
        OperatorActionType.TYPE_TEXT,
        OperatorActionType.SCROLL_FORWARD,
        OperatorActionType.SCROLL_BACKWARD,
        OperatorActionType.BACK,
        OperatorActionType.HOME
    )

    private val verifiedAppTargets = setOf(
        "notepad", "calculator", "paint", "task manager",
        "edge", "chrome", "powershell", "terminal", "settings"
    )

    override fun execute(step: OperatorStep, confirmed: Boolean): Boolean =
        execute(step, confirmed) { false }

    override fun execute(step: OperatorStep, confirmed: Boolean, isCancelled: () -> Boolean): Boolean {
        if (step.action !in supportedActions) return false
        val payload = windowsActionPayload(step) ?: return false
        if (!`in`.shraddha.ai.link.RemoteActionRequestPolicy.isValidWindowsAction(payload)) return false
        if (step.action == OperatorActionType.OPEN_APP &&
            step.target.trim().lowercase(java.util.Locale.ROOT) !in verifiedAppTargets) return false
        return runCatching {
            executeVerifiedCancellable?.invoke(step, confirmed, isCancelled)
                ?: executeVerified(step, confirmed)
        }.getOrDefault(false)
    }
}
