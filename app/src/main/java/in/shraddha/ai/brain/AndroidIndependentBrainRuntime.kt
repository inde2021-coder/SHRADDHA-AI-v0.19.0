package in.shraddha.ai.brain

import android.content.Context
import in.shraddha.ai.core.brain.*
import in.shraddha.ai.future.KnowledgeNode
import in.shraddha.ai.future.PersistentKnowledgeGraph
import in.shraddha.ai.future.MainBrain
import in.shraddha.ai.future.IndependentDecision
import in.shraddha.ai.future.IndependentBrainAnalysis
import in.shraddha.ai.learning.CurriculumProgressStore
import java.security.MessageDigest

/**
 * Android composition root for Shraddha's independent brain.
 * Chat and voice use this same entry point; Windows consumes BrainInteropEnvelope.
 */
object AndroidIndependentBrainRuntime {
    private val recoveryDone = java.util.concurrent.atomic.AtomicBoolean(false)

    data class Prepared(
        val analysis: IndependentBrainAnalysis,
        val decision: BrainDecision,
        val envelope: BrainInteropEnvelope?,
        val controller: IndependentBrainWorkflowController
    )

    data class RecoverySession(
        val workflowId: String,
        val snapshot: WorkflowGateSnapshot,
        val controller: IndependentBrainWorkflowController
    )

