package `in`.shraddha.ai.future

import `in`.shraddha.ai.operator.OperatorActionType
import `in`.shraddha.ai.operator.OperatorStep
import `in`.shraddha.ai.operator.PlannedOperatorAction
import `in`.shraddha.ai.operator.UniversalCommandPlatform
import `in`.shraddha.ai.operator.security.OperatorSafetyPolicy
import org.json.JSONArray
import org.json.JSONObject

/**
 * ULTRON-inspired macro protocol planner.
 * Legacy plans remain preview-only. Typed plans can be converted to Main Brain requests,
 * but conversion itself never executes an action or grants user consent.
 */
enum class MacroAction(val key: String, val risk: Risk, val operatorAction: OperatorActionType) {
    OPEN_APP("open_app", Risk.REVERSIBLE, OperatorActionType.OPEN_APP),
    BACK("back", Risk.REVERSIBLE, OperatorActionType.BACK),
    SCROLL_FORWARD("scroll_forward", Risk.REVERSIBLE, OperatorActionType.SCROLL_FORWARD),
    SCROLL_BACKWARD("scroll_backward", Risk.REVERSIBLE, OperatorActionType.SCROLL_BACKWARD),
    CLICK_TEXT("click_text", Risk.SENSITIVE, OperatorActionType.CLICK_TEXT),
    TYPE_TEXT("type_text", Risk.SENSITIVE, OperatorActionType.TYPE_TEXT);

    companion object {
        fun fromKey(key: String): MacroAction? =
            values().firstOrNull { it.key == key.trim().lowercase() }
    }
}

/** Explicit action data. Titles are presentation only and are never interpreted as targets. */
data class MacroProtocolStepInput(
    val actionKey: String,
    val title: String,
    val target: String = "",
    val value: String = "",
    val expectedVisibleText: String = "",
    val requiredContextText: String = "",
    val expectedMessageText: String = "",
    val platform: UniversalCommandPlatform = UniversalCommandPlatform.ANDROID_ACCESSIBILITY
)

data class MacroProtocolStep(
    val id: String,
    val action: MacroAction,
    val title: String,
    val target: String = "",
    val value: String = "",
    val expectedVisibleText: String = "",
    val requiredContextText: String = "",
    val expectedMessageText: String = "",
    val platform: UniversalCommandPlatform = UniversalCommandPlatform.ANDROID_ACCESSIBILITY
) {
    /** Creates a typed action for the existing approval/journal/verification bridge. */
    fun toPlannedOperatorAction(): PlannedOperatorAction {
        val step = OperatorStep(
            action = action.operatorAction,
            target = target,
            value = value,
            expectedVisibleText = expectedVisibleText,
            requiresConfirmation = true,
            explicitlyAuthorizedByUser = false,
            requiredContextText = requiredContextText,
            expectedMessageText = expectedMessageText,
            preferredPlatform = platform
        )
        val decision = OperatorSafetyPolicy.assess(
            step.action.name, step.target, step.value, step.expectedVisibleText,
            step.explicitlyAuthorizedByUser, step.requiredContextText
        )
        require(decision.risk == OperatorSafetyPolicy.Risk.LOW) {
            "Macro step requires a separate explicit user-intent flow and cannot be pre-authorized by a saved macro: " + decision.reason
        }
        return PlannedOperatorAction(
            id = id,
            title = title,
            step = step,
            risk = if (action.risk == Risk.SENSITIVE || decision.risk == OperatorSafetyPolicy.Risk.CONFIRM)
                Risk.SENSITIVE else action.risk,
            requiresApproval = true
        )
    }
}

data class MacroProtocolPlan(val id: String, val title: String, val steps: List<MacroProtocolStep>) {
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

    /** Pure conversion only; MainBrain still owns queueing, approval, journaling and execution. */
    fun toOperatorActions(): List<PlannedOperatorAction> =
        steps.mapIndexed { index, step ->
            step.toPlannedOperatorAction().copy(
                // A macro mutates one live screen: preserve its authored order even if the
                // general scheduler later adds priorities or other ready workflows.
                dependsOn = if (index == 0) emptySet() else setOf(steps[index - 1].id)
            )
        }

    /** Build the exact typed MainBrain request without queueing or executing it. */
    fun toMainBrainRequest(): MainBrain.WorkflowRequest = MainBrain.WorkflowRequest(
        id = id,
        title = title,
        actions = toOperatorActions(),
        priority = 2
    )

    /** JSON transport to OperatorActivity; contains only the reviewed typed plan. */
    fun toJson(): String = JSONObject().put("id", id).put("title", title).put(
        "steps", JSONArray().apply {
            steps.forEach { step ->
                put(JSONObject()
                    .put("actionKey", step.action.key)
                    .put("title", step.title)
                    .put("target", step.target)
                    .put("value", step.value)
                    .put("expectedVisibleText", step.expectedVisibleText)
                    .put("requiredContextText", step.requiredContextText)
                    .put("expectedMessageText", step.expectedMessageText)
                    .put("platform", step.platform.name))
            }
        }
    ).toString()
}

