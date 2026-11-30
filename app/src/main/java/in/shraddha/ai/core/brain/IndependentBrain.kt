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
enum class TaskStatus { PLANNED, RUNNING, WAITING_APPROVAL, PAUSED, COMPLETED, FAILED, CANCELLED, NEEDS_REVIEW, NOT_EXECUTED }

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
            containsAny(normalized, "whatsapp", "email", "gmail", "message", "ईमेल", "मेल भेज", "संदेश भेज", "मैसेज भेज", "पाठवा") -> IntentKind.MESSAGE_SEND
            containsAny(normalized, "instagram", "like", "comment", "share", "follow", "पोस्ट करो") -> IntentKind.SOCIAL_ACTION
            containsAny(normalized, "file", "folder", "document", "pdf", "docx", "xlsx", "pptx", "फाइल", "फोल्डर", "दस्तावेज") -> IntentKind.FILE_OPERATION
            containsAny(normalized, "browser", "website", "वेबसाइट", "वेब पेज", "खोलो", "open website", "open github", "open vercel", "visit website") ||
                normalized.contains("https://") -> IntentKind.BROWSER_TASK
            containsAny(normalized, "windows", "pc", "computer", "कंप्यूटर", "लैपटॉप") -> IntentKind.DEVICE_TASK
            containsAny(normalized, "code", "coding", "कूटलेखन", "प्रोग्राम") -> IntentKind.CODE
            containsAny(normalized, "summarize", "summary", "सारांश", "संक्षेप") -> IntentKind.SUMMARIZE
            containsAny(normalized, "research", "search", "खोजो", "जानकारी निकाल", "ढूंढो") -> IntentKind.RESEARCH
            containsAny(normalized, "write", "draft", "लिखो", "बनाओ", "तैयार करो") -> IntentKind.WRITE
            containsAny(normalized, "सीख", "सिखाओ", "learn", "समझाओ", "पढ़ाओ") -> IntentKind.LEARN
            else -> IntentKind.CONVERSATION
        }
        val hasRecipient = containsAny(normalized, " to ", "to=", "to:", "recipient=", " को ", "पर ", "for ") ||
            Regex("[a-z0-9._%+-]+@[a-z0-9.-]+\\.[a-z]{2,}").containsMatchIn(normalized) ||
            Regex("\\+?[1-9][0-9]{7,14}").containsMatchIn(normalized)
        val unclear = raw.isBlank() || (kind == IntentKind.MESSAGE_SEND && !hasRecipient)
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
        data class Spec(val capability: String, val instruction: String, val risk: RiskLevel,
                        val approval: ApprovalPolicy, val outcome: String)

        val specs = when (frame.kind) {
            IntentKind.BROWSER_TASK -> listOf(
                Spec("browser.observe", "लक्षित वेबसाइट खोलें और वर्तमान पेज की स्थिति देखें", RiskLevel.LOW, ApprovalPolicy.AUTO, "पेज और उपलब्ध क्षमताओं का अवलोकन"),
                Spec("browser.resolve_target", "निर्देश से मेल खाने वाले पेज/कंट्रोल को विशिष्ट रूप से पहचानें", RiskLevel.LOW, ApprovalPolicy.AUTO, "अद्वितीय लक्ष्य की पहचान"),
                Spec("browser.act", frame.originalText, RiskLevel.HIGH, ApprovalPolicy.ASK_BEFORE_COMMIT, "अनुमत वेबसाइट कार्रवाई"),
                Spec("browser.verify", "पेज को दोबारा देखकर अपेक्षित बदलाव की पुष्टि करें", RiskLevel.LOW, ApprovalPolicy.AUTO, "स्वतंत्र postcondition प्रमाण")
            )
            IntentKind.MESSAGE_SEND -> listOf(
                Spec("messaging.resolve_recipient", "संपर्क और प्राप्तकर्ता की विशिष्ट पहचान करें", RiskLevel.LOW, ApprovalPolicy.AUTO, "एक स्पष्ट प्राप्तकर्ता"),
                Spec("messaging.compose", "उपयोगकर्ता के मूल संदेश को बिना अर्थ बदले तैयार करें", RiskLevel.LOW, ApprovalPolicy.AUTO, "समीक्षा योग्य संदेश"),
                Spec("messaging.send", "अनुमत चैनल से संदेश भेजें; अनिश्चित परिणाम पर दोबारा न भेजें", RiskLevel.HIGH, ApprovalPolicy.ASK_BEFORE_COMMIT, "संदेश भेजने का परिणाम"),
                Spec("messaging.verify", "भेजे गए संदेश की स्थिति/रसीद स्वतंत्र रूप से जाँचें", RiskLevel.LOW, ApprovalPolicy.AUTO, "सत्यापित sent state")
            )
            IntentKind.FILE_OPERATION -> listOf(
                Spec("files.locate", "लक्षित फाइल या फोल्डर खोजें", RiskLevel.LOW, ApprovalPolicy.AUTO, "सटीक फाइल पहचान"),
                Spec("files.inspect", "फाइल का प्रकार, सामग्री और मौजूदा स्थिति देखें", RiskLevel.LOW, ApprovalPolicy.AUTO, "परिवर्तन से पहले निरीक्षण"),
                Spec("files.manage", frame.originalText, RiskLevel.MEDIUM, ApprovalPolicy.ASK_BEFORE_COMMIT, "अनुमत फाइल परिवर्तन"),
                Spec("files.verify", "परिवर्तित फाइल को दोबारा पढ़कर परिणाम की पुष्टि करें", RiskLevel.LOW, ApprovalPolicy.AUTO, "सत्यापित फाइल स्थिति")
            )
            IntentKind.CODE -> listOf(
                Spec("developer.inspect", "संबंधित repository, branch और मौजूदा implementation पढ़ें", RiskLevel.LOW, ApprovalPolicy.AUTO, "वर्तमान कोड की समझ"),
                Spec("developer.plan", "मौजूदा architecture के अनुरूप बदलाव और dependencies निर्धारित करें", RiskLevel.LOW, ApprovalPolicy.AUTO, "implementation योजना"),
                Spec("developer.edit", frame.originalText, RiskLevel.MEDIUM, ApprovalPolicy.ASK_BEFORE_COMMIT, "कोड बदलाव"),
                Spec("developer.review_diff", "diff का निरीक्षण करें और बदली हुई फाइलों का सार दर्ज करें", RiskLevel.LOW, ApprovalPolicy.AUTO, "reviewable diff")
            )
            IntentKind.DEVICE_TASK -> listOf(
                Spec("device.observe", "डिवाइस, foreground app और उपलब्ध अनुमतियाँ देखें", RiskLevel.LOW, ApprovalPolicy.AUTO, "वर्तमान डिवाइस स्थिति"),
                Spec("device.resolve_target", "लक्षित ऐप और semantic control पहचानें", RiskLevel.LOW, ApprovalPolicy.AUTO, "अद्वितीय UI लक्ष्य"),
                Spec("device.operator", frame.originalText, RiskLevel.HIGH, ApprovalPolicy.ASK_BEFORE_COMMIT, "अनुमत डिवाइस कार्रवाई"),
                Spec("device.verify", "स्क्रीन/ऐप की नई स्थिति देखकर परिणाम जाँचें", RiskLevel.LOW, ApprovalPolicy.AUTO, "स्वतंत्र परिणाम प्रमाण")
            )
            IntentKind.SOCIAL_ACTION -> listOf(
                Spec("social.observe", "लक्षित अकाउंट/पोस्ट और platform constraints देखें", RiskLevel.LOW, ApprovalPolicy.AUTO, "सही सामग्री की पहचान"),
                Spec("social.resolve_target", "निर्दिष्ट पोस्ट/प्रोफाइल की अद्वितीय पहचान करें", RiskLevel.LOW, ApprovalPolicy.AUTO, "सटीक लक्ष्य"),
                Spec("social.action", frame.originalText, RiskLevel.HIGH, ApprovalPolicy.ASK_BEFORE_COMMIT, "अनुमत social action"),
                Spec("social.verify", "लाइक/कमेंट/शेयर/फॉलो की स्थिति स्वतंत्र रूप से जाँचें", RiskLevel.LOW, ApprovalPolicy.AUTO, "सत्यापित platform state")
            )
            IntentKind.RESEARCH -> listOf(
                Spec("web.search", frame.originalText, RiskLevel.LOW, ApprovalPolicy.AUTO, "संबंधित स्रोत"),
                Spec("web.cross_check", "महत्वपूर्ण दावों को स्वतंत्र स्रोतों से मिलाएँ", RiskLevel.LOW, ApprovalPolicy.AUTO, "तथ्य-जाँच"),
                Spec("web.synthesize", "साक्ष्य, अनिश्चितता और निष्कर्ष का सार तैयार करें", RiskLevel.LOW, ApprovalPolicy.AUTO, "स्रोत-आधारित उत्तर")
            )
            IntentKind.SUMMARIZE -> listOf(
                Spec("content.read", frame.originalText, RiskLevel.LOW, ApprovalPolicy.AUTO, "पढ़ी गई सामग्री"),
                Spec("content.summarize", "मुख्य बिंदु, निर्णय और खुले प्रश्न निकालें", RiskLevel.LOW, ApprovalPolicy.AUTO, "सटीक सारांश")
            )
            IntentKind.WRITE -> listOf(
                Spec("content.plan", "उद्देश्य, पाठक और आवश्यक संरचना निकालें", RiskLevel.LOW, ApprovalPolicy.AUTO, "लेखन रूपरेखा"),
                Spec("content.write", frame.originalText, RiskLevel.LOW, ApprovalPolicy.AUTO, "पूरा ड्राफ्ट"),
                Spec("content.review", "स्पष्टता, पूर्णता और निर्देश-अनुपालन सुधारें", RiskLevel.LOW, ApprovalPolicy.AUTO, "समीक्षित ड्राफ्ट")
            )
            IntentKind.REMEMBER -> listOf(
                Spec("memory.validate", "जानकारी की उपयोगिता, संवेदनशीलता और scope जाँचें", RiskLevel.LOW, ApprovalPolicy.AUTO, "Memory नीति निर्णय"),
                Spec("memory.save", frame.originalText, RiskLevel.MEDIUM, ApprovalPolicy.ASK_BEFORE_COMMIT, "सहेजी गई Memory")
            )
            IntentKind.FORGET -> listOf(
                Spec("memory.resolve", "हटाने के अनुरोध का सटीक दायरा पहचानें", RiskLevel.LOW, ApprovalPolicy.AUTO, "सटीक Memory scope"),
                Spec("memory.delete", frame.originalText, RiskLevel.HIGH, ApprovalPolicy.ASK_BEFORE_COMMIT, "अनुमत deletion परिणाम")
            )
            IntentKind.LEARN -> listOf(
                Spec("learning.assess", "सीखने वाले का प्रश्न और स्तर समझें", RiskLevel.LOW, ApprovalPolicy.AUTO, "सीखने का लक्ष्य"),
                Spec("learning.explain", frame.originalText, RiskLevel.LOW, ApprovalPolicy.AUTO, "उदाहरण सहित व्याख्या"),
                Spec("learning.recall", "समझ जाँचने के लिए छोटा अभ्यास दें", RiskLevel.LOW, ApprovalPolicy.AUTO, "सीखने की पुष्टि")
            )
            else -> listOf(Spec("conversation.respond", frame.originalText, RiskLevel.LOW, ApprovalPolicy.AUTO, "उत्तर"))
        }

        var previousId: String? = null
        return specs.mapIndexed { index, spec ->
            val available = capabilities.isAvailable(spec.capability, context)
            val stepId = digest(frame.normalizedText + "|" + spec.capability + "|" + index).take(20)
            val idempotency = digest(context.userId + "|" + frame.normalizedText + "|" + spec.capability + "|" + index)
            val step = TaskStep(
                id = stepId,
                capability = spec.capability,
                instruction = if (available) spec.instruction else
                    "आवश्यक क्षमता '${spec.capability}' उपलब्ध नहीं है; कोई side effect न करें और समर्थित विकल्प समझाएँ।",
                dependsOn = previousId?.let(::setOf).orEmpty(),
                risk = if (available) spec.risk else RiskLevel.LOW,
                approval = if (available) spec.approval else ApprovalPolicy.AUTO,
                expectedOutcome = if (available) spec.outcome else "क्षमता-अंतर का स्पष्ट विवरण; कोई कार्रवाई नहीं",
                idempotencyKey = idempotency
            )
            previousId = stepId
            step
        }
    }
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

        val sideEffectIntent = refined.kind in setOf(
            IntentKind.MESSAGE_SEND, IntentKind.SOCIAL_ACTION, IntentKind.FILE_OPERATION,
            IntentKind.BROWSER_TASK, IntentKind.DEVICE_TASK
        )
        val duplicate = if (sideEffectIntent) {
            plan.steps.firstOrNull()?.let { journal.findByIdempotencyKey(it.idempotencyKey) }
        } else null
        if (duplicate != null && duplicate.status in setOf(TaskStatus.RUNNING, TaskStatus.COMPLETED, TaskStatus.WAITING_APPROVAL, TaskStatus.NEEDS_REVIEW, TaskStatus.FAILED, TaskStatus.CANCELLED)) {
            return BrainDecision(
                plan = duplicate.plan,
                response = "यह अनुरोध पहले से दर्ज है। डुप्लीकेट कार्रवाई रोक दी गई है। वर्तमान स्थिति: ${duplicate.status}.",
                approvalRequired = duplicate.plan.steps.any { it.approval != ApprovalPolicy.AUTO },
                blockedReason = "DUPLICATE_ACTION_BLOCKED"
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
