package in.shraddha.ai.core.brain

import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Independent, provider-neutral reasoning core for Shraddha AI.
 *
 * This module deliberately contains no network/model SDK dependency. Model adapters may
 * enrich a decision, but intent parsing, planning, safety gates, idempotency and task state
 * remain deterministic and owned by Shraddha.
 */
enum class BrainLanguage { HINDI, ENGLISH, MARATHI, SANSKRIT, MIXED, UNKNOWN }
enum class IntentKind {
    CONVERSATION, RESEARCH, WRITE, SUMMARIZE, CODE, BROWSER_TASK, DEVICE_TASK,
    MESSAGE_SEND, SOCIAL_ACTION, FILE_OPERATION, LEARN, REMEMBER, FORGET, UNKNOWN
}
enum class RiskLevel { LOW, MEDIUM, HIGH, CRITICAL }
enum class ApprovalPolicy { AUTO, ASK_BEFORE_EXECUTION, ASK_BEFORE_COMMIT, BLOCK }
enum class TaskStatus { PLANNED, RUNNING, WAITING_APPROVAL, PAUSED, COMPLETED, FAILED, CANCELLED, NEEDS_REVIEW }

data class BrainContext(
    val conversationId: String,
    val userId: String,
    val locale: String = "hi-IN",
    val recentTurns: List<String> = emptyList(),
    val userFacts: Map<String, String> = emptyMap(),
    val enabledCapabilities: Set<String> = emptySet(),
    val offline: Boolean = false
)

data class IntentFrame(
    val kind: IntentKind,
    val language: BrainLanguage,
    val originalText: String,
    val normalizedText: String,
    val entities: Map<String, String> = emptyMap(),
    val confidence: Double,
    val needsClarification: Boolean = false,
    val clarification: String? = null
)

data class TaskStep(
    val id: String,
    val capability: String,
    val instruction: String,
    val dependsOn: Set<String> = emptySet(),
    val risk: RiskLevel = RiskLevel.LOW,
    val approval: ApprovalPolicy = ApprovalPolicy.AUTO,
    val expectedOutcome: String,
    val idempotencyKey: String
)

data class TaskPlan(
    val id: String,
    val conversationId: String,
    val userId: String,
    val sourceText: String,
    val intent: IntentFrame,
    val steps: List<TaskStep>,
    val createdAtEpochMs: Long,
    val planHash: String,
    val requiresClarification: Boolean = false,
    val clarification: String? = null
)

data class StepReceipt(
    val stepId: String,
    val status: TaskStatus,
    val observedOutcome: String? = null,
    val evidence: String? = null,
    val error: String? = null,
    val attempt: Int = 0
)

data class TaskJournalEntry(
    val plan: TaskPlan,
    val status: TaskStatus,
    val receipts: Map<String, StepReceipt>,
    val updatedAtEpochMs: Long,
    val stopRequested: Boolean = false
)

data class BrainDecision(
    val plan: TaskPlan?,
    val response: String?,
    val approvalRequired: Boolean,
    val blockedReason: String? = null
)

interface BrainClock { fun nowEpochMs(): Long }
interface TaskJournal {
    fun get(planId: String): TaskJournalEntry?
    fun findByIdempotencyKey(key: String): TaskJournalEntry?
    fun save(entry: TaskJournalEntry)
}
interface CapabilityRegistry {
    fun isAvailable(capability: String, context: BrainContext): Boolean
}
interface OutcomeVerifier {
    fun verify(step: TaskStep, rawResult: String): Verification
}
data class Verification(val verified: Boolean, val summary: String, val evidence: String? = null)

class InMemoryTaskJournal : TaskJournal {
    private val entries = ConcurrentHashMap<String, TaskJournalEntry>()
    private val idempotency = ConcurrentHashMap<String, String>()

    override fun get(planId: String) = entries[planId]

    override fun findByIdempotencyKey(key: String): TaskJournalEntry? =
        idempotency[key]?.let(entries::get)

