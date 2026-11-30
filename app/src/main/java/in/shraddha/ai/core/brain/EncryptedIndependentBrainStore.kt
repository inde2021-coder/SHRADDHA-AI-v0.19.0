package in.shraddha.ai.core.brain

import android.content.Context
import in.shraddha.ai.brain.EncryptedFeatureStore
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * Android persistence adapter for the provider-independent brain.
 * Plans, receipts, idempotency indexes and exact-step approvals are encrypted at rest.
 * Cloud sync is intentionally absent; desktop clients implement the same protocol separately.
 */
class EncryptedIndependentBrainStore(context: Context) : TaskJournal, StepApprovalLedger {
    private val store = EncryptedFeatureStore(context.applicationContext)

    override fun get(planId: String): TaskJournalEntry? = synchronized(GLOBAL_LOCK) {
        runCatching {
            val raw = store.get(planKey(planId)).getOrThrow()
            if (raw.isBlank()) null else decodeEntry(raw)
        }.getOrNull()
    }

    override fun findByIdempotencyKey(key: String): TaskJournalEntry? = synchronized(GLOBAL_LOCK) {
        runCatching {
            val planId = store.get(idempotencyKey(key)).getOrThrow().takeIf { it.isNotBlank() } ?: return@runCatching null
            val raw = store.get(planKey(planId)).getOrThrow()
            if (raw.isBlank()) null else decodeEntry(raw)
        }.getOrNull()
    }

    override fun save(entry: TaskJournalEntry) = synchronized(GLOBAL_LOCK) {
        val plan = entry.plan
        require(plan.id.isNotBlank() && plan.id.length <= 64)
        require(plan.steps.size <= 100)
        val values = linkedMapOf(planKey(plan.id) to encodeEntry(entry))
        plan.steps.forEach { step ->
            require(step.idempotencyKey.isNotBlank())
            values[idempotencyKey(step.idempotencyKey)] = plan.id
        }
        store.putAll(values).getOrThrow()
    }

    /** Fail-closed process recovery: interrupted RUNNING tasks become NEEDS_REVIEW, never replayed. */
    fun recoverAfterProcessRestart(): Result<Int> = synchronized(GLOBAL_LOCK) { runCatching {
        val records = store.getAllWithPrefixes(setOf("ibj_")).getOrThrow()
        val updates = linkedMapOf<String, String>()
        val interruptedPlanIds = mutableListOf<String>()
        records.forEach { (key, raw) ->
            val entry = decodeEntry(raw)
            if (entry.status == TaskStatus.RUNNING) {
                val completedIds = entry.receipts.values.filter { it.status == TaskStatus.COMPLETED }.map { it.stepId }.toSet()
                val approvedIds = readApprovals(entry.plan.id)
                val inFlightStep = entry.plan.steps.firstOrNull { step ->
                    step.id !in entry.receipts &&
                        step.dependsOn.all { it in completedIds } &&
                        (step.approval == ApprovalPolicy.AUTO || step.id in approvedIds)
                } ?: entry.plan.steps.firstOrNull { it.id !in entry.receipts }
                val receipts = if (inFlightStep == null) entry.receipts else entry.receipts + (
                    inFlightStep.id to StepReceipt(
                        inFlightStep.id, TaskStatus.NEEDS_REVIEW,
                        "Process stopped while this step may have been in flight.",
                        null, "External outcome is uncertain; inspect the target before continuation.", 1
                    )
                )
                val recovered = entry.copy(
                    status = TaskStatus.NEEDS_REVIEW,
                    receipts = receipts,
                    updatedAtEpochMs = System.currentTimeMillis()
                )
                updates[key] = encodeEntry(recovered)
                interruptedPlanIds += entry.plan.id
            }
        }
        if (updates.isNotEmpty()) store.putAll(updates).getOrThrow()
        interruptedPlanIds.forEach { id ->
            check(store.remove(approvalKey(id))) { "Could not revoke interrupted workflow approval." }
        }
        interruptedPlanIds.size
    } }

    fun listNeedingReview(): Result<List<TaskJournalEntry>> = synchronized(GLOBAL_LOCK) {
        runCatching {
            store.getAllWithPrefixes(setOf("ibj_")).getOrThrow().values
                .map(::decodeEntry)
                .filter { it.status == TaskStatus.NEEDS_REVIEW }
                .sortedByDescending { it.updatedAtEpochMs }
        }
    }

    override fun isApproved(planId: String, stepId: String): Boolean = synchronized(GLOBAL_LOCK) {
        runCatching { readApprovals(planId).contains(stepId) }.getOrDefault(false)
    }

    override fun approve(planId: String, stepIds: Set<String>) = synchronized(GLOBAL_LOCK) {
        require(stepIds.isNotEmpty() && stepIds.size <= 100)
        val entry = requireNotNull(get(planId)) { "Unknown workflow: $planId" }
        val allowed = entry.plan.steps.filter { it.approval != ApprovalPolicy.BLOCK }.map { it.id }.toSet()
        require(stepIds.all { it in allowed }) { "Approval contains a blocked or unknown step." }
        val merged = readApprovals(planId) + stepIds
        store.put(approvalKey(planId), JSONArray(merged.sorted()).toString()).getOrThrow()
    }

    override fun revokePlan(planId: String) = synchronized(GLOBAL_LOCK) {
        check(store.remove(approvalKey(planId))) { "Could not revoke persisted workflow approvals." }
    }