    fun prepare(
        context: Context,
        goal: String,
        conversationId: String = "android-main",
        locale: String = "hi-IN",
        platform: String = "ANDROID"
    ): Prepared {
        val app = context.applicationContext
        require(goal.isNotBlank() && goal.length <= 4_000) { "Instruction must contain 1–4000 characters." }
        require(platform in BrainInteropEnvelope.SUPPORTED_PLATFORMS)

        val memoryContext = buildLocalContext(app, goal)
        val analysis = MainBrain.analyzeLocally(app, goal)
        val journal = EncryptedIndependentBrainStore(app)
        ensureRecovered(journal)
        val clock = object : BrainClock { override fun nowEpochMs() = System.currentTimeMillis() }
        val capabilities = object : CapabilityRegistry {
            override fun isAvailable(capability: String, context: BrainContext): Boolean =
                capability in context.enabledCapabilities
        }
        val interpreter = IndependentIntentInterpreter()
        val reasoning = object : ReasoningProvider {
            override fun refine(frame: IntentFrame, context: BrainContext): IntentFrame = frame
        }
        val planner = IndependentTaskPlanner(clock, capabilities)
        val brain = IndependentBrain(interpreter, reasoning, planner, journal, clock)
        val enabled = setOf(
            "conversation.respond", "content.plan", "content.write", "content.review",
            "content.read", "content.summarize", "learning.assess", "learning.explain",
            "learning.recall", "web.search", "web.cross_check", "web.synthesize",
            "browser.observe", "browser.resolve_target", "browser.act", "browser.verify",
            "messaging.resolve_recipient", "messaging.compose", "messaging.send", "messaging.verify",
            "files.locate", "files.inspect", "files.manage", "files.verify",
            "social.observe", "social.resolve_target", "social.action", "social.verify"
        )
        val brainContext = BrainContext(
            conversationId = conversationId.take(120),
            userId = "local-device",
            locale = locale.take(32),
            recentTurns = if (memoryContext.isBlank()) emptyList() else listOf(memoryContext.take(3_500)),
            userFacts = emptyMap(),
            enabledCapabilities = enabled,
            offline = true
        )
        val decision = when (analysis.decision) {
            IndependentDecision.CLARIFY -> BrainDecision(null, analysis.clarification ?: "कृपया निर्देश स्पष्ट करें।", false)
            IndependentDecision.REFUSE -> BrainDecision(null, "यह अनुरोध स्थानीय सुरक्षा नीति के कारण रोका गया है।", false,
                "Independent local safety reasoning refused the request.")
            else -> {
                val planned = brain.think(goal, brainContext)
                if (analysis.decision == IndependentDecision.REQUIRE_APPROVAL && planned.plan != null) {
                    val gatedPlan = if (planned.plan.steps.any { it.approval != ApprovalPolicy.AUTO }) {
                        planned.plan
                    } else {
                        planned.plan.copy(steps = planned.plan.steps.mapIndexed { index, step ->
                            if (index == 0) step.copy(
                                risk = RiskLevel.HIGH,
                                approval = ApprovalPolicy.ASK_BEFORE_EXECUTION
                            ) else step
                        })
                    }
                    val entry = journal.get(planned.plan.id)
                    if (entry != null && entry.status in setOf(TaskStatus.PLANNED, TaskStatus.WAITING_APPROVAL)) {
                        journal.save(entry.copy(
                            plan = gatedPlan,
                            status = TaskStatus.WAITING_APPROVAL,
                            updatedAtEpochMs = clock.nowEpochMs()
                        ))
                    }
                    planned.copy(plan = gatedPlan, approvalRequired = true)
                } else planned
            }
        }
        // Compile remote Windows/account work into the exact typed adapters available on the PC.
        // Unsupported or ambiguous instructions are converted into a clarification, never a guessed action.
        val outboundDecision = if (platform == "ANDROID" && decision.plan?.intent?.kind in setOf(
                IntentKind.BROWSER_TASK, IntentKind.MESSAGE_SEND, IntentKind.SOCIAL_ACTION, IntentKind.FILE_OPERATION
            )) {
            val originalPlan = requireNotNull(decision.plan)
            val compiled = WindowsBrainPlanCompiler.compile(goal, originalPlan)
            if (compiled.plan == null) {
                decision.copy(
                    plan = null,
                    response = compiled.clarification ?: "कृपया निर्देश स्पष्ट करें।",
                    approvalRequired = false,
                    blockedReason = "WINDOWS_PLAN_NEEDS_CLARIFICATION"
                )
            } else {
                val typedPlan = requireNotNull(compiled.plan)
                val needsApproval = typedPlan.steps.any { it.approval != ApprovalPolicy.AUTO }
                val entry = journal.get(originalPlan.id)
                if (entry != null && entry.status in setOf(TaskStatus.PLANNED, TaskStatus.WAITING_APPROVAL)) {
                    journal.save(entry.copy(
                        plan = typedPlan,
                        status = if (needsApproval) TaskStatus.WAITING_APPROVAL else TaskStatus.PLANNED,
                        updatedAtEpochMs = clock.nowEpochMs()
                    ))
                }
                decision.copy(plan = typedPlan, approvalRequired = needsApproval)
            }
        } else decision
        val plan = outboundDecision.plan
        val controller = IndependentBrainWorkflowController(
            brain = brain,
            journal = journal,
            approvals = journal,
            clock = clock
        )
        val envelope = plan?.let { BrainInteropEnvelope.from(it, outboundDecision.approvalRequired, platform, locale) }
        envelope?.validate()?.getOrThrow()
        return Prepared(analysis, outboundDecision, envelope, controller)
    }

    /** Lists interrupted workflows after the process-recovery gate has run. */
    fun listInterruptedWorkflows(context: Context): Result<List<RecoverySession>> = runCatching {
        val journal = EncryptedIndependentBrainStore(context.applicationContext)
        ensureRecovered(journal)
        journal.listNeedingReview().getOrThrow().map { entry ->
            recoverWorkflow(context, entry.plan.id)
        }
    }

