package `in`.shraddha.ai.link

/** Correlates authenticated remote results with exactly one outstanding command. */
internal object RemoteActionResultPolicy {

    data class Decision(
        val success: Boolean,
        val result: String,
        val outcome: String,
        val automaticRetry: Boolean
    )

    /**
     * Companion-supplied evidence is authenticated and action-bound, but it is not
     * independent proof from the target application. Until Android has a separate
     * verifier, evidence-required desktop mutations remain review-required.
     */
    fun decide(
        reportedSuccess: Boolean,
        evidenceRequired: Boolean,
        evidenceAccepted: Boolean,
        companionResult: String,
        reportedOutcome: String,
    ): Decision {
        if (!reportedSuccess) {
            return Decision(false, companionResult.take(12_000), reportedOutcome.take(80), false)
        }
        if (evidenceRequired) {
            val detail = if (evidenceAccepted) {
                "Windows companion evidence is action-bound, but Android has no independent target-application verifier. Result remains REVIEW_REQUIRED; do not retry automatically. "
            } else {
                "Windows companion success report has no valid action-bound target evidence. Result remains REVIEW_REQUIRED; do not retry automatically. "
            }
            return Decision(false, detail + companionResult.take(1_000), "REVIEW_REQUIRED", false)
        }
        return Decision(true, companionResult.take(12_000), reportedOutcome.take(80), false)
    }
    fun uncertainTimeout(detail: String = "The command was sent, but no authenticated result arrived before timeout. Inspect the target application before considering any retry."): Decision =
        Decision(false, detail.take(12_000), "UNCERTAIN_TIMEOUT", false)

    fun payloadKindMatches(expectedActionKind: String, payloadActionKind: String): Boolean =
        expectedActionKind.isNotBlank() && expectedActionKind.length <= 32 &&
            expectedActionKind == payloadActionKind

    fun matches(
        expectedPeerId: String,
        expectedActionId: String,
        expectedActionKind: String,
        receivedPeerId: String,
        receivedActionId: String,
        receivedActionKind: String
    ): Boolean {
        if (expectedPeerId.isBlank() || expectedActionKind.isBlank()) return false
        if (!expectedActionId.matches(Regex("[A-Za-z0-9_-]{12,64}"))) return false
        return expectedPeerId == receivedPeerId &&
            expectedActionId == receivedActionId &&
            expectedActionKind == receivedActionKind
    }
}

/**
 * One-shot completion gate for a remote action. Completion and timeout compete
 * under the same monitor, so a result arriving after timeout cannot revive a
 * terminal request or trigger its workflow callbacks.
 */
internal class RemoteActionCompletion<T> {
    val completed = java.util.concurrent.CountDownLatch(1)
    @Volatile var result: T? = null
        private set
    private var terminal = false

    @Synchronized
    fun complete(value: T): Boolean {
        if (terminal) return false
        result = value
        terminal = true
        completed.countDown()
        return true
    }

    @Synchronized
    fun expire(): T? {
        terminal = true
        return result
    }
}