    override fun save(entry: TaskJournalEntry) {
        entries[entry.plan.id] = entry
        entry.plan.steps.forEach { idempotency.putIfAbsent(it.idempotencyKey, entry.plan.id) }
    }
}

/** Deterministic baseline reasoning. The interface allows a local model to propose richer plans. */
interface ReasoningProvider {
    fun refine(frame: IntentFrame, context: BrainContext): IntentFrame
}

class IndependentIntentInterpreter : ReasoningProvider {
    private val hindi = Regex("[\\u0900-\\u097F]")
    private val marathiMarkers = listOf("मला", "करा", "पाठवा", "आहे", "माहिती")
    private val sanskritMarkers = listOf("कुरु", "भवति", "अस्ति", "नमः", "श्लोक")
    private val englishMarkers = listOf("please", "send", "open", "search", "create", "summarize", "remember")

    override fun refine(frame: IntentFrame, context: BrainContext): IntentFrame = frame

    fun interpret(input: String, context: BrainContext): IntentFrame {
        val raw = input.trim()
        val normalized = raw.lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
        val language = detectLanguage(raw)
        val kind = when {
            containsAny(normalized, "remember", "याद रख", "ध्यान में रख", "लक्षात ठेव") -> IntentKind.REMEMBER
            containsAny(normalized, "forget", "भूल जाओ", "हटा दो", "विसर") -> IntentKind.FORGET
            containsAny(normalized, "whatsapp", "message", "संदेश भेज", "मैसेज भेज", "पाठवा") -> IntentKind.MESSAGE_SEND
            containsAny(normalized, "instagram", "like", "comment", "share", "follow", "पोस्ट करो") -> IntentKind.SOCIAL_ACTION
            containsAny(normalized, "file", "folder", "document", "फाइल", "फोल्डर", "दस्तावेज") -> IntentKind.FILE_OPERATION
            containsAny(normalized, "browser", "website", "वेबसाइट", "वेब पेज", "खोलो") -> IntentKind.BROWSER_TASK
            containsAny(normalized, "windows", "pc", "computer", "कंप्यूटर", "लैपटॉप") -> IntentKind.DEVICE_TASK
            containsAny(normalized, "code", "coding", "कूटलेखन", "प्रोग्राम") -> IntentKind.CODE
            containsAny(normalized, "summarize", "summary", "सारांश", "संक्षेप") -> IntentKind.SUMMARIZE
            containsAny(normalized, "research", "search", "खोजो", "जानकारी निकाल", "ढूंढो") -> IntentKind.RESEARCH
            containsAny(normalized, "write", "draft", "लिखो", "बनाओ", "तैयार करो") -> IntentKind.WRITE
            containsAny(normalized, "सीख", "सिखाओ", "learn", "समझाओ", "पढ़ाओ") -> IntentKind.LEARN
            else -> IntentKind.CONVERSATION
        }
        val unclear = raw.isBlank() || (kind == IntentKind.MESSAGE_SEND &&
            !containsAny(normalized, " to ", " को ", "पर ", "for "))
        val question = when {
            raw.isBlank() -> "कृपया बताइए कि आप क्या काम करवाना चाहते हैं?"
            unclear -> "किस व्यक्ति या संपर्क को संदेश भेजना है?"
            else -> null
        }
        return IntentFrame(
            kind = kind,
            language = language,
            originalText = raw,
            normalizedText = normalized,
            confidence = if (kind == IntentKind.CONVERSATION) 0.58 else 0.86,
            needsClarification = unclear,
            clarification = question
        )
    }

    private fun detectLanguage(text: String): BrainLanguage {
        if (!hindi.containsMatchIn(text)) return if (englishMarkers.any { text.contains(it, true) }) BrainLanguage.ENGLISH else BrainLanguage.UNKNOWN
        if (marathiMarkers.any(text::contains)) return BrainLanguage.MARATHI
        if (sanskritMarkers.any(text::contains)) return BrainLanguage.SANSKRIT
        return if (text.any(Char::isLetter) && text.any { it.code < 128 }) BrainLanguage.MIXED else BrainLanguage.HINDI
    }

