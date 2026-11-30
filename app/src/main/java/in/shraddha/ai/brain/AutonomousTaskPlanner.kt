package `in`.shraddha.ai.brain

import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale

/** Builds proposed workflows and manages verified checkpoints; never executes external actions. */
object AutonomousTaskPlanner {
    enum class StepState { PENDING, READY, AWAITING_APPROVAL, RUNNING, SUCCEEDED, FAILED, SKIPPED }
    enum class WorkflowState { PLANNED, RUNNING, PAUSED, COMPLETED, NEEDS_ATTENTION }

    data class Step(
        val id: String, val index: Int, val instruction: String, val capability: String,
        val dependsOn: List<String>, val requiresApproval: Boolean,
        val state: StepState = StepState.PENDING, val attempts: Int = 0, val verifiedEvidence: String? = null
    )
    data class Plan(
        val id: String, val originalInstruction: String, val normalizedInstruction: String,
        val createdAt: Long, val state: WorkflowState, val steps: List<Step>, val revision: Int = 1
    )
    data class Transition(val plan: Plan, val accepted: Boolean, val reason: String)

    private val splitters = Regex("""\s+(?:then|and then|after that|next|फिर|उसके बाद|और फिर|तत्पश्चात)\s+""", RegexOption.IGNORE_CASE)
    private val approvalWords = listOf("send", "भेज", "delete", "मिटा", "हटा", "publish", "पोस्ट", "comment", "like", "share", "deploy", "डिप्लॉय", "purchase", "खरीद", "pay", "भुगतान", "submit", "जमा", "book", "बुक", "call", "कॉल", "message", "मैसेज", "update", "बदल")
    private val capabilities = listOf(
        "github" to listOf("github", "गिटहब", "pull request", "branch", "repository", "repo"),
        "vercel" to listOf("vercel", "वर्सेल", "deployment", "deploy", "डिप्लॉय"),
        "browser" to listOf("website", "browser", "chrome", "वेबसाइट", "ब्राउज़र", "पेज खोल"),
        "windows_files" to listOf("file", "folder", "pdf", "word", "excel", "powerpoint", "फ़ाइल", "फोल्डर", "दस्तावेज़"),
        "communication" to listOf("whatsapp", "email", "ईमेल", "मैसेज", "message", "भेज"),
        "android_device" to listOf("phone", "android", "मोबाइल", "फोन", "सेटिंग")
    )

    fun createPlan(instruction: String, nowMillis: Long = System.currentTimeMillis()): Plan {
        require(instruction.isNotBlank()) { "Task instruction cannot be blank." }
        require(instruction.length <= 8_000) { "Task instruction is too long." }
        val normalized = normalize(instruction)
        val parts = splitters.split(instruction.trim()).map { it.trim().trim(',', ';', '.', '।') }
            .filter { it.isNotBlank() }
        require(parts.size in 1..20) { "A workflow can contain at most 20 explicit steps; no steps were discarded." }
        val planId = digest("$normalized|$nowMillis").take(24)
        val steps = parts.mapIndexed { index, text ->
            val id = digest("$planId|$index|${normalize(text)}").take(20)
            val dependency = if (index == 0) emptyList() else listOf(
                digest("$planId|${index - 1}|${normalize(parts[index - 1])}").take(20)
            )
            val q = normalize(text)
            Step(id, index, text.take(1_000),
                capabilities.firstOrNull { (_, words) -> words.any { q.contains(normalize(it)) } }?.first ?: "reasoning",
                dependency, approvalWords.any { q.contains(normalize(it)) },
                if (index == 0) {
                    if (approvalWords.any { q.contains(normalize(it)) }) StepState.AWAITING_APPROVAL else StepState.READY
                } else StepState.PENDING)
        }
        return Plan(planId, instruction.trim(), normalized, nowMillis, WorkflowState.PLANNED, steps)
    }

    fun approveStep(plan: Plan, stepId: String, explicitApproval: Boolean): Transition {
        val i = plan.steps.indexOfFirst { it.id == stepId }
        if (i < 0) return reject(plan, "Step does not belong to this workflow.")
        val step = plan.steps[i]
        if (!step.requiresApproval || step.state != StepState.AWAITING_APPROVAL) return reject(plan, "Step is not awaiting approval.")
        if (!explicitApproval) return reject(plan, "User approval was not granted.")
        if (!dependenciesSucceeded(plan, step)) return reject(plan, "Prerequisite steps are not verified.")
        val updated = plan.steps.toMutableList().also { it[i] = step.copy(state = StepState.READY) }
        return accept(plan.copy(state = WorkflowState.RUNNING, steps = updated, revision = plan.revision + 1), "Approval applies to this step only.")
    }

    fun startStep(plan: Plan, stepId: String): Transition {
        val i = plan.steps.indexOfFirst { it.id == stepId }
        if (i < 0) return reject(plan, "Step does not belong to this workflow.")
        val step = plan.steps[i]
        if (plan.steps.any { it.state == StepState.RUNNING }) return reject(plan, "Another step is already running.")
        if (step.state != StepState.READY || !dependenciesSucceeded(plan, step)) return reject(plan, "Step is not ready or its prerequisites are unverified.")
        val updated = plan.steps.toMutableList().also { it[i] = step.copy(state = StepState.RUNNING, attempts = step.attempts + 1) }
        return accept(plan.copy(state = WorkflowState.RUNNING, steps = updated, revision = plan.revision + 1), "Step started.")
    }

