package `in`.shraddha.ai.future

import `in`.shraddha.ai.operator.OperatorActionType
import `in`.shraddha.ai.operator.OperatorStep
import `in`.shraddha.ai.operator.OperatorStepInputPolicy
import `in`.shraddha.ai.operator.UniversalVisibleStep
import `in`.shraddha.ai.operator.UniversalCommandPlatform
import `in`.shraddha.ai.operator.PlannedOperatorAction
import org.json.JSONObject
import java.util.UUID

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

    /**
     * Adapts the existing Universal Task Planner output into the macro approval
     * protocol. This bridge is Android-only: Windows steps must stay on the PC
     * UIA workflow and are never reinterpreted as Android Accessibility actions.
     */
    fun createFromUniversalSteps(
        id: String,
        title: String,
        steps: List<UniversalVisibleStep>
    ): MacroProtocolPlan {
        require(steps.isNotEmpty() && steps.size <= MAX_STEPS) {
            "A protocol must contain 1-$MAX_STEPS steps"
        }
        val commands = steps.mapIndexed { index, step ->
            require(step.preferredPlatform == UniversalCommandPlatform.ANDROID_ACCESSIBILITY) {
                "Universal step ${index + 1} targets an unsupported macro platform"
            }
            OperatorStep(
                action = step.action,
                target = step.target,
                value = step.value,
                expectedVisibleText = step.expectedVisibleText,
                requiresConfirmation = step.action in setOf(
                    OperatorActionType.CLICK_TEXT,
                    OperatorActionType.TYPE_TEXT
                ),
                explicitlyAuthorizedByUser = step.explicitlyAuthorizedByUser,
                requiredContextText = step.requiredContextText,
                preferredPlatform = step.preferredPlatform
            )
        }
        return createTyped(id, title, commands)
    }

    /**
     * Builds a plan from explicit user-selected action IDs. Unknown IDs fail closed.
     * Free-form command text must never be converted to action IDs without review.
     */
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
    /** Parse a bounded, typed Android-only macro payload. Unknown actions/platforms fail closed. */
    fun fromJson(raw: String): MacroProtocolPlan {
        require(raw.length in 1..32_768) { "Macro payload is empty or too large" }
        val root = JSONObject(raw)
        fun requiredText(source: JSONObject, key: String, max: Int): String {
            val value = source.opt(key)
            require(value is String && value.isNotBlank() && value.length <= max) {
                "Invalid macro field: $key"
            }
            return value
        }
        fun optionalText(source: JSONObject, key: String, max: Int): String {
            val value = source.opt(key) ?: return ""
            require(value is String && value.length <= max) { "Invalid macro field: $key" }
            return value
        }
        val id = optionalText(root, "id", 64).ifBlank { "macro_${UUID.randomUUID().toString().replace("-", "")}" }
        val title = optionalText(root, "title", 120).ifBlank { "Reviewed Android macro" }
        val steps = root.optJSONArray("steps")
            ?: throw IllegalArgumentException("Macro steps must be an array")
        require(steps.length() in 1..MAX_STEPS) { "A protocol must contain 1-$MAX_STEPS steps" }
        val commands = (0 until steps.length()).map { index ->
            val item = steps.optJSONObject(index)
                ?: throw IllegalArgumentException("Invalid macro step at index $index")
            val action = MacroAction.fromKey(requiredText(item, "action", 32).lowercase())
                ?: throw IllegalArgumentException("Action is not allowlisted at step ${index + 1}")
            val platform = optionalText(item, "platform", 48)
                .ifBlank { UniversalCommandPlatform.ANDROID_ACCESSIBILITY.name }
            require(platform == UniversalCommandPlatform.ANDROID_ACCESSIBILITY.name) {
                "Only Android Accessibility macros are supported by this host"
            }
            val commandType = when (action) {
                MacroAction.OPEN_APP -> OperatorActionType.OPEN_APP
                MacroAction.BACK -> OperatorActionType.BACK
                MacroAction.SCROLL_FORWARD -> OperatorActionType.SCROLL_FORWARD
                MacroAction.SCROLL_BACKWARD -> OperatorActionType.SCROLL_BACKWARD
                MacroAction.CLICK_TEXT -> OperatorActionType.CLICK_TEXT
                MacroAction.TYPE_TEXT -> OperatorActionType.TYPE_TEXT
            }
            val explicit = item.opt("explicitlyAuthorizedByUser")?.let {
                require(it is Boolean) { "Invalid macro authorization flag" }
                it
            } ?: false
            OperatorStep(
                action = commandType,
                target = optionalText(item, "target", 200),
                value = optionalText(item, "value", 2_000),
                expectedVisibleText = requiredText(item, "expectedVisibleText", 500),
                requiresConfirmation = action.risk == Risk.SENSITIVE,
                explicitlyAuthorizedByUser = explicit,
                preferredPlatform = UniversalCommandPlatform.ANDROID_ACCESSIBILITY
            )
        }
        return createTyped(id, title, commands)
    }

}

/** Convert a validated macro to MainBrain's existing approval/journal workflow contract. */
fun MacroProtocolPlan.toMainBrainRequest(): MainBrain.WorkflowRequest =
    MainBrain.WorkflowRequest(
        id = id,
        title = title,
        actions = steps.map { step ->
            val command = requireNotNull(step.command) { "Macro step has no typed command" }
            PlannedOperatorAction(
                id = step.id,
                title = step.title,
                step = command.copy(),
                risk = step.action.risk,
                requiresApproval = true
            )
        }
    )