    /** Reopens an encrypted workflow after process restart without generating a new plan. */
    fun recoverWorkflow(context: Context, workflowId: String): RecoverySession {
        val app = context.applicationContext
        val journal = EncryptedIndependentBrainStore(app)
        ensureRecovered(journal)
        val clock = object : BrainClock { override fun nowEpochMs() = System.currentTimeMillis() }
        val capabilities = object : CapabilityRegistry {
            override fun isAvailable(capability: String, context: BrainContext) = false
        }
        val brain = IndependentBrain(
            IndependentIntentInterpreter(),
            object : ReasoningProvider { override fun refine(frame: IntentFrame, context: BrainContext) = frame },
            IndependentTaskPlanner(clock, capabilities),
            journal,
            clock
        )
        val controller = IndependentBrainWorkflowController(brain, journal, journal, clock)
        return RecoverySession(workflowId, controller.inspect(workflowId), controller)
    }

    fun reconcileInterrupted(
        session: RecoverySession,
        exactStepId: String,
        observedCompleted: Boolean,
        targetSideEvidence: String,
        explicitlyConfirmed: Boolean
    ): WorkflowGateSnapshot = session.controller.reconcileInterrupted(
        session.workflowId, exactStepId, observedCompleted, targetSideEvidence, explicitlyConfirmed
    )

    fun resumeAfterManualReview(session: RecoverySession, explicitlyConfirmed: Boolean): WorkflowGateSnapshot =
        session.controller.resumeAfterReview(session.workflowId, explicitlyConfirmed)

    fun start(prepared: Prepared): WorkflowGateSnapshot =
        prepared.controller.start(requireNotNull(prepared.envelope).requestId)

    fun approve(prepared: Prepared, exactStepIds: Set<String>, explicitlyConfirmed: Boolean): WorkflowGateSnapshot =
        prepared.controller.approve(requireNotNull(prepared.envelope).requestId, exactStepIds, explicitlyConfirmed)

    fun pause(prepared: Prepared): WorkflowGateSnapshot =
        prepared.controller.pause(requireNotNull(prepared.envelope).requestId)

    fun resume(prepared: Prepared): WorkflowGateSnapshot =
        prepared.controller.resume(requireNotNull(prepared.envelope).requestId)

    fun stop(prepared: Prepared): WorkflowGateSnapshot =
        prepared.controller.stop(requireNotNull(prepared.envelope).requestId)

    fun inspect(prepared: Prepared): WorkflowGateSnapshot =
        prepared.controller.inspect(requireNotNull(prepared.envelope).requestId)

    fun reconcileInterrupted(
        prepared: Prepared,
        exactStepId: String,
        observedCompleted: Boolean,
        targetSideEvidence: String,
        explicitlyConfirmed: Boolean
    ): WorkflowGateSnapshot = prepared.controller.reconcileInterrupted(
        requireNotNull(prepared.envelope).requestId,
        exactStepId,
        observedCompleted,
        targetSideEvidence,
        explicitlyConfirmed
    )

    /** User-approved, explicitly supplied learning only; no automatic sensitive-trait inference. */
    fun saveLearning(
        context: Context,
        title: String,
        content: String,
        userExplicitlyApproved: Boolean
    ): Result<String> = runCatching {
        require(userExplicitlyApproved) { "Explicit user approval is required before saving learning memory." }
        require(title.isNotBlank() && title.length <= 160)
        require(content.isNotBlank() && content.length <= 1_000)
        val graph = PersistentKnowledgeGraph(context.applicationContext).load().getOrThrow()
        val id = "learning-" + digest(title.lowercase() + "|" + content).take(32)
        graph.upsert(KnowledgeNode(id, title.trim(), "Learning", content.trim(), System.currentTimeMillis()))
        PersistentKnowledgeGraph(context.applicationContext).save(graph).getOrThrow()
        id
    }

