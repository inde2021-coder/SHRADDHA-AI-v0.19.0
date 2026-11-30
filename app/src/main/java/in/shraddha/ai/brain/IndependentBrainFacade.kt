package `in`.shraddha.ai.brain

import android.content.Context
import `in`.shraddha.ai.future.IndependentBrainAnalysis
import `in`.shraddha.ai.future.IndependentDecision
import `in`.shraddha.ai.future.IndependentReasoningEngine
import `in`.shraddha.ai.future.IndependentReviewStatus
import `in`.shraddha.ai.future.IndependentSelfCorrectionEngine
import `in`.shraddha.ai.future.MainBrain
import `in`.shraddha.ai.future.CouncilPlan
import java.io.File

/**
 * Stable, provider-independent entry point for Shraddha's text and voice adapters.
 *
 * This facade deliberately delegates to the existing deterministic reasoning engine,
 * encrypted local memory retrieval, LiteRT-LM runtime, and self-correction gate. It does
 * not add a cloud fallback and it never converts generated text into executable actions.
 */
object IndependentBrainFacade {
    sealed interface Response {
        val analysis: IndependentBrainAnalysis

        data class Answer(
            override val analysis: IndependentBrainAnalysis,
            val text: String,
            val approvalRequired: Boolean,
            val reviewStatus: IndependentReviewStatus
        ) : Response

        data class Clarification(
            override val analysis: IndependentBrainAnalysis,
            val question: String
        ) : Response

        data class Refusal(
            override val analysis: IndependentBrainAnalysis,
            val explanation: String
        ) : Response

        data class Unavailable(
            override val analysis: IndependentBrainAnalysis,
            val reason: String
        ) : Response
    }

    /**
     * Main local response path. The caller must invoke this off the UI thread.
     * CLARIFY/REFUSE decisions stop before model inference; REQUIRE_APPROVAL can only
     * produce a proposal and is explicitly marked for a separate approval workflow.
     */
    suspend fun respond(
        context: Context,
        goal: String,
        backendPreference: String = "auto"
    ): Response {
        val app = context.applicationContext
        val analysis = try {
            MainBrain.analyzeLocally(app, goal)
        } catch (error: Exception) {
            val safeGoal = goal.take(4_000).ifBlank { " " }
            val fallback = runCatching { IndependentReasoningEngine.analyze(safeGoal) }
                .getOrElse { throw error }
            return Response.Unavailable(fallback, error.message ?: "Independent analysis could not start.")
        }

        when (analysis.decision) {
            IndependentDecision.CLARIFY -> return Response.Clarification(
                analysis,
                analysis.clarification ?: "कृपया अपना निर्देश और स्पष्ट करें।"
            )
            IndependentDecision.REFUSE -> return Response.Refusal(
                analysis,
                "यह अनुरोध स्थानीय सुरक्षा नीति के कारण रोका गया है। संवेदनशील credentials या secrets साझा न करें।"
            )
            IndependentDecision.PLAN, IndependentDecision.REQUIRE_APPROVAL -> Unit
        }

        val model = File(app.filesDir, "offline-models/shraddha.litertlm")
        if (!model.isFile || model.length() < MIN_MODEL_BYTES) {
            return Response.Unavailable(
                analysis,
                "स्थानीय LiteRT-LM मॉडल उपलब्ध नहीं है। Offline AI settings में compatible model import करें। कोई cloud fallback नहीं किया गया।"
            )
        }

        val generated = MainBrain.reasonLocally(app, goal, backendPreference)
        val answer = generated.getOrElse { error ->
            return Response.Unavailable(
                analysis,
                error.message ?: "स्थानीय reasoning engine अभी उत्तर नहीं दे सका। कोई cloud fallback नहीं किया गया।"
            )
        }.trim()
        if (answer.isBlank()) {
            return Response.Unavailable(analysis, "स्थानीय मॉडल ने खाली उत्तर दिया।")
        }

        val review = IndependentSelfCorrectionEngine.review(analysis, answer)
        return Response.Answer(
            analysis = analysis,
            text = answer,
            approvalRequired = analysis.decision == IndependentDecision.REQUIRE_APPROVAL,
            reviewStatus = review.status
        )
    }

    /** Deterministic first-pass analysis for fast text/voice intent and risk checks. */
    fun analyze(goal: String): IndependentBrainAnalysis =
        IndependentReasoningEngine.analyze(goal)

    /** Creates the existing dependency-aware multi-agent proposal; this does not execute it. */
    fun plan(context: Context?, goal: String, workflowId: String): Pair<CouncilPlan, `in`.shraddha.ai.future.ShraddhaIntegrationHub.Session> =
        MainBrain.createCouncilPlan(
            goal = goal,
            workflowId = workflowId,
            context = context?.applicationContext
        )

    private const val MIN_MODEL_BYTES = 10_000_000L
}