    private fun readApprovals(planId: String): Set<String> = runCatching {
        val raw = store.get(approvalKey(planId)).getOrThrow()
        val array = JSONArray(raw)
        buildSet { for (i in 0 until array.length()) add(array.getString(i)) }
    }.getOrDefault(emptySet())

    private fun encodeEntry(entry: TaskJournalEntry): String {
        val p = entry.plan
        val intent = p.intent
        val root = JSONObject()
            .put("schema", SCHEMA)
            .put("status", entry.status.name)
            .put("updatedAt", entry.updatedAtEpochMs)
            .put("stopRequested", entry.stopRequested)
            .put("receipts", JSONArray().apply {
                entry.receipts.values.sortedBy { it.stepId }.forEach { r ->
                    put(JSONObject().put("stepId", r.stepId).put("status", r.status.name)
                        .put("observedOutcome", r.observedOutcome).put("evidence", r.evidence)
                        .put("error", r.error).put("attempt", r.attempt))
                }
            })
            .put("plan", JSONObject()
                .put("id", p.id).put("conversationId", p.conversationId).put("userId", p.userId)
                .put("sourceText", p.sourceText).put("createdAt", p.createdAtEpochMs).put("planHash", p.planHash)
                .put("requiresClarification", p.requiresClarification).put("clarification", p.clarification)
                .put("intent", JSONObject().put("kind", intent.kind.name).put("language", intent.language.name)
                    .put("originalText", intent.originalText).put("normalizedText", intent.normalizedText)
                    .put("entities", JSONObject(intent.entities)).put("confidence", intent.confidence)
                    .put("needsClarification", intent.needsClarification).put("clarification", intent.clarification))
                .put("steps", JSONArray().apply {
                    p.steps.forEach { s ->
                        put(JSONObject().put("id", s.id).put("capability", s.capability)
                            .put("instruction", s.instruction).put("dependsOn", JSONArray(s.dependsOn.sorted()))
                            .put("risk", s.risk.name).put("approval", s.approval.name)
                            .put("expectedOutcome", s.expectedOutcome).put("idempotencyKey", s.idempotencyKey))
                    }
                })
            )
        return root.toString().also { require(it.length <= MAX_RECORD_CHARS) { "Workflow record exceeds storage limit." } }
    }

    private fun decodeEntry(raw: String): TaskJournalEntry {
        require(raw.length <= MAX_RECORD_CHARS)
        val root = JSONObject(raw)
        require(root.getInt("schema") == SCHEMA) { "Unsupported independent brain journal schema." }
        val p = root.getJSONObject("plan")
        val i = p.getJSONObject("intent")
        val intent = IntentFrame(
            kind = IntentKind.valueOf(i.getString("kind")),
            language = BrainLanguage.valueOf(i.getString("language")),
            originalText = i.getString("originalText"),
            normalizedText = i.getString("normalizedText"),
            entities = i.getJSONObject("entities").let { o -> buildMap { o.keys().forEach { k -> put(k, o.getString(k)) } } },
            confidence = i.getDouble("confidence"),
            needsClarification = i.getBoolean("needsClarification"),
            clarification = i.optString("clarification").takeIf { it.isNotBlank() && it != "null" }
        )
        val stepsJson = p.getJSONArray("steps")
        require(stepsJson.length() in 1..100)
        val steps = (0 until stepsJson.length()).map { n ->
            val s = stepsJson.getJSONObject(n)
            val deps = s.getJSONArray("dependsOn")
            TaskStep(s.getString("id"), s.getString("capability"), s.getString("instruction"),
                (0 until deps.length()).map { deps.getString(it) }.toSet(),
                RiskLevel.valueOf(s.getString("risk")), ApprovalPolicy.valueOf(s.getString("approval")),
                s.getString("expectedOutcome"), s.getString("idempotencyKey"))
        }
        val plan = TaskPlan(p.getString("id"), p.getString("conversationId"), p.getString("userId"),
            p.getString("sourceText"), intent, steps, p.getLong("createdAt"), p.getString("planHash"),
            p.optBoolean("requiresClarification"), p.optString("clarification").takeIf { it.isNotBlank() && it != "null" })
        val receiptsJson = root.getJSONArray("receipts")
        require(receiptsJson.length() <= steps.size)
        val receipts = (0 until receiptsJson.length()).associate { n ->
            val r = receiptsJson.getJSONObject(n)
            val receipt = StepReceipt(r.getString("stepId"), TaskStatus.valueOf(r.getString("status")),
                r.optString("observedOutcome").takeIf { it.isNotBlank() && it != "null" },
                r.optString("evidence").takeIf { it.isNotBlank() && it != "null" },
                r.optString("error").takeIf { it.isNotBlank() && it != "null" }, r.optInt("attempt"))
            receipt.stepId to receipt
        }
        require(receipts.keys.all { id -> steps.any { it.id == id } })
        return TaskJournalEntry(plan, TaskStatus.valueOf(root.getString("status")), receipts,
            root.getLong("updatedAt"), root.optBoolean("stopRequested"))
    }

    private fun planKey(id: String) = "ibj_" + digest(id)
    private fun approvalKey(id: String) = "iba_" + digest(id)
    private fun idempotencyKey(key: String) = "ibi_" + digest(key)
    private fun digest(value: String) = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    companion object {
        private val GLOBAL_LOCK = Any()
        private const val SCHEMA = 1
        private const val MAX_RECORD_CHARS = 90_000
    }
}