object MacroProtocolCatalog {
    private const val MAX_STEPS = 24

    /** Parse untrusted UI JSON through the same strict typed-plan validation as programmatic input. */
    fun fromJson(raw: String): MacroProtocolPlan {
        require(raw.length in 2..64_000) { "Macro JSON size must be 2-64,000 characters" }
        val root = JSONObject(raw)
        val array = root.getJSONArray("steps")
        val inputs = (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            MacroProtocolStepInput(
                actionKey = item.getString("actionKey"),
                title = item.getString("title"),
                target = item.optString("target"),
                value = item.optString("value"),
                expectedVisibleText = item.optString("expectedVisibleText"),
                requiredContextText = item.optString("requiredContextText"),
                expectedMessageText = item.optString("expectedMessageText"),
                platform = UniversalCommandPlatform.valueOf(
                    item.optString("platform", UniversalCommandPlatform.ANDROID_ACCESSIBILITY.name)
                )
            )
        }
        return createTyped(
            id = root.getString("id"),
            title = root.getString("title"),
            inputs = inputs
        )
    }
    private const val MAX_TARGET = 160
    private const val MAX_VALUE = 1_000
    private const val MAX_POSTCONDITION = 300

    fun create(id: String, title: String, actions: List<Pair<String, String>>): MacroProtocolPlan =
        createTyped(id, title, actions.map { (key, label) ->
            MacroProtocolStepInput(actionKey = key, title = label)
        }, allowPreviewOnly = true)

    /** Strict constructor for execution-ready typed plans; malformed or underspecified steps fail closed. */
    fun createTyped(
        id: String,
        title: String,
        inputs: List<MacroProtocolStepInput>,
        allowPreviewOnly: Boolean = false
    ): MacroProtocolPlan {
        require(id.matches(Regex("[A-Za-z0-9_-]{1,64}"))) { "Invalid protocol ID" }
        require(title.isNotBlank() && title.length <= 120) { "Invalid protocol title" }
        require(inputs.isNotEmpty() && inputs.size <= MAX_STEPS) {
            "A protocol must contain 1-$MAX_STEPS steps"
        }
        val steps = inputs.mapIndexed { index, input ->
            val action = MacroAction.fromKey(input.actionKey)
                ?: throw IllegalArgumentException("Action is not allowlisted: ${input.actionKey}")
            require(input.title.isNotBlank() && input.title.length <= 120) { "Invalid step title" }
            require(input.target.length <= MAX_TARGET && input.value.length <= MAX_VALUE &&
                input.expectedVisibleText.length <= MAX_POSTCONDITION &&
                input.requiredContextText.length <= 160 &&
                input.expectedMessageText.length <= MAX_VALUE) { "Macro step input exceeds its safe limit" }
            require(input.platform in setOf(
                UniversalCommandPlatform.ANDROID_ACCESSIBILITY,
                UniversalCommandPlatform.WINDOWS_COMPANION
            )) { "Macro platform is not supported for direct Operator execution" }
            require(listOf(input.target, input.value, input.expectedVisibleText,
                input.requiredContextText, input.expectedMessageText).all(::safeText)) {
                "Macro step contains control or formatting characters"
            }
            if (!allowPreviewOnly) validateTypedAction(action, input)
            MacroProtocolStep(
                id = "step_${index + 1}", action = action, title = input.title.trim(),
                target = input.target.trim(), value = input.value,
                expectedVisibleText = input.expectedVisibleText,
                requiredContextText = input.requiredContextText,
                expectedMessageText = input.expectedMessageText,
                platform = input.platform
            )
        }
        val plan = MacroProtocolPlan(id, title.trim(), steps)
        if (!allowPreviewOnly) plan.toOperatorActions() // run safety policy before returning a typed plan
        return plan
    }

    private fun validateTypedAction(action: MacroAction, input: MacroProtocolStepInput) {
        when (action) {
            MacroAction.OPEN_APP, MacroAction.CLICK_TEXT ->
                require(input.target.isNotBlank()) { "${action.key} requires an explicit target" }
            MacroAction.TYPE_TEXT -> {
                require(input.target.isNotBlank() && input.value.isNotBlank()) {
                    "type_text requires separate target and value fields"
                }
            }
            MacroAction.BACK, MacroAction.SCROLL_FORWARD, MacroAction.SCROLL_BACKWARD ->
                require(input.target.isBlank() && input.value.isBlank()) {
                    "${action.key} does not accept a target or typed value"
                }
        }
        if (action == MacroAction.CLICK_TEXT || action == MacroAction.TYPE_TEXT) {
            require(input.expectedVisibleText.isNotBlank()) {
                "${action.key} requires an independent visible postcondition"
            }
        }
    }

    private fun safeText(value: String): Boolean = value.none { character ->
        val type = Character.getType(character.code)
        (type == Character.CONTROL.toInt() && character !in charArrayOf('\n', '\r', '\t')) ||
            type == Character.FORMAT.toInt()
    }
}
