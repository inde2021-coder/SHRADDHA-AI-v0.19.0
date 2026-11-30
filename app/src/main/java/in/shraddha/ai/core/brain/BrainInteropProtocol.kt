package in.shraddha.ai.core.brain

/**
 * Versioned, platform-neutral contract shared by Android and Windows clients.
 * This DTO contains task intent and step metadata only; it never carries API keys,
 * access tokens, raw private memory, or executable shell/PowerShell strings.
 */
data class BrainInteropStep(
    val id: String,
    val capability: String,
    val instruction: String,
    val dependsOn: List<String>,
    val risk: String,
    val approval: String,
    val expectedOutcome: String,
    val idempotencyKey: String
)

data class BrainInteropEnvelope(
    val schemaVersion: Int = CURRENT_SCHEMA,
    val requestId: String,
    val conversationId: String,
    val sourcePlatform: String,
    val locale: String,
    val goal: String,
    val intent: String,
    val steps: List<BrainInteropStep>,
    val requiresClarification: Boolean,
    val clarification: String?,
    val approvalRequired: Boolean,
    val createdAtEpochMs: Long
) {
    /** JSON-ready camelCase map consumed by the Windows companion's protocol parser. */
    fun toWireMap(): Map<String, Any?> = mapOf(
        "schemaVersion" to schemaVersion,
        "requestId" to requestId,
        "conversationId" to conversationId,
        "sourcePlatform" to sourcePlatform,
        "locale" to locale,
        "goal" to goal,
        "intent" to intent,
        "steps" to steps.map { step ->
            mapOf(
                "id" to step.id,
                "capability" to step.capability,
                "instruction" to step.instruction,
                "dependsOn" to step.dependsOn,
                "risk" to step.risk,
                "approval" to step.approval,
                "expectedOutcome" to step.expectedOutcome,
                "idempotencyKey" to step.idempotencyKey
            )
        },
        "requiresClarification" to requiresClarification,
        "clarification" to clarification,
        "approvalRequired" to approvalRequired,
        "createdAtEpochMs" to createdAtEpochMs
    )

    fun validate(): Result<Unit> = runCatching {
        require(schemaVersion == CURRENT_SCHEMA) { "Unsupported Shraddha Brain protocol version." }
        require(requestId.matches(Regex("[A-Za-z0-9_-]{1,80}")))
        require(conversationId.isNotBlank() && conversationId.length <= 120)
        require(sourcePlatform in SUPPORTED_PLATFORMS)
        require(locale.isNotBlank() && locale.length <= 32)
        require(goal.isNotBlank() && goal.length <= 4_000)
        require(intent.isNotBlank() && intent.length <= 40)
        require(steps.size <= 100)
        require(steps.isNotEmpty() || requiresClarification) { "An executable plan must contain at least one step." }
        require(approvalRequired == steps.any { it.approval != "AUTO" }) {
            "Plan-level approval and step-level approval gates must agree."
        }
        require(createdAtEpochMs > 0L)
        require(!requiresClarification || !clarification.isNullOrBlank())
        val ids = steps.map { it.id }
        require(ids.distinct().size == ids.size)
        val seen = mutableSetOf<String>()
        val idempotencyKeys = mutableSetOf<String>()
        steps.forEach { step ->
            require(step.id.isNotBlank() && step.capability.matches(Regex("[a-zA-Z0-9_.-]{1,100}")))
            require(step.instruction.isNotBlank() && step.instruction.length <= 2_000)
            require(step.risk in setOf("LOW", "MEDIUM", "HIGH", "CRITICAL"))
            require(step.approval in setOf("AUTO", "ASK_BEFORE_EXECUTION", "ASK_BEFORE_COMMIT", "BLOCK"))
            require(step.idempotencyKey.matches(Regex("[a-fA-F0-9]{64}")) && idempotencyKeys.add(step.idempotencyKey)) {
                "Step idempotency keys must be valid and unique."
            }
            require(step.expectedOutcome.length <= 1_000)
            require(step.dependsOn.distinct().size == step.dependsOn.size && step.id !in step.dependsOn)
            require(step.dependsOn.all { it in seen }) { "Workflow dependencies must be unique, ordered and refer to earlier steps." }
            seen += step.id
        }
    }

    companion object {
        const val CURRENT_SCHEMA = 1
        val SUPPORTED_PLATFORMS = setOf("ANDROID", "WINDOWS", "DESKTOP")
        fun from(
            plan: TaskPlan,
            approvalRequired: Boolean,
            platform: String,
            locale: String
        ) = BrainInteropEnvelope(
            requestId = plan.id,
            conversationId = plan.conversationId,
            sourcePlatform = platform,
            locale = locale,
            goal = plan.sourceText,
            intent = plan.intent.kind.name,
            steps = plan.steps.map { step ->
                BrainInteropStep(step.id, step.capability, step.instruction, step.dependsOn.toList(),
                    step.risk.name, step.approval.name, step.expectedOutcome, step.idempotencyKey)
            },
            requiresClarification = plan.requiresClarification,
            clarification = plan.clarification,
            approvalRequired = approvalRequired,
            createdAtEpochMs = plan.createdAtEpochMs
        )
    }
}
