package `in`.shraddha.ai.future

enum class IndependentReviewStatus { CLEAR, NEEDS_REVISION, BLOCKED }

data class IndependentQualityReview(
    val status: IndependentReviewStatus,
    val issues: List<String>,
    val correctionInstruction: String
)

/**
 * Local post-generation quality gate. It does not claim semantic proof or run application tests.
 * It catches explicit contradictions with user constraints and unsupported side-effect claims,
 * then gives the specialist stage a concrete correction instruction.
 */
object IndependentSelfCorrectionEngine {
    private val testSuccessClaim = Regex("(?i)\\b(?:(?:unit |instrumentation )?tests?|checks?|ci|build|apk|aab)\\s+(?:passed|pass|succeeded|successful|green|built|generated)\\b|\\btested successfully\\b|टेस्ट पास|सभी टेस्ट पास")
    private val sideEffectClaim = Regex("(?i)\\b(message sent|email sent|sms sent|whatsapp sent|payment completed|money transferred|deleted successfully|published successfully|deployed successfully|uploaded successfully|submitted successfully|booking confirmed|order placed|call connected|screen shared|file saved|document saved|action completed)\\b|संदेश भेज दिया|भुगतान हो गया|डिलीट कर दिया|प्रकाशित कर दिया|बुकिंग पक्की|फाइल सेव हो गई")
    private val uncertainty = Regex("(?i)\\b(not tested|not verified|unverified|could not verify|pending|uncertain|needs approval)\\b|टेस्ट नहीं|सत्यापित नहीं|अनिश्चित|अनुमति बाकी")

    fun review(
        analysis: IndependentBrainAnalysis,
        answer: String,
        hasFreshExternalEvidence: Boolean = false,
        hasFreshTestEvidence: Boolean = false
    ): IndependentQualityReview {
        val issues = mutableListOf<String>()
        if (answer.isBlank()) issues += "The generated answer is empty."
        if (analysis.normalizedGoal.length > 80 && answer.length < 80) {
            issues += "The generated answer may be too short to satisfy the requested deliverable."
        }
        val testingWasDeferred = analysis.constraints.any { it.contains("Testing is deferred") }
        if (testSuccessClaim.containsMatchIn(answer) && (testingWasDeferred || !hasFreshTestEvidence)) {
            issues += if (testingWasDeferred) {
                "The answer claims tests/builds passed even though the user explicitly deferred testing."
            } else {
                "The answer claims tests/builds passed without fresh test-run evidence."
            }
        }
        val consequentialIntent = analysis.intent in setOf(
            IndependentIntent.FINANCE,
            IndependentIntent.DESTRUCTIVE_CHANGE,
            IndependentIntent.COMMUNICATION,
            IndependentIntent.DEVICE_CONTROL,
            IndependentIntent.BROWSER,
            IndependentIntent.FILES
        )
        if ((analysis.decision == IndependentDecision.REQUIRE_APPROVAL ||
                analysis.risk.ordinal >= IndependentRisk.HIGH.ordinal || consequentialIntent) &&
            sideEffectClaim.containsMatchIn(answer) && !hasFreshExternalEvidence) {
            issues += "The answer claims a consequential external action without fresh target-side evidence."
        }
        if (analysis.decision == IndependentDecision.CLARIFY && analysis.clarification != null) {
            issues += "The request requires clarification before a valid plan can be produced."
        }
        if (analysis.decision == IndependentDecision.REFUSE) {
            issues += "The local safety analysis refused this request; a generated answer must not override that decision."
        }
        val status = when {
            analysis.decision == IndependentDecision.REFUSE -> IndependentReviewStatus.BLOCKED
            issues.isNotEmpty() -> IndependentReviewStatus.NEEDS_REVISION
            else -> IndependentReviewStatus.CLEAR
        }
        val instruction = when (status) {
            IndependentReviewStatus.CLEAR -> "No deterministic contradiction was detected. This is not proof of factual correctness."
            IndependentReviewStatus.BLOCKED -> "Stop. Preserve the local safety refusal and explain the permitted boundary."
            IndependentReviewStatus.NEEDS_REVISION ->
                "Revise the answer to resolve every issue: " + issues.joinToString(" | ") +
                    ". Require fresh external evidence (target-side evidence) for consequential actions. Do not invent evidence or claim actions/tests that were not performed."
        }
        return IndependentQualityReview(status, issues, instruction)
    }
}