    private fun containsAny(text: String, vararg terms: String) = terms.any { text.contains(it) }
}

class IndependentTaskPlanner(
    private val clock: BrainClock,
    private val capabilities: CapabilityRegistry
) {
    fun plan(frame: IntentFrame, context: BrainContext): TaskPlan {
        val steps = if (frame.needsClarification) emptyList() else buildSteps(frame, context)
        val hash = digest(context.userId + "|" + frame.normalizedText)
        return TaskPlan(
            id = UUID.randomUUID().toString(),
            conversationId = context.conversationId,
            userId = context.userId,
            sourceText = frame.originalText,
            intent = frame,
            steps = steps,
            createdAtEpochMs = clock.nowEpochMs(),
            planHash = hash,
            requiresClarification = frame.needsClarification,
            clarification = frame.clarification
        )
    }

    private fun buildSteps(frame: IntentFrame, context: BrainContext): List<TaskStep> {
        val (capability, risk, approval, expected) = when (frame.kind) {
            IntentKind.RESEARCH -> Quad("web.search", RiskLevel.LOW, ApprovalPolicy.AUTO, "स्रोतों सहित शोध परिणाम")
            IntentKind.SUMMARIZE -> Quad("content.read", RiskLevel.LOW, ApprovalPolicy.AUTO, "सारांश")
            IntentKind.WRITE -> Quad("content.write", RiskLevel.LOW, ApprovalPolicy.AUTO, "तैयार ड्राफ्ट")
            IntentKind.CODE -> Quad("developer.workspace", RiskLevel.MEDIUM, ApprovalPolicy.ASK_BEFORE_COMMIT, "कोड परिवर्तन और diff")
            IntentKind.BROWSER_TASK -> Quad("browser.session", RiskLevel.MEDIUM, ApprovalPolicy.ASK_BEFORE_COMMIT, "वेबसाइट पर सत्यापित परिणाम")
            IntentKind.DEVICE_TASK -> Quad("device.operator", RiskLevel.HIGH, ApprovalPolicy.ASK_BEFORE_COMMIT, "डिवाइस पर सत्यापित परिणाम")
            IntentKind.MESSAGE_SEND -> Quad("messaging.send", RiskLevel.HIGH, ApprovalPolicy.ASK_BEFORE_COMMIT, "भेजे गए संदेश की पुष्टि")
            IntentKind.SOCIAL_ACTION -> Quad("social.action", RiskLevel.HIGH, ApprovalPolicy.ASK_BEFORE_COMMIT, "प्लेटफॉर्म पर सत्यापित कार्रवाई")
            IntentKind.FILE_OPERATION -> Quad("files.manage", RiskLevel.MEDIUM, ApprovalPolicy.ASK_BEFORE_COMMIT, "फाइल परिवर्तन और पुष्टि")
            IntentKind.LEARN -> Quad("learning.session", RiskLevel.LOW, ApprovalPolicy.AUTO, "सीखने का उत्तर")
            IntentKind.REMEMBER -> Quad("memory.save", RiskLevel.MEDIUM, ApprovalPolicy.ASK_BEFORE_COMMIT, "सहेजी गई Memory की पुष्टि")
            IntentKind.FORGET -> Quad("memory.delete", RiskLevel.HIGH, ApprovalPolicy.ASK_BEFORE_COMMIT, "हटाने की पुष्टि")
            else -> Quad("conversation.respond", RiskLevel.LOW, ApprovalPolicy.AUTO, "उत्तर")
        }
        val available = capabilities.isAvailable(capability, context)
        val chosenCapability = if (available) capability else "conversation.explain_capability_gap"
        val id = digest(frame.normalizedText + "|" + capability).take(20)
        val key = digest(context.userId + "|" + frame.normalizedText + "|" + capability)
        return listOf(TaskStep(
            id = id,
            capability = chosenCapability,
            instruction = frame.originalText,
            risk = if (available) risk else RiskLevel.LOW,
            approval = if (available) approval else ApprovalPolicy.AUTO,
            expectedOutcome = if (available) expected else "क्षमता अनुपलब्ध होने का स्पष्ट कारण और समर्थित विकल्प",
            idempotencyKey = key
        ))
    }

    private data class Quad(val capability: String, val risk: RiskLevel, val approval: ApprovalPolicy, val expected: String)
}

