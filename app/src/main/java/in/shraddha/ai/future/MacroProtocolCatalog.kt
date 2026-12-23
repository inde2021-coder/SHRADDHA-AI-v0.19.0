package `in`.shraddha.ai.future

import `in`.shraddha.ai.operator.OperatorActionType
import `in`.shraddha.ai.operator.OperatorStep
import `in`.shraddha.ai.operator.OperatorStepInputPolicy

/**
 * ULTRON-inspired macro protocol planner.
 *
 * This module only validates and previews a sequence. It never executes commands,
 * invokes a shell, reads the clipboard, changes system settings, or deletes data.
 * A host must route each approved step through an already-authorized adapter.
 */
enum class MacroAction(val key: String, val risk: Risk) {
    OPEN_APP("open_app", Risk.REVERSIBLE),
    BACK("back", Risk.REVERSIBLE),
    SCROLL_FORWARD("scroll_forward", Risk.REVERSIBLE),
    SCROLL_BACKWARD("scroll_backward", Risk.REVERSIBLE),
    CLICK_TEXT("click_text", Risk.SENSITIVE),
    TYPE_TEXT("type_text", Risk.SENSITIVE);

    companion object {
        fun fromKey(key: String): MacroAction? =
            entries.firstOrNull { it.key == key.trim().lowercase() }
    }
}

data class MacroProtocolStep(
    val id: String,
    val action: MacroAction,
    val title: String,
    /** Typed intent is retained for a permission-aware host; this catalog never executes it. */
    val command: OperatorStep? = null
)

data class MacroProtocolPlan(
    val id: String,
    val title: String,
    val steps: List<MacroProtocolStep>
) {
    /** Convert to the existing approval/verification lifecycle; every macro step needs consent. */
    fun toWorkflowSnapshot(): WorkflowSnapshot = WorkflowSnapshot(
        id = id,
        title = title,
        status = WorkflowStatus.DRAFT,
        currentStep = 0,
        steps = steps.map { step ->
            WorkflowStep(
                id = step.id,
                title = step.title,
                risk = step.action.risk,
                requiresApproval = true
            )
        },
        message = "Preview only. Each action requires fresh user approval."
    )
}

object MacroProtocolCatalog {
    private const val MAX_STEPS = 24

    /**
     * Builds a plan from explicit user-selected actions. Unknown action IDs fail closed.
     * The caller must not turn free-form command text into action IDs without review.
     */
    /**
     * Builds a typed plan using the existing OperatorStep target/value/context/platform contract.
     * This does not dispatch actions; a host must obtain fresh approval and verify each step.
     */
    fun createTyped(id: String, title: String, commands: List<OperatorStep>): MacroProtocolPlan {
        require(id.matches(Regex("[A-Za-z0-9_-]{1,64}"))) { "Invalid protocol ID" }
        require(title.isNotBlank() && title.length <= 120) { "Invalid protocol title" }
        require(commands.isNotEmpty() && commands.size <= MAX_STEPS) {
            "A protocol must contain 1-$MAX_STEPS steps"
        }
        val steps = commands.mapIndexed { index, command ->
            require(OperatorStepInputPolicy.isValid(command)) { "Invalid command input at step ${index + 1}" }
            val action = when (command.action) {
                OperatorActionType.OPEN_APP -> MacroAction.OPEN_APP
                OperatorActionType.BACK -> MacroAction.BACK
                OperatorActionType.SCROLL_FORWARD -> MacroAction.SCROLL_FORWARD
                OperatorActionType.SCROLL_BACKWARD -> MacroAction.SCROLL_BACKWARD
                OperatorActionType.CLICK_TEXT -> MacroAction.CLICK_TEXT
                OperatorActionType.TYPE_TEXT -> MacroAction.TYPE_TEXT
                else -> throw IllegalArgumentException("Action is not allowlisted: ${command.action}")
            }
            MacroProtocolStep("step_${index + 1}", action, command.action.name.replace('_', ' ').lowercase(), command)
        }
        return MacroProtocolPlan(id, title.trim(), steps)
    }

    fun create(
        id: String,
        title: String,
        actions: List<Pair<String, String>>
    ): MacroProtocolPlan {
        require(id.matches(Regex("[A-Za-z0-9_-]{1,64}"))) { "Invalid protocol ID" }
        require(title.isNotBlank() && title.length <= 120) { "Invalid protocol title" }
        require(actions.isNotEmpty() && actions.size <= MAX_STEPS) {
            "A protocol must contain 1-$MAX_STEPS steps"
        }

        val steps = actions.mapIndexed { index, (actionKey, stepTitle) ->
            val action = MacroAction.fromKey(actionKey)
                ?: throw IllegalArgumentException("Action is not allowlisted: $actionKey")
            require(stepTitle.isNotBlank() && stepTitle.length <= 120) { "Invalid step title" }
            MacroProtocolStep("step_${index + 1}", action, stepTitle.trim())
        }
        return MacroProtocolPlan(id, title.trim(), steps)
    }
}
