package `in`.shraddha.ai.future

/**
 * ULTRON-inspired macro protocol planner.
 * Preview and approval lifecycle only: this catalog never executes device or app actions.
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
            values().firstOrNull { it.key == key.trim().lowercase() }
    }
}

data class MacroProtocolStep(val id: String, val action: MacroAction, val title: String)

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
}

object MacroProtocolCatalog {
    private const val MAX_STEPS = 24

    fun create(id: String, title: String, actions: List<Pair<String, String>>): MacroProtocolPlan {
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
