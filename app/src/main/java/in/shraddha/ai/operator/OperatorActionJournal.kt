package `in`.shraddha.ai.operator

import android.content.Context
import `in`.shraddha.ai.accessibility.ShraddhaAccessibilityService
import `in`.shraddha.ai.brain.EncryptedFeatureStore
import org.json.JSONObject
import java.security.MessageDigest

/**
 * Encrypted write-ahead journal for typed Main Brain Operator steps.
 * It stores no typed input value and never authorizes replay by itself.
 */
data class OperatorActionJournalEntry(
    val workflowId: String,
    val stepId: String,
    val action: String,
    val targetLabel: String = "",
    val packageName: String,
    val beforeFingerprint: String,
    val expectedVisibleText: String,
    val expectedTextAbsentBefore: Boolean,
    val state: String,
    val updatedAt: Long = System.currentTimeMillis()
)

internal object OperatorActionJournalInputPolicy {
    private fun hasUnsafeControl(value: String): Boolean = value.any {
        val type = Character.getType(it.code)
        type == Character.CONTROL.toInt() || type == Character.FORMAT.toInt()
    }

    fun canBeginFromExistingState(state: String?): Boolean =
        state == null || state in setOf("VERIFIED", "RECOVERED_VERIFIED", "MANUALLY_VERIFIED", "MANUALLY_NOT_EXECUTED")

    fun isValid(workflowId: String, stepId: String, step: OperatorStep): Boolean =
        workflowId.isNotBlank() && workflowId.length <= 200 && !hasUnsafeControl(workflowId) &&
            stepId.isNotBlank() && stepId.length <= 128 && !hasUnsafeControl(stepId) &&
            OperatorStepInputPolicy.isValid(step) && step.expectedVisibleText.length <= 160
}

class OperatorActionJournal(context: Context) {
    private fun hasUnsafeControl(value: String): Boolean = value.any {
        val type = Character.getType(it.code)
        type == Character.CONTROL.toInt() || type == Character.FORMAT.toInt()
    }

    private val encrypted = EncryptedFeatureStore(context.applicationContext)

    private fun validEntry(entry: OperatorActionJournalEntry): Boolean {
        fun bounded(value: String, max: Int): Boolean =
            value.isNotBlank() && value.length <= max && !hasUnsafeControl(value)

        return bounded(entry.workflowId, 200) &&
            bounded(entry.stepId, 128) &&
            bounded(entry.action, 48) &&
            entry.action in OperatorActionType.values().map { it.name } &&
            entry.packageName.length in 3..255 &&
            entry.packageName.split('.').let { parts ->
                parts.size >= 2 && parts.all {
                    it.length in 1..63 && it.matches(Regex("[A-Za-z][A-Za-z0-9_]*"))
                }
            } &&
            entry.targetLabel in setOf("", "__manual_review__") &&
            entry.beforeFingerprint.matches(Regex("[a-fA-F0-9]{64}")) &&
            entry.expectedVisibleText.length <= 160 &&
            !hasUnsafeControl(entry.expectedVisibleText) &&
            entry.state in setOf("EXECUTING", "VERIFIED", "FAILED", "RECOVERED_VERIFIED", "MANUALLY_VERIFIED", "MANUALLY_NOT_EXECUTED") &&
            entry.updatedAt > 0L
    }

    private fun journalTargetClass(action: OperatorActionType, label: String): String {
        // A generic click/long-press can trigger an external side effect even when
        // the visible control has an innocuous or localized label. Never auto-recover it.
        if (action == OperatorActionType.CLICK_TEXT || action == OperatorActionType.LONG_CLICK) {
            return "__manual_review__"
        }
        val normalized = label.lowercase(java.util.Locale.ROOT)
        val externalActionWords = listOf(
            "send", "भेज", "सेंड", "पाठवा", "like", "लाइक", "follow", "फॉलो",
            "share", "शेयर", "सामायिक", "forward", "फॉरवर्ड", "comment", "कमेंट",
            "submit", "सबमिट", "publish", "post", "unfollow", "delete", "remove",
            "pay", "transfer", "purchase", "buy", "भुगतान", "पेमेंट", "भरणा",
            "खरेदी", "हटाओ", "हटवा", "मिटाओ", "मिटवा", "जमा करो", "प्रकाशित"
        )
        return if (externalActionWords.any(normalized::contains)) "__manual_review__" else ""
    }

    fun begin(workflowId: String, action: PlannedOperatorAction): Boolean {
        if (!OperatorActionJournalInputPolicy.isValid(workflowId, action.id, action.step)) return false
        val before = ShraddhaAccessibilityService.captureVisibleScreen() ?: return false
        val expected = action.step.expectedVisibleText.trim()
        val absentBefore = expected.isNotBlank() && before.elements.none { element ->
            element.text.contains(expected, true) || element.description.contains(expected, true)
        }
        val existing = getResult(workflowId).getOrElse { return false }
        if (!OperatorActionJournalInputPolicy.canBeginFromExistingState(existing?.state)) return false
        val entry = OperatorActionJournalEntry(
            workflowId = workflowId,
            stepId = action.id,
            action = action.step.action.name,
            targetLabel = journalTargetClass(action.step.action, action.step.target),
            packageName = before.packageName,
            beforeFingerprint = fingerprint(before),
            expectedVisibleText = expected,
            expectedTextAbsentBefore = absentBefore,
            state = "EXECUTING"
        )
        return validEntry(entry) && save(entry)
    }

