package `in`.shraddha.ai.operator

/**
 * Narrow Windows adapter: it advertises only the operation that currently has an
 * independent Windows-side verifier. Other desktop actions remain unsupported rather
 * than being marked successful from a transport acknowledgement.
 */
class WindowsCompanionCommandAdapter(
    private val executeVerified: (OperatorStep) -> Boolean
) : UniversalCommandAdapter {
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
        return runCatching { executeVerified(step) }.getOrDefault(false)
    }
}
