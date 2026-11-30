package in.shraddha.ai.brain

import android.content.Context
import in.shraddha.ai.core.brain.*
import in.shraddha.ai.future.KnowledgeEdge
import in.shraddha.ai.future.KnowledgeGraph
import in.shraddha.ai.future.KnowledgeNode
import in.shraddha.ai.future.PersistentKnowledgeGraph
import java.security.MessageDigest
import java.util.UUID

/**
 * Android composition root for Shraddha's independent brain.
 * Chat and voice use this same entry point; Windows consumes BrainInteropEnvelope.
 */
object AndroidIndependentBrainRuntime {
    data class Prepared(
        val decision: BrainDecision,
        val envelope: BrainInteropEnvelope,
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
        val journal = EncryptedIndependentBrainStore(app)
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
            "learning.recall", "web.search", "web.cross_check", "web.synthesize"
        )
        val brainContext = BrainContext(
            conversationId = conversationId.take(120),
            userId = "local-device",
            locale = locale.take(32),
            recentTurns = emptyList(),
            userFacts = emptyMap(),
            enabledCapabilities = enabled,
            offline = true
        )
        val decision = brain.think(goal, brainContext)
        val plan = requireNotNull(decision.plan) { "Independent Brain did not create a task plan." }
        val controller = IndependentBrainWorkflowController(
            brain = brain,
            journal = journal,
            approvals = journal,
            clock = clock
        )
        val envelope = BrainInteropEnvelope.from(plan, decision.approvalRequired, platform, locale)
        envelope.validate().getOrThrow()
        return Prepared(decision, envelope, controller)
    }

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
        prepared.controller.recordResult(prepared.envelope.requestId, stepId, result, verifier)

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