    /** Mirrors a user-marked completed curriculum pack into the encrypted local knowledge graph. */
    fun syncCompletedCurriculumPack(context: Context, packId: String, title: String): Result<String> = runCatching {
        require(`in`.shraddha.ai.brain.TrainingCurriculumInstaller.isBundledPackId(packId)) { "Unknown curriculum pack." }
        require(packId in CurriculumProgressStore(context.applicationContext).snapshot().completedPacks) {
            "The curriculum pack must be marked complete before it is added to long-term learning memory."
        }
        val graph = PersistentKnowledgeGraph(context.applicationContext).load().getOrThrow()
        val id = "curriculum-pack-" + digest(packId).take(28)
        graph.upsert(KnowledgeNode(
            id, title.trim().take(160), "LearningProgress",
            "User-marked completed curriculum pack: $packId", System.currentTimeMillis()
        ))
        PersistentKnowledgeGraph(context.applicationContext).save(graph).getOrThrow()
        id
    }

    /** Keeps one bounded encrypted progress node per Gita chapter rather than 700 separate records. */
    fun syncGitaChapterProgress(context: Context, verseReference: String): Result<String> = runCatching {
        val parts = verseReference.split(".")
        val chapter = parts.getOrNull(0)?.toIntOrNull() ?: error("Invalid Gita verse reference.")
        require(parts.size == 2 && parts.getOrNull(1)?.toIntOrNull() != null && chapter in 1..18)
        val snapshot = CurriculumProgressStore(context.applicationContext).snapshot()
        require(verseReference in snapshot.completedVerses) { "Verse must be marked complete first." }
        val counts = listOf(47, 72, 43, 42, 29, 47, 30, 28, 34, 42, 55, 20, 34, 27, 20, 24, 28, 78)
        val completed = snapshot.completedVerses.filter { it.startsWith("$chapter.") }.sorted()
        val graph = PersistentKnowledgeGraph(context.applicationContext).load().getOrThrow()
        val id = "curriculum-gita-chapter-$chapter"
        graph.upsert(KnowledgeNode(
            id, "भगवद्गीता अध्याय $chapter प्रगति", "LearningProgress",
            "Completed ${completed.size}/${counts[chapter - 1]} verses. References: ${completed.joinToString(", ")}",
            System.currentTimeMillis()
        ))
        PersistentKnowledgeGraph(context.applicationContext).save(graph).getOrThrow()
        id
    }

    fun searchLearning(context: Context, query: String, limit: Int = 8): Result<List<KnowledgeNode>> = runCatching {
        require(query.isNotBlank() && query.length <= 300)
        require(limit in 1..20)
        PersistentKnowledgeGraph(context.applicationContext).load().getOrThrow()
            .search(query).take(limit)
    }

    fun recordVerifiedWorkflowStep(
        prepared: Prepared,
        stepId: String,
        result: String,
        verifier: OutcomeVerifier
    ): WorkflowGateSnapshot =
        prepared.controller.recordResult(requireNotNull(prepared.envelope).requestId, stepId, result, verifier)

    private fun ensureRecovered(journal: EncryptedIndependentBrainStore) {
        if (!recoveryDone.compareAndSet(false, true)) return
        val recovery = journal.recoverAfterProcessRestart()
        if (recovery.isFailure) {
            recoveryDone.set(false)
            throw recovery.exceptionOrNull() ?: IllegalStateException("Independent Brain recovery failed.")
        }
    }

    private fun buildLocalContext(context: Context, goal: String): String {
        val recap = runCatching { PersistentChatMemory.recap(context).orEmpty() }.getOrDefault("")
        val graph = runCatching { PersistentKnowledgeGraph(context).load().getOrThrow() }.getOrNull()
        val hits = graph?.search(goal.take(200)).orEmpty().take(5)
        return buildString {
            if (recap.isNotBlank()) appendLine("USER-ENABLED ENCRYPTED LOCAL CONVERSATION RECAP:").appendLine(recap.take(2_000))
            if (hits.isNotEmpty()) {
                appendLine("USER-CURATED LOCAL KNOWLEDGE:")
                hits.forEach { appendLine("- ${it.label}: ${it.note.take(500)}") }
            }
        }.take(3_500)
    }

    private fun digest(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