class IndependentBrain(
    private val interpreter: IndependentIntentInterpreter,
    private val reasoning: ReasoningProvider,
    private val planner: IndependentTaskPlanner,
    private val journal: TaskJournal,
    private val clock: BrainClock
) {
    fun think(userInput: String, context: BrainContext): BrainDecision {
        val interpreted = interpreter.interpret(userInput, context)
        val refined = reasoning.refine(interpreted, context)
        val plan = planner.plan(refined, context)

        if (plan.requiresClarification) {
            return BrainDecision(plan, plan.clarification, false)
        }

        val duplicate = plan.steps.firstOrNull()?.let { journal.findByIdempotencyKey(it.idempotencyKey) }
        if (duplicate != null && duplicate.status in setOf(TaskStatus.RUNNING, TaskStatus.COMPLETED, TaskStatus.WAITING_APPROVAL)) {
            return BrainDecision(
                plan = duplicate.plan,
                response = "यह अनुरोध पहले से दर्ज है। डुप्लीकेट कार्रवाई रोक दी गई है। वर्तमान स्थिति: ${duplicate.status}.",
                approvalRequired = false
            )
        }

        val approval = plan.steps.any { it.approval != ApprovalPolicy.AUTO }
        val status = if (approval) TaskStatus.WAITING_APPROVAL else TaskStatus.PLANNED
        journal.save(TaskJournalEntry(plan, status, emptyMap(), clock.nowEpochMs()))
        return BrainDecision(plan, null, approval)
    }

    fun recordStepResult(planId: String, stepId: String, rawResult: String, verifier: OutcomeVerifier): TaskJournalEntry {
        val current = requireNotNull(journal.get(planId)) { "Unknown task plan: $planId" }
        require(!current.stopRequested) { "Task was stopped; no further side effects are allowed." }
        val step = current.plan.steps.firstOrNull { it.id == stepId } ?: error("Unknown step: $stepId")
        val verification = verifier.verify(step, rawResult)
        val receipt = StepReceipt(
            stepId = stepId,
            status = if (verification.verified) TaskStatus.COMPLETED else TaskStatus.NEEDS_REVIEW,
            observedOutcome = verification.summary,
            evidence = verification.evidence,
            error = if (verification.verified) null else "Independent verification did not confirm the expected outcome."
        )
        val updatedReceipts = current.receipts + (stepId to receipt)
        val allDone = current.plan.steps.all { updatedReceipts[it.id]?.status == TaskStatus.COMPLETED }
        val next = current.copy(
            status = if (allDone) TaskStatus.COMPLETED else if (verification.verified) TaskStatus.RUNNING else TaskStatus.NEEDS_REVIEW,
            receipts = updatedReceipts,
            updatedAtEpochMs = clock.nowEpochMs()
        )
        journal.save(next)
        return next
    }

    fun stop(planId: String): TaskJournalEntry {
        val current = requireNotNull(journal.get(planId)) { "Unknown task plan: $planId" }
        val stopped = current.copy(status = TaskStatus.CANCELLED, stopRequested = true, updatedAtEpochMs = clock.nowEpochMs())
        journal.save(stopped)
        return stopped
    }

    fun resume(planId: String): TaskJournalEntry {
        val current = requireNotNull(journal.get(planId)) { "Unknown task plan: $planId" }
        require(!current.stopRequested && current.status !in setOf(TaskStatus.CANCELLED, TaskStatus.COMPLETED)) {
            "This task cannot be resumed."
        }
        val resumed = current.copy(status = TaskStatus.PAUSED, updatedAtEpochMs = clock.nowEpochMs())
        journal.save(resumed)
        return resumed
    }
}

private fun digest(value: String): String =
    MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