    /** Success cannot be recorded without evidence from the real executor. */
    fun recordResult(plan: Plan, stepId: String, succeeded: Boolean, evidence: String?): Transition {
        val i = plan.steps.indexOfFirst { it.id == stepId }
        if (i < 0) return reject(plan, "Step does not belong to this workflow.")
        val step = plan.steps[i]
        if (step.state != StepState.RUNNING) return reject(plan, "Only a running step can receive a result.")
        if (succeeded && evidence.isNullOrBlank()) return reject(plan, "Success requires verifiable evidence.")
        val updated = plan.steps.toMutableList()
        updated[i] = step.copy(state = if (succeeded) StepState.SUCCEEDED else StepState.FAILED,
            verifiedEvidence = if (succeeded) evidence!!.take(500) else null)
        if (succeeded && i + 1 < updated.size && updated[i + 1].state == StepState.PENDING) {
            val next = updated[i + 1]
            updated[i + 1] = next.copy(state = if (next.requiresApproval) StepState.AWAITING_APPROVAL else StepState.READY)
        }
        val workflow = when {
            updated.all { it.state == StepState.SUCCEEDED || it.state == StepState.SKIPPED } -> WorkflowState.COMPLETED
            !succeeded -> WorkflowState.NEEDS_ATTENTION
            else -> WorkflowState.RUNNING
        }
        return accept(plan.copy(state = workflow, steps = updated, revision = plan.revision + 1),
            if (succeeded) "Verified result recorded." else "Step failed; workflow requires recovery.")
    }

    /** Pause only at a safe checkpoint; an in-flight external action must be reconciled first. */
    fun pause(plan: Plan): Transition {
        if (plan.state == WorkflowState.COMPLETED) return reject(plan, "Completed workflow cannot be paused.")
        if (plan.steps.any { it.state == StepState.RUNNING }) {
            return reject(plan, "An action is in flight; reconcile its outcome before pausing.")
        }
        return accept(plan.copy(state = WorkflowState.PAUSED, revision = plan.revision + 1),
            "Workflow paused at a safe checkpoint.")
    }

    /** Failed actions can be retried only after explicit user review; they are never auto-replayed. */
    fun retryFailedStep(plan: Plan, stepId: String, userReviewedAndApproved: Boolean): Transition {
        val index = plan.steps.indexOfFirst { it.id == stepId }
        if (index < 0) return reject(plan, "Step does not belong to this workflow.")
        val step = plan.steps[index]
        if (step.state != StepState.FAILED) return reject(plan, "Only a failed step can be retried.")
        if (!userReviewedAndApproved) return reject(plan, "Retry requires explicit user review and approval.")
        if (!dependenciesSucceeded(plan, step)) return reject(plan, "Prerequisite steps are not verified.")
        val updated = plan.steps.toMutableList()
        updated[index] = step.copy(
            state = if (step.requiresApproval) StepState.AWAITING_APPROVAL else StepState.READY,
            verifiedEvidence = null
        )
        return accept(plan.copy(state = WorkflowState.RUNNING, steps = updated, revision = plan.revision + 1),
            "Reviewed retry is ready; consequential steps still require fresh step-specific approval.")
    }

    /** Completed steps are preserved; uncertain in-flight actions are never replayed automatically. */
    fun resume(plan: Plan, expectedPlanId: String, expectedRevision: Int): Transition {
        if (plan.id != expectedPlanId) return reject(plan, "Workflow identity mismatch.")
        if (plan.revision != expectedRevision) return reject(plan, "Workflow checkpoint is stale.")
        if (plan.steps.any { it.state == StepState.RUNNING }) return reject(plan, "In-flight outcome is unknown; reconcile before resuming.")
        if (plan.steps.any { it.state == StepState.FAILED }) return reject(plan, "Failed step must be reviewed before resuming.")
        val next = plan.steps.firstOrNull { it.state == StepState.PENDING || it.state == StepState.READY || it.state == StepState.AWAITING_APPROVAL }
            ?: return reject(plan, "No resumable steps remain.")
        if (!dependenciesSucceeded(plan, next)) return reject(plan, "Checkpoint dependencies are incomplete.")
        val updated = plan.steps.map { step ->
            if (step.id == next.id && step.state == StepState.PENDING)
                step.copy(state = if (step.requiresApproval) StepState.AWAITING_APPROVAL else StepState.READY)
            else step
        }
        return accept(plan.copy(state = WorkflowState.RUNNING, steps = updated, revision = plan.revision + 1),
            "Resumed at the first uncompleted step.")
    }

    private fun dependenciesSucceeded(plan: Plan, step: Step) =
        step.dependsOn.all { dependency -> plan.steps.any { it.id == dependency && it.state == StepState.SUCCEEDED } }
    private fun normalize(value: String) = Normalizer.normalize(value, Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT).replace(Regex("[\\p{Punct}\\s\\u0964\\u0965]+"), " ").trim()
    private fun digest(value: String) = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    private fun reject(plan: Plan, reason: String) = Transition(plan, false, reason)
    private fun accept(plan: Plan, reason: String) = Transition(plan, true, reason)
}
