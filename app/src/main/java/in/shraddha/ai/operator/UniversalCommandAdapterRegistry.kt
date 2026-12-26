package `in`.shraddha.ai.operator

enum class UniversalCommandPlatform { ANDROID_ACCESSIBILITY, ANDROID_AKKPS_WEBVIEW, WINDOWS_COMPANION, BROWSER }

data class UniversalCommandAdapterCapability(val adapterId: String, val platform: UniversalCommandPlatform, val actions: Set<OperatorActionType>)

data class UniversalCommandCapabilityReport(
    val action: OperatorActionType,
    val supported: Boolean,
    val adapterId: String? = null,
    val platform: UniversalCommandPlatform? = null,
    val reason: String,
    val alternative: String
)

enum class UniversalCommandDispatchStatus { EXECUTED, UNSUPPORTED, AMBIGUOUS, ADAPTER_FAILED }

data class UniversalCommandDispatchResult(val status: UniversalCommandDispatchStatus, val adapterId: String? = null, val reason: String) {
    val succeeded: Boolean get() = status == UniversalCommandDispatchStatus.EXECUTED
}

interface UniversalCommandAdapter {
    val id: String
    val platform: UniversalCommandPlatform
    val supportedActions: Set<OperatorActionType>
    fun execute(step: OperatorStep, confirmed: Boolean): Boolean
    fun execute(step: OperatorStep, confirmed: Boolean, isCancelled: () -> Boolean): Boolean = execute(step, confirmed)
}

class AndroidAccessibilityCommandAdapter(
    private val executeStep: (OperatorStep, confirmed: Boolean) -> Boolean
) : UniversalCommandAdapter {
    constructor(engine: OperatorEngine) : this(engine::execute)
    override val id = "android_accessibility"
    override val platform = UniversalCommandPlatform.ANDROID_ACCESSIBILITY
    override val supportedActions: Set<OperatorActionType> = OperatorActionType.entries.toSet()
    override fun execute(step: OperatorStep, confirmed: Boolean): Boolean = executeStep(step, confirmed)
}

/** Capability discovery fails closed and explains missing, ambiguous and failed routes. */
class UniversalCommandAdapterRegistry {
    private val adapters = linkedMapOf<String, UniversalCommandAdapter>()

    @Synchronized fun register(adapter: UniversalCommandAdapter) {
        require(adapter.id.matches(Regex("[a-z][a-z0-9_-]{1,63}")))
        require(adapter.supportedActions.isNotEmpty())
        require(adapter.id !in adapters) { "Universal command adapter ID is already registered." }
        adapters[adapter.id] = adapter
    }

    @Synchronized fun capabilities(): List<UniversalCommandAdapterCapability> =
        adapters.values.map { UniversalCommandAdapterCapability(it.id, it.platform, it.supportedActions) }

    @Synchronized
    fun discover(action: OperatorActionType, preferredPlatform: UniversalCommandPlatform? = null): UniversalCommandCapabilityReport {
        val candidates = adapters.values.filter { action in it.supportedActions }
        val eligible = if (preferredPlatform == null) candidates else candidates.filter { it.platform == preferredPlatform }
        if (eligible.size == 1) {
            val adapter = eligible.single()
            return UniversalCommandCapabilityReport(action, true, adapter.id, adapter.platform,
                "Action is advertised by a registered adapter.",
                "Use the ${adapter.platform} adapter and verify the live target before dispatch.")
        }
        if (eligible.size > 1) return UniversalCommandCapabilityReport(
            action, false, reason = "Multiple adapters advertise this action; routing is ambiguous.",
            alternative = "Select one authorized platform explicitly or remove the duplicate adapter registration."
        )
        if (preferredPlatform != null && candidates.isNotEmpty()) return UniversalCommandCapabilityReport(
            action, false, reason = "The action is supported, but not on the requested platform.",
            alternative = "Switch to a registered platform: ${candidates.map { it.platform }.distinct().joinToString()}."
        )
        return UniversalCommandCapabilityReport(action, false,
            reason = "No registered adapter advertises this action.", alternative = suggestedAlternative(action))
    }

    fun resolve(action: OperatorActionType): UniversalCommandAdapter? {
        val report = discover(action)
        return if (report.supported) synchronized(this) { adapters[report.adapterId] } else null
    }

    fun executeDetailed(step: OperatorStep, confirmed: Boolean, isCancelled: () -> Boolean = { false }): UniversalCommandDispatchResult {
        val report = discover(step.action, step.preferredPlatform)
        if (!report.supported) {
            val status = if (report.reason.startsWith("Multiple adapters")) UniversalCommandDispatchStatus.AMBIGUOUS
                else UniversalCommandDispatchStatus.UNSUPPORTED
            return UniversalCommandDispatchResult(status, reason = report.reason + " " + report.alternative)
        }
        val adapter = synchronized(this) { adapters[report.adapterId] }
            ?: return UniversalCommandDispatchResult(UniversalCommandDispatchStatus.UNSUPPORTED,
                reason = "The selected adapter was removed before dispatch. " + suggestedAlternative(step.action))
        val executed = runCatching { adapter.execute(step, confirmed, isCancelled) }.getOrDefault(false)
        return if (executed) UniversalCommandDispatchResult(
            UniversalCommandDispatchStatus.EXECUTED, adapter.id,
            "Adapter reported dispatch success; independent postcondition verification is still required.")
        else UniversalCommandDispatchResult(UniversalCommandDispatchStatus.ADAPTER_FAILED, adapter.id,
            "The adapter did not verify the action. Do not report success or blindly retry an external side effect.")
    }

    /** Compatibility API; use executeDetailed when the caller must explain a blocked route. */
    fun execute(step: OperatorStep, confirmed: Boolean): Boolean = executeDetailed(step, confirmed).succeeded
    fun execute(step: OperatorStep, confirmed: Boolean, isCancelled: () -> Boolean): Boolean =
        executeDetailed(step, confirmed, isCancelled).succeeded

    private fun suggestedAlternative(action: OperatorActionType): String = when (action) {
        OperatorActionType.OPEN_APP, OperatorActionType.CLICK_TEXT, OperatorActionType.TYPE_TEXT,
        OperatorActionType.BACK, OperatorActionType.HOME, OperatorActionType.SCROLL_FORWARD,
        OperatorActionType.SCROLL_BACKWARD, OperatorActionType.SELECT_FILE,
        OperatorActionType.LONG_CLICK, OperatorActionType.SWIPE_UP, OperatorActionType.SWIPE_DOWN,
        OperatorActionType.SWIPE_LEFT, OperatorActionType.SWIPE_RIGHT ->
            "Enable the authorized Android Accessibility adapter, or connect a supported Windows/browser adapter for the target device."
    }
}