    /** Marks the action only after OperatorEngine independently verifies the resulting UI. */
    fun finish(workflowId: String, action: PlannedOperatorAction, verified: Boolean): Boolean {
        val existing = getResult(workflowId).getOrNull() ?: return false
        if (existing.stepId != action.id || existing.state != "EXECUTING") return false
        return save(existing.copy(
            state = if (verified) "VERIFIED" else "FAILED",
            updatedAt = System.currentTimeMillis()
        ))
    }

    fun get(workflowId: String): OperatorActionJournalEntry? = getResult(workflowId).getOrNull()

    fun getResult(workflowId: String): Result<OperatorActionJournalEntry?> {
        if (workflowId.isBlank() || workflowId.length > 200 || hasUnsafeControl(workflowId)) {
            return Result.failure(IllegalArgumentException("Invalid workflow identity."))
        }
        return runCatching {
        val raw = encrypted.get(key(workflowId)).getOrThrow()
        if (raw.isBlank()) return@runCatching null
        val json = JSONObject(raw)
        val entry = OperatorActionJournalEntry(
            workflowId = json.getString("workflowId"),
            stepId = json.getString("stepId"),
            action = json.getString("action"),
            targetLabel = json.optString("targetLabel").take(160),
            packageName = json.getString("packageName"),
            beforeFingerprint = json.getString("beforeFingerprint"),
            expectedVisibleText = json.optString("expectedVisibleText"),
            expectedTextAbsentBefore = json.optBoolean("expectedTextAbsentBefore"),
            state = json.getString("state"),
            updatedAt = json.optLong("updatedAt")
        )
        require(entry.workflowId == workflowId && validEntry(entry)) {
            "Operator action journal fields are invalid; saved data was preserved."
        }
        entry
        }
    }

    /**
     * A process-death step is considered complete only with a newly visible, explicit
     * postcondition on the same app and a changed screen. All other cases need human review.
     */
    fun reconcileInterrupted(workflowId: String): Recovery {
        val entry = getResult(workflowId).getOrElse { return Recovery.REVIEW_REQUIRED } ?: return Recovery.NO_JOURNAL
        if (entry.state == "VERIFIED" || entry.state == "RECOVERED_VERIFIED") return Recovery.VERIFIED_COMPLETE
        if (entry.state == "MANUALLY_VERIFIED") return Recovery.MANUALLY_VERIFIED
        if (entry.state !in setOf("EXECUTING", "FAILED")) return Recovery.NOT_INTERRUPTED
        val current = ShraddhaAccessibilityService.captureVisibleScreen()
            ?: return Recovery.REVIEW_REQUIRED
        val decision = assess(
            expectedPackage = entry.packageName,
            beforeFingerprint = entry.beforeFingerprint,
            expectedText = entry.expectedVisibleText,
            expectedTextAbsentBefore = entry.expectedTextAbsentBefore,
            actionTarget = entry.targetLabel,
            currentPackage = current.packageName,
            currentFingerprint = fingerprint(current),
            visibleText = current.elements.flatMap { listOf(it.text, it.description) }
        )
        return if (decision == Recovery.VERIFIED_COMPLETE) {
            if (save(entry.copy(state = "RECOVERED_VERIFIED", updatedAt = System.currentTimeMillis()))) {
                Recovery.VERIFIED_COMPLETE
            } else Recovery.REVIEW_REQUIRED
        } else Recovery.REVIEW_REQUIRED
    }

    /** User-confirmed recovery after they manually inspected the target app. */
    fun markManuallyVerified(workflowId: String): Boolean {
        val entry = getResult(workflowId).getOrNull() ?: return false
        if (entry.state !in setOf("EXECUTING", "FAILED")) return false
        return save(entry.copy(state = "MANUALLY_VERIFIED", updatedAt = System.currentTimeMillis()))
    }

    /** User-confirmed recovery when they inspected the target and the side effect did not occur. */
    fun markManuallyNotExecuted(workflowId: String): Boolean {
        val entry = getResult(workflowId).getOrNull() ?: return false
        if (entry.state !in setOf("EXECUTING", "FAILED", "MANUALLY_NOT_EXECUTED")) return false
        if (entry.state == "MANUALLY_NOT_EXECUTED") return true
        return save(entry.copy(
            state = "MANUALLY_NOT_EXECUTED",
            updatedAt = System.currentTimeMillis()
        ))
    }

    fun clear(workflowId: String): Boolean {
        if (workflowId.isBlank() || workflowId.length > 200 || hasUnsafeControl(workflowId)) return false
        return encrypted.remove(key(workflowId))
    }

