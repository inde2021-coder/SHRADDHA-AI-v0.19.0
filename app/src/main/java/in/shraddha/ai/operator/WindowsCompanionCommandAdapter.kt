package `in`.shraddha.ai.operator

/**
 * Narrow Windows adapter: it advertises only the operation that currently has an
 * independent Windows-side verifier. Other desktop actions remain unsupported rather
 * than being marked successful from a transport acknowledgement.
 */
class WindowsCompanionCommandAdapter private constructor(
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
            val action = org.json.JSONObject()
                .put("kind", "open_app")
                .put("appName", step.target)
            val result = `in`.shraddha.ai.link.DeviceLinkManager.sendActionAndAwaitResult(
                eligible.single().id, action, timeoutMs = 45_000L,
                requiresUserConfirmation = confirmed
            )
            result?.ok == true && result.outcome == "VERIFIED"
        }
    })

    override val id: String = "windows_companion"
    override val platform: UniversalCommandPlatform = UniversalCommandPlatform.WINDOWS_COMPANION
    override val supportedActions: Set<OperatorActionType> = setOf(OperatorActionType.OPEN_APP)

    private val verifiedAppTargets = setOf(
        "notepad", "calculator", "paint", "task manager",
        "edge", "chrome", "powershell", "terminal", "settings"
    )

    override fun execute(step: OperatorStep, confirmed: Boolean): Boolean {
        if (step.action != OperatorActionType.OPEN_APP) return false
        if (step.target.trim().lowercase(java.util.Locale.ROOT) !in verifiedAppTargets) return false
        return runCatching { executeVerified(step, confirmed) }.getOrDefault(false)
    }
}