    private fun save(entry: OperatorActionJournalEntry): Boolean {
        if (!validEntry(entry)) return false
        val json = JSONObject()
            .put("workflowId", entry.workflowId)
            .put("stepId", entry.stepId)
            .put("action", entry.action)
            .put("targetLabel", entry.targetLabel.take(160))
            .put("packageName", entry.packageName)
            .put("beforeFingerprint", entry.beforeFingerprint)
            .put("expectedVisibleText", entry.expectedVisibleText.take(160))
            .put("expectedTextAbsentBefore", entry.expectedTextAbsentBefore)
            .put("state", entry.state)
            .put("updatedAt", entry.updatedAt)
        return encrypted.put(key(entry.workflowId), json.toString()).isSuccess
    }

    private fun key(workflowId: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(workflowId.toByteArray(Charsets.UTF_8))
            .take(16).joinToString("") { "%02x".format(it) }
        return "operator_action_journal_$digest"
    }

    private fun fingerprint(snapshot: ScreenSnapshot): String {
        val canonical = buildString {
            append(snapshot.packageName).append('|').append(snapshot.activityName)
            snapshot.elements.forEach { element ->
                append('|').append(element.id).append(':').append(element.text).append(':')
                    .append(element.description).append(':').append(element.bounds.flattenToString())
            }
        }
        return MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    enum class Recovery { VERIFIED_COMPLETE, MANUALLY_VERIFIED, REVIEW_REQUIRED, NO_JOURNAL, NOT_INTERRUPTED }

    companion object {
        private fun hasUnsafeControl(value: String): Boolean = value.any {
            val type = Character.getType(it.code)
            type == Character.CONTROL.toInt() || type == Character.FORMAT.toInt()
        }

        internal fun assess(
            expectedPackage: String,
            beforeFingerprint: String,
            expectedText: String,
            expectedTextAbsentBefore: Boolean,
            currentPackage: String,
            actionTarget: String = "",
            currentFingerprint: String,
            visibleText: Collection<String>
        ): Recovery {
            val expected = expectedText.trim()
            val target = actionTarget.trim().lowercase(java.util.Locale.ROOT)
            val externalSideEffect = listOf(
                "send", "भेज", "सेंड", "पाठवा", "like", "लाइक", "follow", "फॉलो",
                "share", "शेयर", "सामायिक", "forward", "फॉरवर्ड", "comment", "कमेंट",
                "submit", "सबमिट", "publish", "post", "unfollow", "follow",
                "delete", "remove", "pay", "transfer", "purchase", "buy",
                "भुगतान", "पेमेंट", "भरणा", "खरेदी", "हटाओ", "हटवा", "मिटाओ", "मिटवा",
                "जमा करो", "प्रकाशित", "__manual_review__"
            ).any { target.contains(it) }
            // Generic visible text cannot prove a social/external side effect after a
            // process death. These actions always require a person to inspect the target
            // app; never auto-resume them from a matching composer, toast or stale item.
            if (externalSideEffect) return Recovery.REVIEW_REQUIRED
            val fingerprintPattern = Regex("[a-fA-F0-9]{64}")
            if (expectedPackage.length !in 3..255 ||
                !expectedPackage.matches(Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")) ||
                expectedPackage.split('.').any { it.length > 63 } ||
                currentPackage != expectedPackage ||
                !fingerprintPattern.matches(beforeFingerprint) ||
                !fingerprintPattern.matches(currentFingerprint) ||
                beforeFingerprint.equals(currentFingerprint, ignoreCase = true) ||
                expected.isBlank() || expected.length > 160 ||
                hasUnsafeControl(expected) || !expectedTextAbsentBefore) {
                return Recovery.REVIEW_REQUIRED
            }
            // Require a complete visible phrase: a short postcondition like "OK"
            // must not be accepted inside unrelated text such as "TOKEN".
            val normalizedExpected = expected.replace(Regex("\\s+"), " ")
            val phrasePattern = Regex(
                "(?<![\\p{L}\\p{N}])" + Regex.escape(normalizedExpected) + "(?![\\p{L}\\p{N}])",
                RegexOption.IGNORE_CASE
            )
            val matched = visibleText.asSequence()
                .filter { it.isNotBlank() && it.length <= 2_000 && !hasUnsafeControl(it) }
                .map { it.replace(Regex("\\s+"), " ").trim() }
                .any { phrasePattern.containsMatchIn(it) }
            return if (matched) Recovery.VERIFIED_COMPLETE else Recovery.REVIEW_REQUIRED
        }

        internal fun fingerprintForTest(snapshot: ScreenSnapshot): String {
            val canonical = buildString {
                append(snapshot.packageName).append('|').append(snapshot.activityName)
                snapshot.elements.forEach { element ->
                    append('|').append(element.id).append(':').append(element.text).append(':')
                        .append(element.description).append(':').append(element.bounds.flattenToString())
                }
            }
            return MessageDigest.getInstance("SHA-256")
                .digest(canonical.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
        }
    }
}
