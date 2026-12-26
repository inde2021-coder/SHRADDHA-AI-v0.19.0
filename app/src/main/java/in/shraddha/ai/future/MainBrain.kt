package `in`.shraddha.ai.future

import java.util.Locale

import `in`.shraddha.ai.operator.OperatorActionType
import `in`.shraddha.ai.operator.PlannedOperatorAction
import com.Lia.assistant.voice.GeminiJsonPolicy
import `in`.shraddha.ai.operator.TaskPlannerOperatorBridge
import `in`.shraddha.ai.operator.OperatorStep
import `in`.shraddha.ai.operator.OperatorActionJournal
import `in`.shraddha.ai.operator.UniversalCommandAdapterRegistry
import `in`.shraddha.ai.operator.AndroidAccessibilityCommandAdapter
import `in`.shraddha.ai.operator.WindowsCompanionCommandAdapter
import `in`.shraddha.ai.operator.security.OperatorSafetyPolicy
import android.content.Context
import org.json.JSONObject
import org.json.JSONArray
import java.util.UUID
import kotlinx.coroutines.CancellationException
import `in`.shraddha.ai.future.ShraddhaIntegrationHub

/**
 * One orchestration boundary for text, voice and future desktop clients.
 * LLM prose is never converted implicitly into device actions: device work must be supplied
 * as typed Operator steps and is executed only through the verified Operator bridge.
 *
 * Pending typed requests are stored with Android Keystore AES-GCM encryption and restored after
 * process restart. A workflow already marked RUNNING is failed closed and never blindly replayed.
 */
class MainBrain(
    maxParallelWorkflows: Int = 1,
    private val executeVerified: (OperatorStep, confirmed: Boolean) -> Boolean,
    private val audit: (event: String, outcome: String, detail: String) -> Unit = { _, _, _ -> },
    context: Context? = null,
    private val isExecutionCancelled: () -> Boolean = { false }
) {
    private val appContext = context?.applicationContext
    private val actionJournal = appContext?.let(::OperatorActionJournal)
    // Universal visible commands have a second, command-level journal in addition to the
    // per-screen action journal. It prevents an identical recent instruction from creating
    // a fresh random workflow and repeating an already-dispatched external side effect.
    private val universalCommandJournals =
        linkedMapOf<String, Pair<`in`.shraddha.ai.operator.CommandExecutionJournal, String>>()
    @Volatile private var cancellationRequested = false
    @Volatile private var activeWorkflowId: String? = null
    private val commandAdapters = UniversalCommandAdapterRegistry().apply {
        register(AndroidAccessibilityCommandAdapter(executeVerified))
        // PC-directed commands must route to the paired Windows UIA adapter.
        // Registering it here makes capability discovery match the planner's
        // WINDOWS_COMPANION route; transport acknowledgement alone is not success.
        register(WindowsCompanionCommandAdapter())
    }
    data class WorkflowRequest(
        val id: String,
        val title: String,
        val actions: List<PlannedOperatorAction>,
        val priority: Int = 3,
        val dependsOn: Set<String> = emptySet()
    )

    companion object {
        /** Shared voice/text planning entry point; the resulting plan is still non-executable. */
        fun createCouncilPlan(
            goal: String,
            workflowId: String,
            title: String = goal.trim().take(120),
            context: Context? = null
        ): Pair<CouncilPlan, ShraddhaIntegrationHub.Session> {
            val council = AgentCouncil.plan(goal)
            val actions = council.roles.mapIndexed { index, role ->
                ShraddhaIntegrationHub.Action(
                    id = role.name.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9_-]"), "_"),
                    title = role.responsibility,
                    dependsOn = if (index == 0) emptySet() else setOf(
                        council.roles[index - 1].name.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9_-]"), "_")
                    ),
                    priority = if (role.name == "Verifier" || role.name == "Critic") 1 else 2,
                    estimatedMinutes = 10
                )
            }
            val session = ShraddhaIntegrationHub(context = context).createPlan(
                workflowId = workflowId,
                title = title.ifBlank { "Shraddha AI Council plan" },
                actions = actions
            )
            return council to session
        }

        /**
         * Voice device/app tools are serialized through the durable scheduler and a write-ahead
         * command journal. Startup converts interrupted RUNNING actions to UNCERTAIN; they are
         * never blindly replayed, and corrupted journal state blocks new tool execution.
         */
        suspend fun executeVoiceTool(context: Context, toolName: String, args: JSONObject): JSONObject {
            if (!toolName.matches(Regex("[A-Za-z0-9_]{1,120}")) ||
                !GeminiJsonPolicy.isBoundedJson(args, 32 * 1024)
            ) {
                return JSONObject().put("status", "blocked")
                    .put("action", "invalid_voice_tool_payload")
                    .put("message", "Voice tool request exceeded the safe identity, structure or size limit.")
            }
            if (!`in`.shraddha.ai.operator.CommandExecutionJournalStartup.isReady()) {
                return JSONObject().put("status", "blocked")
                    .put("action", "command_journal_recovery_required")
                    .put("message", "सुरक्षित command history की recovery पूरी नहीं हुई। कोई device action शुरू नहीं किया गया।")
            }

            val commandJournal = `in`.shraddha.ai.operator.CommandExecutionJournal(context.applicationContext)
            val unresolved = runCatching { commandJournal.hasUnresolvedSideEffects() }.getOrElse {
                return JSONObject().put("status", "blocked")
                    .put("action", "command_journal_unavailable")
                    .put("message", "सुरक्षित command history पढ़ी नहीं जा सकी। कोई नया action शुरू नहीं किया गया।")
            }
            if (unresolved) {
                return JSONObject().put("status", "blocked")
                    .put("action", "previous_action_needs_review")
                    .put("message", "पिछली device/online action की स्थिति अभी पक्की नहीं है। Target app में उसकी जाँच और सुरक्षित reconciliation होने तक कोई नया external action शुरू नहीं होगा।")
            }
            val plan = runCatching {
                commandJournal.createPlan(
                    toolName + ":" + args.toString(),
                    listOf(`in`.shraddha.ai.operator.CommandTaskStep("voice-action", "voice_tool", toolName))
                )
            }.getOrNull() ?: return JSONObject().put("status", "blocked")
                .put("action", "command_journal_unavailable")
                .put("message", "सुरक्षित command record नहीं बन पाया; कोई action execute नहीं किया गया।")
            fun safeFinish(state: `in`.shraddha.ai.operator.CommandStepState, code: String) =
                runCatching { commandJournal.finish(plan.id, "voice-action", state, code) }.getOrNull()

            if (runCatching { commandJournal.markRunning(plan.id, "voice-action") }.getOrNull() == null) {
                return JSONObject().put("status", "blocked")
                    .put("action", "duplicate_or_unresolved_command")
                    .put("message", "यह command पहले से दर्ज है या इसकी पिछली स्थिति unresolved है। दोबारा चलाने से पहले target app में जाँच करें।")
            }

            fun recordResult(result: JSONObject): JSONObject {
                val status = result.optString("status", "unknown").lowercase(Locale.ROOT)
                val actionCode = result.optString("action", status)
                    .takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,80}")) } ?: "tool_result"
                val journalState = `in`.shraddha.ai.operator.VoiceToolActionResultPolicy
                    .journalState(status, toolName, actionCode)
                val state = when (journalState) {
                    "RESULT_RECORDED" -> {
                        if (status in setOf("needs_user_action", "confirmation_required", "needs_clarification", "unsupported", "blocked", "draft")) {
                            `in`.shraddha.ai.operator.CommandStepState.BLOCKED
                        } else {
                            `in`.shraddha.ai.operator.CommandStepState.SUCCEEDED
                        }
                    }
                    else -> `in`.shraddha.ai.operator.CommandStepState.UNCERTAIN
                }
                val saved = safeFinish(state, actionCode)
                if (saved == null) return JSONObject()
                    .put("status", "verification_pending")
                    .put("action", "command_result_not_journaled")
                    .put("message", "Action का result सुरक्षित रूप से दर्ज नहीं हुआ। इसे दोबारा अपने-आप नहीं चलाया जाएगा; target app में जाँच करें।")

                // A generic tool success is only an acknowledgement unless the tool is a
                // read-only capability or supplies an independently verified postcondition.
                // Never tell the user that a message/post/device mutation completed from an API
                // acknowledgement alone.
                if (`in`.shraddha.ai.operator.VoiceToolActionResultPolicy
                        .requiresManualVerification(status, toolName, actionCode)) {
                    return JSONObject(result.toString())
                        .put("status", "verification_pending")
                        .put("action", "independent_verification_required")
                        .put("message", "Tool ने action स्वीकार किया, लेकिन उसका वास्तविक परिणाम स्वतंत्र रूप से verify नहीं हुआ। संबंधित app/device में जाँचें; Shraddha इसे अपने-आप दोबारा नहीं चलाएगी।")
                }
                return result
            }

            // Website Forge creates its own long-running Main Brain scheduler task after
            // validating/opening the Forge UI. Do not occupy a parent slot and then deadlock
            // while the Forge task claims the same single-worker scheduler.
            if (toolName == "build_website") {
                val journal = `in`.shraddha.ai.operator.VoiceToolActionJournal(context.applicationContext)
                val taskId = "voice_" + UUID.randomUUID().toString().replace("-", "")
                if (!journal.begin(taskId, toolName)) {
                    safeFinish(`in`.shraddha.ai.operator.CommandStepState.BLOCKED, "voice_journal_busy")
                    return JSONObject().put("status", "error")
                        .put("action", "voice_action_journal_unavailable")
                        .put("message", "सुरक्षित action journal save नहीं हुई; Website Forge launch नहीं किया गया।")
                }
                val result = runCatching {
                    com.Lia.assistant.action.ActionExecutor.execute(context.applicationContext, toolName, args)
                }.getOrElse { error ->
                    JSONObject().put("status", "error")
                        .put("action", "website_forge_launch_failed")
                        .put("message", safeBackgroundAgentError(error))
                }
                if (!journal.finish(taskId, result)) {
                    safeFinish(`in`.shraddha.ai.operator.CommandStepState.UNCERTAIN, "voice_result_unrecorded")
                    return JSONObject()
                        .put("status", "verification_pending")
                        .put("action", "voice_action_result_not_journaled")
                        .put("message", "Website Forge launch का result सुरक्षित रूप से save नहीं हुआ। दोबारा launch करने से पहले Forge की स्थिति जाँचें।")
                }
                return recordResult(result)
            }

            val scheduler = runCatching { MainBrainSchedulerRuntime.get(context.applicationContext) }
                .getOrElse { error ->
                    safeFinish(`in`.shraddha.ai.operator.CommandStepState.BLOCKED, "scheduler_unavailable")
                    return JSONObject().put("status", "error")
                        .put("action", "scheduler_storage_unavailable")
                        .put("message", "Main Brain encrypted task history could not be opened; no voice action was started. ${safeBackgroundAgentError(error)}")
                }
            val taskId = "voice_" + UUID.randomUUID().toString().replace("-", "")
            val payload = JSONObject().put("kind", "voice_tool").put("tool", toolName).put("args", args).toString()
            val submitted = runCatching {
                scheduler.submitAll(listOf(SharedTaskScheduler.Task(
                    id = taskId,
                    title = "Voice tool: ${toolName.take(100)}",
                    priority = 2,
                    payload = payload
                ))).single()
            }.getOrElse { error ->
                safeFinish(`in`.shraddha.ai.operator.CommandStepState.BLOCKED, "scheduler_submit_failed")
                return JSONObject().put("status", "error")
                    .put("message", error.message ?: "Main Brain could not queue the voice tool.")
            }
            val claim = runCatching { scheduler.claimSpecific(taskId) }.getOrElse { error ->
                safeFinish(`in`.shraddha.ai.operator.CommandStepState.BLOCKED, "scheduler_claim_failed")
                return JSONObject().put("status", "error")
                    .put("action", "scheduler_claim_failed")
                    .put("message", error.localizedMessage ?: "Main Brain could not safely claim the voice action.")
            }
            if (claim == null) {
                runCatching { scheduler.cancel(taskId) }
                safeFinish(`in`.shraddha.ai.operator.CommandStepState.BLOCKED, "scheduler_busy")
                return JSONObject().put("status", "scheduler_busy")
                    .put("message", "Main Brain is executing a higher-priority task. Please retry after it finishes.")
                    .put("task_id", submitted.task.id)
            }
            val journal = `in`.shraddha.ai.operator.VoiceToolActionJournal(context.applicationContext)
            if (!journal.begin(taskId, toolName)) {
                runCatching { scheduler.fail(taskId, "Encrypted voice action journal could not be committed; action was not executed.") }
                safeFinish(`in`.shraddha.ai.operator.CommandStepState.BLOCKED, "voice_journal_busy")
                return JSONObject().put("status", "error")
                    .put("action", "voice_action_journal_unavailable")
                    .put("message", "सुरक्षित action journal save नहीं हुई; कोई action execute नहीं किया गया।")
            }
            return try {
                val result = com.Lia.assistant.action.ActionExecutor.execute(context.applicationContext, toolName, args, withinMainBrainTask = true)
                if (!journal.finish(taskId, result)) {
                    runCatching { scheduler.fail(taskId, "Action result could not be durably journaled; automatic replay is prohibited.") }
                    safeFinish(`in`.shraddha.ai.operator.CommandStepState.UNCERTAIN, "voice_result_unrecorded")
                    JSONObject().put("status", "verification_pending")
                        .put("action", "voice_action_result_not_journaled")
                        .put("message", "Action execute हो सकता है, लेकिन उसका result सुरक्षित रूप से save नहीं हुआ। इसे दोबारा अपने-आप नहीं चलाया जाएगा; target app में जाँच करें।")
                } else {
                    val recorded = recordResult(result)
                    if (recorded.optString("status") == "verification_pending") {
                        runCatching { scheduler.fail(taskId, "Action result could not be durably journaled; review required.") }
                    } else {
                        scheduler.complete(taskId)
                    }
                    recorded
                }
            } catch (cancelled: CancellationException) {
                // Leave the write-ahead record RUNNING. Process-start recovery will mark it UNCERTAIN.
                runCatching { scheduler.fail(taskId, "Voice action interrupted; journal remains for manual review.") }
                throw cancelled
            } catch (error: Exception) {
                val failed = JSONObject().put("status", "error")
                    .put("action", "voice_tool_failed")
                    .put("message", error.localizedMessage ?: "Main Brain tool execution failed.")
                journal.finish(taskId, failed)
                safeFinish(`in`.shraddha.ai.operator.CommandStepState.UNCERTAIN, "execution_interrupted")
                runCatching { scheduler.fail(taskId, "Voice tool may have partially executed; review required.") }
                failed
            }
        }

        /** WorkManager remains the durable execution engine; all app enqueue requests enter here. */
        fun enqueueBackgroundCouncil(
            context: Context,
            goal: String,
            provider: String,
            language: String = "AUTO",
            specialistCount: Int = 3,
            budget: CouncilExecutionBudget = CouncilExecutionBudget()
        ): UUID = BackgroundTaskQueue.enqueueFromMainBrain(
            context.applicationContext, goal, provider, language, specialistCount, budget
        )

        /** Background workers call back through Main Brain rather than selecting providers themselves. */
        suspend fun executeBackgroundCouncil(
            context: Context,
            goal: String,
            language: String,
            provider: String,
            specialistCount: Int = 3,
            shouldContinue: () -> Boolean,
            onProgress: (String, Int, Int) -> Unit,
            onStageCompleted: (String, String, String) -> Unit = { _, _, _ -> },
            onStageFingerprintCompleted: (String, String, String, String) -> Unit = { _, _, _, _ -> },
            resumeStages: Map<String, CouncilSavedStage> = emptyMap(),
            budget: CouncilExecutionBudget = CouncilExecutionBudget(),
            onProviderCall: (String, Int, Int, Long) -> Unit = { _, _, _, _ -> },
            onTokenUsage: (com.Lia.assistant.voice.ProviderTokenUsage) -> Unit = { }
        ): Result<CouncilExecutionReport> =
            AgentCouncil.executeParallelWithConfiguredProviders(
                context = context.applicationContext,
                goal = goal,
                language = language,
                preferredProviders = provider.split(',').map { it.trim().uppercase(Locale.ROOT) }.filter { it.isNotBlank() },
                specialistCount = specialistCount,
                shouldContinue = shouldContinue,
                onProgress = onProgress,
                onStageCompleted = onStageCompleted,
                onStageFingerprintCompleted = onStageFingerprintCompleted,
                resumeStages = resumeStages,
                budget = budget,
                onProviderCall = onProviderCall,
                onTokenUsage = onTokenUsage
            )

        /** Website Forge is a first-class scheduled Main Brain task, not a direct provider bypass. */
        suspend fun forgeWebsite(
            context: Context,
            prompt: String,
            isEdit: Boolean,
            initialHtml: String?,
            buildId: String
        ): Boolean {
            val scheduler = runCatching { MainBrainSchedulerRuntime.get(context.applicationContext) }.getOrElse { return false }
            val taskId = "forge_" + UUID.randomUUID().toString().replace("-", "")
            val payload = JSONObject().put("kind", "website_forge")
                .put("edit", isEdit).put("prompt", prompt.take(6000)).toString()
            runCatching {
                scheduler.submitAll(listOf(SharedTaskScheduler.Task(
                    id = taskId,
                    title = "Website Forge: ${prompt.take(100)}",
                    priority = 3,
                    payload = payload
                )))
            }.getOrElse { return false }
            val claim = runCatching { scheduler.claimSpecific(taskId) }.getOrElse { error ->
                runCatching {
                    scheduler.fail(taskId, "Website Forge could not claim its scheduler slot: ${error.message ?: "unknown scheduler error"}".take(500))
                }
                return false
            }
            if (claim == null) {
                runCatching { scheduler.cancel(taskId) }
                return false
            }
            return try {
                com.Lia.assistant.forge.WebsiteForgeClient.forgeWebsite(
                    context.applicationContext, prompt, isEdit, initialHtml, buildId
                )
                val forgeState = com.Lia.assistant.forge.ForgeController.state.value
                when {
                    forgeState.buildId == buildId && forgeState.phase == com.Lia.assistant.forge.ForgePhase.DONE -> {
                        scheduler.complete(taskId)
                        true
                    }
                    forgeState.buildId != buildId || forgeState.phase == com.Lia.assistant.forge.ForgePhase.CANCELLED -> {
                        runCatching { scheduler.cancel(taskId) }
                        false
                    }
                    else -> {
                        scheduler.fail(taskId, "Website Forge returned without a completed website.")
                        false
                    }
                }
            } catch (cancelled: CancellationException) {
                runCatching { scheduler.cancel(taskId) }
                throw cancelled
            } catch (error: Exception) {
                runCatching { scheduler.fail(taskId, error.message ?: "Website Forge failed") }
                false
            }
        }

        /** Consent-gated form extraction is serialized through the shared Main Brain scheduler. */
        fun extractForm(
            context: Context,
            image: android.graphics.Bitmap,
            formType: String,
            instruction: String = "",
            provider: String = "auto",
            cloudProcessingConsent: Boolean,
            personalDataConsent: Boolean = false
        ): Result<`in`.shraddha.ai.operator.FormExtractionResult> {
            val scheduler = runCatching { MainBrainSchedulerRuntime.get(context.applicationContext) }
                .getOrElse { return Result.failure(it) }
            val taskId = "form_" + UUID.randomUUID().toString().replace("-", "")
            val payload = JSONObject().put("kind", "form_extraction")
                .put("formType", formType).put("provider", provider).toString()
            runCatching {
                scheduler.submitAll(listOf(SharedTaskScheduler.Task(
                    id = taskId,
                    title = "Form extraction: ${formType.take(40)}",
                    priority = 2,
                    payload = payload
                )))
            }.getOrElse { return Result.failure(it) }
            val claim = runCatching { scheduler.claimSpecific(taskId) }.getOrElse { return Result.failure(it) }
            if (claim == null) {
                runCatching { scheduler.cancel(taskId) }
                return Result.failure(IllegalStateException("Main Brain is busy with a higher-priority task."))
            }
            return try {
                val result = `in`.shraddha.ai.operator.FormExtractionClient.extract(
                    context.applicationContext, image, formType, instruction, provider,
                    cloudProcessingConsent, personalDataConsent
                )
                if (result.isSuccess) scheduler.complete(taskId)
                else scheduler.fail(taskId, result.exceptionOrNull()?.message ?: "Form extraction failed")
                result
            } catch (error: Exception) {
                runCatching { scheduler.fail(taskId, error.message ?: "Form extraction failed") }
                Result.failure(error)
            }
        }

        /** Learned app automations use the active voice task slot or claim their own shared slot. */
        fun runLearnedWorkflow(
            context: Context,
            profile: `in`.shraddha.ai.operator.learning.AppTrainingProfile,
            workflowName: String,
            values: Map<String, String>,
            confirmed: Boolean,
            resume: Boolean,
            withinMainBrainTask: Boolean = false,
            onEvent: (`in`.shraddha.ai.operator.OperatorEvent) -> Unit,
            onRunnerReady: ((`in`.shraddha.ai.operator.learning.AdaptiveWorkflowRunner) -> Unit)? = null
        ): Boolean {
            val appContext = context.applicationContext
            if (withinMainBrainTask) {
                return runCatching {
                    val runner = `in`.shraddha.ai.operator.learning.AdaptiveWorkflowRunner(appContext, onEvent)
                    onRunnerReady?.invoke(runner)
                    runner.run(profile, workflowName, values, confirmed, resume)
                }.getOrDefault(false)
            }
            val scheduler = runCatching { MainBrainSchedulerRuntime.get(appContext) }.getOrElse { return false }
            val taskId = "learned_" + UUID.randomUUID().toString().replace("-", "")
            val payload = JSONObject().put("kind", "learned_workflow")
                .put("package", profile.packageName)
                .put("workflow", workflowName.take(120))
                .put("resume", resume).toString()
            runCatching {
                scheduler.submitAll(listOf(SharedTaskScheduler.Task(
                    id = taskId,
                    title = "Learned workflow: ${workflowName.take(100)}",
                    priority = 2,
                    payload = payload
                )))
            }.getOrElse { return false }
            val claim = runCatching { scheduler.claimSpecific(taskId) }.getOrElse { error ->
                runCatching {
                    scheduler.fail(taskId, "Learned workflow could not claim its scheduler slot: ${error.message ?: "unknown scheduler error"}".take(500))
                }
                return false
            }
            if (claim == null) {
                runCatching { scheduler.cancel(taskId) }
                return false
            }
            return try {
                val runner = `in`.shraddha.ai.operator.learning.AdaptiveWorkflowRunner(appContext, onEvent)
                onRunnerReady?.invoke(runner)
                val completed = runner.run(profile, workflowName, values, confirmed, resume)
                if (completed) scheduler.complete(taskId)
                else scheduler.fail(taskId, "Learned workflow paused or failed; resume only from its verified checkpoint.")
                completed
            } catch (cancelled: CancellationException) {
                runCatching { scheduler.cancel(taskId) }
                throw cancelled
            } catch (error: Exception) {
                runCatching { scheduler.fail(taskId, error.message ?: "Learned workflow failed") }
                false
            }
        }
    }

    private val requests = linkedMapOf<String, WorkflowRequest>()
    private val bridges = linkedMapOf<String, TaskPlannerOperatorBridge>()
    private val scheduler = appContext?.let(MainBrainSchedulerRuntime::get)
        ?: SharedTaskScheduler(1)
    init {
        require(maxParallelWorkflows == 1) { "Android UI Operator currently supports one active workflow at a time" }
        scheduler.snapshot().filter { it.state == SharedTaskScheduler.State.PENDING }.forEach { snapshot ->
            decodeRequest(snapshot.task.payload)?.let { requests[it.id] = it }
        }
    }

    /**
     * Entry point for a newly spoken/typed natural-language command after the AI planner
     * has returned a JSON proposal. The proposal is validated against a live screen here,
     * then converted to typed actions and sent through the same journaled Operator bridge.
     * The caller must not send model prose directly to an Accessibility adapter.
     */
    @Synchronized
    fun executeUniversalVisibleCommand(
        userCommand: String,
        plannerJson: String
    ): MainBrainExecutionResult {
        val workflowId = "visible_" + UUID.randomUUID().toString().replace("-", "")
        if (appContext == null || actionJournal == null) {
            return MainBrainExecutionResult.Failed(
                workflowId, "Encrypted action journal is unavailable; no Accessibility action was started.", scheduler.snapshot()
            )
        }
        if (!appContext.getSharedPreferences("universal_command_planner", Context.MODE_PRIVATE)
                .getBoolean("cloud_screen_planning_consent", false)) {
            return MainBrainExecutionResult.Failed(
                workflowId, "Universal screen-planning consent is not active; no AI-generated plan was executed.", scheduler.snapshot()
            )
        }
        if (userCommand.isBlank() || userCommand.length > 3000) {
            return MainBrainExecutionResult.Failed(workflowId, "Natural command is empty or too long.", scheduler.snapshot())
        }
        val requestedPlatform = `in`.shraddha.ai.operator.UniversalVisibleTaskPlanner
            .preferredPlatformForCommand(userCommand)
        val snapshot = if (requestedPlatform == `in`.shraddha.ai.operator.UniversalCommandPlatform.WINDOWS_COMPANION) {
            // A Windows-only plan is validated against its explicit command, not the unrelated
            // phone screen. The paired-PC adapter independently verifies each action's fresh UIA postcondition.
            `in`.shraddha.ai.operator.ScreenSnapshot(
                packageName = "windows.desktop",
                activityName = "WindowsCompanion",
                capturedAt = System.currentTimeMillis(),
                elements = emptyList()
            )
        } else {
            `in`.shraddha.ai.accessibility.ShraddhaAccessibilityService.captureVisibleScreen()
                ?: return MainBrainExecutionResult.Failed(
                    workflowId, "Live Accessibility screen is unavailable; no action was planned.", scheduler.snapshot()
                )
        }
        val boundFollowUp = `in`.shraddha.ai.operator.CommandFollowUpPlanBinder.bind(
            userCommand, plannerJson
        )
        if (boundFollowUp.error != null) {
            return MainBrainExecutionResult.Failed(
                workflowId, boundFollowUp.error, scheduler.snapshot()
            )
        }
        val parsed = `in`.shraddha.ai.operator.UniversalVisibleTaskPlanner.parseAndValidate(
            boundFollowUp.plannerJson, boundFollowUp.validationCommand, snapshot
        )
        if (parsed.error != null || parsed.steps.isEmpty()) {
            audit("universal_command", "plan_rejected",
                "workflow=$workflowId; reason=${parsed.error.orEmpty().take(180)}")
            return MainBrainExecutionResult.Failed(
                workflowId, parsed.error ?: "Planner returned no executable steps.", scheduler.snapshot()
            )
        }
        // Android visible commands use the Macro Protocol as their typed allowlist and
        // approval policy, while retaining Main Brain's durable journals and the existing
        // Operator bridge for dispatch + independent verification. Windows remains on its
        // dedicated PC UIA adapter; mixed-platform plans are rejected rather than rerouted.
        val targetPlatforms = parsed.steps.map { step ->
            step.preferredPlatform ?: `in`.shraddha.ai.operator.UniversalCommandPlatform.ANDROID_ACCESSIBILITY
        }.distinct()
        if (targetPlatforms.size != 1) {
            return MainBrainExecutionResult.Failed(
                workflowId, "एक workflow में Android और Windows actions mix नहीं किए जा सकते। कोई action execute नहीं हुआ.", scheduler.snapshot()
            )
        }
        val macroAllowlistedActions = setOf(
            OperatorActionType.OPEN_APP,
            OperatorActionType.BACK,
            OperatorActionType.SCROLL_FORWARD,
            OperatorActionType.SCROLL_BACKWARD,
            OperatorActionType.CLICK_TEXT,
            OperatorActionType.TYPE_TEXT
        )
        val androidMacroPlan = if (
            targetPlatforms.single() == `in`.shraddha.ai.operator.UniversalCommandPlatform.ANDROID_ACCESSIBILITY &&
            parsed.steps.all { it.action in macroAllowlistedActions }
        ) {
            runCatching {
                MacroProtocolCatalog.createFromUniversalSteps(
                    workflowId,
                    userCommand.trim().take(120),
                    parsed.steps.map { step ->
                        if (step.preferredPlatform == null) step.copy(
                            preferredPlatform = `in`.shraddha.ai.operator.UniversalCommandPlatform.ANDROID_ACCESSIBILITY
                        ) else step
                    }
                )
            }.getOrElse { error ->
                audit("universal_command", "macro_protocol_rejected",
                    "workflow=$workflowId; reason=${error.javaClass.simpleName}")
                return MainBrainExecutionResult.Failed(
                    workflowId, error.message ?: "Macro Protocol validation failed; no action was started.", scheduler.snapshot()
                )
            }
        } else null
        val actions = parsed.steps.mapIndexed { index, visibleStep ->
            val clickTarget = visibleStep.target.trim().lowercase(java.util.Locale.ROOT)
            val isSendButton = clickTarget in setOf("send", "send message", "भेजें", "भेजो", "सेंड") ||
                clickTarget.contains("send") || clickTarget.contains("भेज") || clickTarget.contains("सेंड")
            val isCommentPostButton = clickTarget in setOf("post", "post button", "पोस्ट", "पोस्ट बटन") &&
                listOf("comment", "कमेंट", "टिप्पणी").any { userCommand.contains(it, ignoreCase = true) }
            val expectedMessage = if (visibleStep.action == OperatorActionType.CLICK_TEXT &&
                (isSendButton || isCommentPostButton)) {
                parsed.steps.getOrNull(index - 1)?.takeIf { it.action == OperatorActionType.TYPE_TEXT }?.value.orEmpty()
            } else ""
            val typed = androidMacroPlan?.steps?.get(index)?.command?.copy(
                expectedMessageText = expectedMessage
            ) ?: OperatorStep(
                action = visibleStep.action,
                target = visibleStep.target,
                value = visibleStep.value,
                expectedVisibleText = visibleStep.expectedVisibleText,
                explicitlyAuthorizedByUser = visibleStep.explicitlyAuthorizedByUser,
                preferredPlatform = visibleStep.preferredPlatform,
                requiredContextText = visibleStep.requiredContextText,
                expectedMessageText = expectedMessage
            )
            val safety = OperatorSafetyPolicy.assess(
                typed.action.name, typed.target, typed.value,
                typed.expectedVisibleText, typed.explicitlyAuthorizedByUser, typed.requiredContextText
            )
            val approvalTitle = if (visibleStep.explicitlyAuthorizedByUser) {
                val context = visibleStep.requiredContextText.ifBlank { "target not verified" }
                val message = parsed.steps.getOrNull(index - 1)
                    ?.takeIf { it.action == OperatorActionType.TYPE_TEXT }?.value.orEmpty()
                if (isCommentPostButton) "POST comment on $context: \"${message.take(55)}\""
                else "SEND to $context: \"${message.take(55)}\""
            } else {
                "${typed.action}: ${typed.target.ifBlank { "current screen" }}"
            }
            PlannedOperatorAction(
                id = "visible_step_$index",
                title = approvalTitle.take(120),
                step = typed,
                priority = 2,
                risk = if (androidMacroPlan != null) {
                    if (androidMacroPlan.steps[index].action.risk == Risk.SENSITIVE) Risk.SENSITIVE else Risk.REVERSIBLE
                } else if (safety.risk == OperatorSafetyPolicy.Risk.CONFIRM) Risk.SENSITIVE else Risk.READ_ONLY,
                // Macro Protocol requires a fresh user decision for every Android step,
                // including navigation; sensitive actions remain visibly classified.
                requiresApproval = androidMacroPlan != null || safety.risk == OperatorSafetyPolicy.Risk.CONFIRM
            )
        }
        val commandJournal = `in`.shraddha.ai.operator.CommandExecutionJournal(appContext)
        if (!`in`.shraddha.ai.operator.CommandExecutionJournalStartup.isReady()) {
            return MainBrainExecutionResult.Failed(
                workflowId, "Command journal recovery is not ready; no action was started.", scheduler.snapshot()
            )
        }
        val journalPlan = runCatching {
            if (commandJournal.hasUnresolvedSideEffects()) null
            else commandJournal.createPlanIfNew(
                userCommand,
                actions.map { action ->
                    `in`.shraddha.ai.operator.CommandTaskStep(
                        id = action.id,
                        capability = "u_" + workflowId,
                        action = action.step.action.name
                    )
                }
            )
        }.getOrNull() ?: return MainBrainExecutionResult.Failed(
            workflowId,
            "पिछले command की स्थिति unresolved है या सुरक्षित duplicate-check record नहीं बन पाया। कोई नया action नहीं चलाया गया।",
            scheduler.snapshot()
        )
        // A recent identical command is returned by createPlan rather than replaced.
        // Only an untouched PENDING plan may be newly queued; completed, running or
        // uncertain commands require review and must never be replayed.
        if (journalPlan.steps.any { it.state != `in`.shraddha.ai.operator.CommandStepState.PENDING || it.attempt != 0 }) {
            audit("universal_command", "duplicate_blocked",
                "workflow=" + workflowId + "; journal=" + journalPlan.id + "; steps=" + journalPlan.steps.size)
            return MainBrainExecutionResult.Failed(
                workflowId, "यह निर्देश हाल ही में चल चुका है या इसकी पिछली स्थिति अधूरी है। दोबारा चलाने से पहले परिणाम जाँचें।",
                scheduler.snapshot()
            )
        }
        universalCommandJournals[workflowId] = commandJournal to journalPlan.id
        return try {
            enqueueOperatorWorkflow(
                WorkflowRequest(
                    id = workflowId,
                    title = userCommand.trim().take(120),
                    actions = actions,
                    priority = 2
                )
            )
            audit("universal_command", "validated_and_queued",
                "workflow=$workflowId; steps=${actions.size}; package=${snapshot.packageName.take(100)}")
            startNextWorkflow()
        } catch (error: Exception) {
            universalCommandJournals.remove(workflowId)
            audit("universal_command", "queue_failed",
                "workflow=$workflowId; reason=${error.javaClass.simpleName}")
            MainBrainExecutionResult.Failed(
                workflowId, error.message ?: "Universal command could not be queued.", scheduler.snapshot()
            )
        }
    }

    /** Voice and text adapters use this same typed command boundary. */
    @Synchronized
    fun enqueueOperatorWorkflow(request: WorkflowRequest): SharedTaskScheduler.Snapshot {
        require(request.actions.isNotEmpty() && request.actions.size <= 100) {
            "An Operator workflow must contain 1-100 typed steps"
        }
        require(request.actions.map { it.id }.distinct().size == request.actions.size) {
            "Operator step IDs must be unique"
        }
        request.actions.forEach { action ->
            val decision = OperatorSafetyPolicy.assess(
                action.step.action.name, action.step.target, action.step.value,
                action.step.expectedVisibleText, action.step.explicitlyAuthorizedByUser,
                action.step.requiredContextText
            )
            require(decision.risk != OperatorSafetyPolicy.Risk.BLOCK) { decision.reason }
        }
        val queued = scheduler.submitAll(listOf(
            SharedTaskScheduler.Task(
                id = request.id,
                title = request.title,
                dependsOn = request.dependsOn,
                priority = request.priority,
                payload = encodeRequest(request)
            )
        )).single()
        requests[request.id] = request
        audit("main_brain_queue", "queued", "workflow=${request.id}; steps=${request.actions.size}")
        return queued
    }

    /** Request a cooperative stop without waiting for the synchronized execution loop to finish. */
    fun requestCancellation(): Boolean {
        if (activeWorkflowId == null) return false
        cancellationRequested = true
        audit("main_brain_queue", "cancellation_requested", "workflow=${activeWorkflowId}")
        return true
    }

    /** Claims one dependency-ready workflow and runs it until completion or an approval gate. */
    @Synchronized
    fun startNextWorkflow(): MainBrainExecutionResult {
        check(activeWorkflowId == null) { "A workflow is already active; approve or finish it first" }
        val claimed = scheduler.claimReadyMatching { requests.containsKey(it.task.id) }.firstOrNull()
            ?: return MainBrainExecutionResult.NoReadyWorkflow(scheduler.snapshot())
        val request = requests[claimed.task.id]
        if (request == null) {
            scheduler.fail(claimed.task.id, "Queued workflow request is missing")
            return MainBrainExecutionResult.Failed(claimed.task.id, "Queued workflow request is missing", scheduler.snapshot())
        }
        cancellationRequested = false
        val bridge = TaskPlannerOperatorBridge(
            executeVerified = { step, confirmed ->
                // Windows is opt-in and must be named explicitly; otherwise route to the
                // Android accessibility adapter rather than leaving two adapters ambiguous.
                val routed = if (step.preferredPlatform == null) step.copy(
                    preferredPlatform = `in`.shraddha.ai.operator.UniversalCommandPlatform.ANDROID_ACCESSIBILITY
                ) else step
                commandAdapters.execute(routed, confirmed)
            },
            executeVerifiedCancellable = { step, confirmed, isCancelled ->
                val routed = if (step.preferredPlatform == null) step.copy(
                    preferredPlatform = `in`.shraddha.ai.operator.UniversalCommandPlatform.ANDROID_ACCESSIBILITY
                ) else step
                commandAdapters.execute(routed, confirmed, isCancelled)
            },
            audit = audit,
            shouldCancel = { cancellationRequested || isExecutionCancelled() },
            beforeExecute = { workflowId, action ->
                // Both journals are committed before a side effect: the action journal
                // captures live-screen evidence; the command journal claims this exact
                // step so a repeated natural-language request cannot dispatch it twice.
                val isWindowsAction = action.step.preferredPlatform ==
                    `in`.shraddha.ai.operator.UniversalCommandPlatform.WINDOWS_COMPANION
                // Windows postconditions are collected by the paired PC UIA verifier, not
                // by the phone's unrelated Accessibility snapshot.
                val actionReady = if (isWindowsAction) true
                    else actionJournal?.begin(workflowId, action) ?: (appContext == null)
                val commandRecord = universalCommandJournals[workflowId]
                val commandReady = actionReady && (commandRecord?.let { (journal, planId) ->
                    journal.markRunning(planId, action.id) != null
                } ?: true)
                actionReady && commandReady
            },
            afterExecute = { workflowId, action, verified ->
                val isWindowsAction = action.step.preferredPlatform ==
                    `in`.shraddha.ai.operator.UniversalCommandPlatform.WINDOWS_COMPANION
                // A Windows step is considered journaled only when the PC adapter returned
                // its independently VERIFIED result; the command journal persists that result.
                val actionSaved = if (isWindowsAction) verified
                    else actionJournal?.finish(workflowId, action, verified) ?: (appContext == null)
                val commandRecord = universalCommandJournals[workflowId]
                val commandSaved = commandRecord?.let { (journal, planId) ->
                    journal.finishAfterDispatch(planId, action.id, verified) != null
                } ?: true
                if (verified && actionSaved && commandSaved) {
                    when (action.step.action) {
                        OperatorActionType.SELECT_FILE -> if (action.step.target.isNotBlank()) {
                            `in`.shraddha.ai.operator.CommandFollowUpContextRuntime.remember(
                                `in`.shraddha.ai.operator.CommandReferenceType.FILE,
                                action.step.target,
                                action.step.target
                            )
                        }
                        OperatorActionType.OPEN_APP -> {
                            // Remember an app only after the bridge has verified it became
                            // foreground. A planner label alone is never a selected reference.
                            if (action.step.preferredPlatform != `in`.shraddha.ai.operator.UniversalCommandPlatform.WINDOWS_COMPANION) {
                                val foreground = `in`.shraddha.ai.accessibility.ShraddhaAccessibilityService
                                    .captureVisibleScreen()?.packageName.orEmpty()
                                if (foreground.isNotBlank()) {
                                    `in`.shraddha.ai.operator.CommandFollowUpContextRuntime.remember(
                                        `in`.shraddha.ai.operator.CommandReferenceType.APP,
                                        foreground,
                                        action.step.target
                                    )
                                }
                            }
                        }
                        OperatorActionType.CLICK_TEXT -> {
                            val target = action.step.target.lowercase(java.util.Locale.ROOT)
                            val isSend = listOf("send", "send message", "भेजें", "भेजो", "सेंड").any {
                                target == it || target.contains(it)
                            }
                            val recipient = action.step.requiredContextText.trim()
                            if (isSend && recipient.isNotBlank()) {
                                val packageName = `in`.shraddha.ai.accessibility.ShraddhaAccessibilityService
                                    .captureVisibleScreen()?.packageName.orEmpty()
                                if (packageName.isNotBlank()) {
                                    `in`.shraddha.ai.operator.CommandFollowUpContextRuntime.remember(
                                        `in`.shraddha.ai.operator.CommandReferenceType.CONTACT,
                                        "$packageName:$recipient",
                                        recipient
                                    )
                                }
                            }
                        }
                        else -> Unit
                    }
                }
                actionSaved && commandSaved
            },
            // Real Android adapters: the bridge will fail closed if Accessibility cannot
            // capture a fresh screen or resolve a unique launcher-visible package.
            captureFreshSnapshot = {
                `in`.shraddha.ai.accessibility.ShraddhaAccessibilityService.captureVisibleScreen()
            },
            resolveAppPackage = { label ->
                `in`.shraddha.ai.accessibility.ShraddhaAccessibilityService.resolveLauncherAppPackage(label)
            },
            awaitForegroundPackage = { packageName, timeoutMillis ->
                `in`.shraddha.ai.accessibility.ShraddhaAccessibilityService.awaitPackageForeground(
                    packageName, timeoutMillis
                )
            }
        )
        bridges[request.id] = bridge
        activeWorkflowId = request.id
        return runCatching {
            bridge.createPlan(request.id, request.title, request.actions)
            val session = bridge.start()
            settleIfTerminal(request.id, session.workflow.status)
            MainBrainExecutionResult.Started(request.id, session, scheduler.snapshot())
        }.getOrElse { error ->
            scheduler.fail(request.id, (error.message ?: "Workflow could not start").take(500))
            universalCommandJournals.remove(request.id)
            bridges.remove(request.id)
            activeWorkflowId = null
            audit("main_brain_queue", "failed", "workflow=${request.id}; reason=${error.message.orEmpty().take(160)}")
            MainBrainExecutionResult.Failed(request.id, error.message ?: "Workflow could not start", scheduler.snapshot())
        }
    }

    /** Approval is step-scoped; declining stops this queued workflow without dispatching the step. */
    @Synchronized
    fun approveCurrentStep(accepted: Boolean): MainBrainExecutionResult {
        val id = activeWorkflowId ?: error("No active Main Brain workflow")
        val bridge = bridges[id] ?: error("Active workflow bridge is unavailable")
        return runCatching {
            val session = if (cancellationRequested || isExecutionCancelled()) bridge.cancel() else bridge.approveCurrentStep(accepted)
            if (!accepted || session.workflow.status == WorkflowStatus.CANCELLED) {
                scheduler.cancel(id)
                // Persist cancellation of untouched steps without erasing earlier verified-step history.
                universalCommandJournals.remove(id)?.let { (journal, planId) ->
                    journal.cancelPending(planId)
                }
                bridges.remove(id)
                activeWorkflowId = null
                audit("main_brain_queue", "cancelled_by_user", "workflow=$id")
            } else {
                settleIfTerminal(id, session.workflow.status)
            }
            MainBrainExecutionResult.ApprovalUpdated(id, session, scheduler.snapshot())
        }.getOrElse { error ->
            runCatching { scheduler.fail(id, (error.message ?: "Approval flow failed").take(500)) }
            universalCommandJournals.remove(id)
            bridges.remove(id)
            activeWorkflowId = null
            MainBrainExecutionResult.Failed(id, error.message ?: "Approval flow failed", scheduler.snapshot())
        }
    }

    data class InterruptedWorkflowReview(
        val workflowId: String,
        val title: String,
        val stepId: String,
        val action: String,
        val packageName: String,
        val recovery: OperatorActionJournal.Recovery
    )

    /** Reconcile interrupted Android and Windows actions after process restart; never replays. */
    @Synchronized
    fun reviewInterruptedWorkflows(): List<InterruptedWorkflowReview> {
        val commandJournal = appContext?.let { context ->
            runCatching { `in`.shraddha.ai.operator.CommandExecutionJournal(context) }.getOrNull()
        }
        return scheduler.snapshot()
            .filter { it.state == SharedTaskScheduler.State.FAILED }
            .mapNotNull { snapshot ->
                val request = decodeRequest(snapshot.task.payload)
                val capability = "u_" + snapshot.task.id
                val commandPlanId = commandJournal?.findPlanIdByCapability(capability)
                val commandPlan = commandPlanId?.let { commandJournal.get(it) }
                val unresolvedCommandStep = commandPlan?.steps?.firstOrNull {
                    it.state in setOf(
                        `in`.shraddha.ai.operator.CommandStepState.RUNNING,
                        `in`.shraddha.ai.operator.CommandStepState.UNCERTAIN
                    )
                }
                val windowsAction = unresolvedCommandStep?.let { unresolved ->
                    request?.actions?.firstOrNull { it.id == unresolved.id }
                }?.takeIf {
                    it.step.preferredPlatform ==
                        `in`.shraddha.ai.operator.UniversalCommandPlatform.WINDOWS_COMPANION
                }
                if (windowsAction != null && unresolvedCommandStep != null) {
                    audit("operator_recovery", "windows_manual_review_required",
                        "workflow=" + snapshot.task.id + "; step=" + unresolvedCommandStep.id)
                    return@mapNotNull InterruptedWorkflowReview(
                        snapshot.task.id, snapshot.task.title, unresolvedCommandStep.id,
                        "WINDOWS_" + windowsAction.step.action.name, "windows.desktop",
                        OperatorActionJournal.Recovery.REVIEW_REQUIRED
                    )
                }

                val journal = actionJournal ?: return@mapNotNull null
                val entry = journal.getResult(snapshot.task.id).getOrElse { error ->
                    audit("operator_recovery", "journal_unreadable",
                        "workflow=" + snapshot.task.id + "; reason=" + error.javaClass.simpleName)
                    return@mapNotNull InterruptedWorkflowReview(
                        snapshot.task.id, snapshot.task.title, "unknown",
                        "journal_unreadable", "unknown (encrypted journal unavailable)",
                        OperatorActionJournal.Recovery.REVIEW_REQUIRED
                    )
                } ?: return@mapNotNull null
                if (entry.state == "MANUALLY_NOT_EXECUTED") {
                    return@mapNotNull InterruptedWorkflowReview(
                        snapshot.task.id, snapshot.task.title, entry.stepId,
                        entry.action, entry.packageName, OperatorActionJournal.Recovery.REVIEW_REQUIRED
                    )
                }
                if (entry.state !in setOf("EXECUTING", "FAILED")) return@mapNotNull null
                val recovery = journal.reconcileInterrupted(snapshot.task.id)
                audit("operator_recovery", recovery.name.lowercase(Locale.ROOT),
                    "workflow=" + snapshot.task.id + "; step=" + entry.stepId + "; action=" + entry.action)
                InterruptedWorkflowReview(snapshot.task.id, snapshot.task.title,
                    entry.stepId, entry.action, entry.packageName, recovery)
            }
    }

    /** Enqueue only steps after independently verified or explicitly user-attested completion; never replays. */
    @Synchronized
    fun resumeInterruptedWorkflow(workflowId: String, manuallyVerified: Boolean = false): SharedTaskScheduler.Snapshot? {
        val original = scheduler.get(workflowId) ?: return null
        if (original.state != SharedTaskScheduler.State.FAILED) return null
        val request = decodeRequest(original.task.payload) ?: return null
        val commandJournal = appContext?.let { context ->
            runCatching { `in`.shraddha.ai.operator.CommandExecutionJournal(context) }.getOrNull()
        }
        val commandCapability = "u_" + workflowId
        val commandPlanId = commandJournal?.findPlanIdByCapability(commandCapability)
        val commandPlan = commandPlanId?.let { commandJournal.get(it) }
        val unresolvedCommandStep = commandPlan?.steps?.firstOrNull {
            it.state in setOf(
                `in`.shraddha.ai.operator.CommandStepState.RUNNING,
                `in`.shraddha.ai.operator.CommandStepState.UNCERTAIN
            )
        }
        val windowsAction = unresolvedCommandStep?.let { unresolved ->
            request.actions.firstOrNull { it.id == unresolved.id }
        }?.takeIf {
            it.step.preferredPlatform ==
                `in`.shraddha.ai.operator.UniversalCommandPlatform.WINDOWS_COMPANION
        }

        val completedStepId: String
        val recoveryEvidence: String
        if (windowsAction != null && unresolvedCommandStep != null) {
            // Android screen evidence cannot attest to a Windows desktop action.
            // Require the user to inspect the PC and explicitly confirm before resuming.
            if (!manuallyVerified || commandJournal == null ||
                !`in`.shraddha.ai.operator.CommandExecutionJournalStartup.isReady()) return null
            val reconciled = commandJournal.reconcileForCapability(
                commandCapability,
                unresolvedCommandStep.id,
                `in`.shraddha.ai.operator.CommandStepState.SUCCEEDED,
                "user_manually_verified_pc"
            ) ?: return null
            if (reconciled.state != `in`.shraddha.ai.operator.CommandStepState.SUCCEEDED) return null
            completedStepId = unresolvedCommandStep.id
            recoveryEvidence = "user_manually_verified_pc"
        } else {
            val journal = actionJournal ?: return null
            if (manuallyVerified && !journal.markManuallyVerified(workflowId)) return null
            val recovery = journal.reconcileInterrupted(workflowId)
            if (recovery !in setOf(
                    OperatorActionJournal.Recovery.VERIFIED_COMPLETE,
                    OperatorActionJournal.Recovery.MANUALLY_VERIFIED
                )) return null
            val entry = journal.getResult(workflowId).getOrNull() ?: return null
            if (commandPlanId != null && commandJournal != null) {
                if (!`in`.shraddha.ai.operator.CommandExecutionJournalStartup.isReady()) return null
                val reconciled = commandJournal.reconcileForCapability(
                    commandCapability,
                    entry.stepId,
                    `in`.shraddha.ai.operator.CommandStepState.SUCCEEDED,
                    "operator_screen_journal_verified"
                ) ?: return null
                if (reconciled.state != `in`.shraddha.ai.operator.CommandStepState.SUCCEEDED) return null
            }
            completedStepId = entry.stepId
            recoveryEvidence = "operator_screen_journal_verified"
        }

        val completedIndex = request.actions.indexOfFirst { it.id == completedStepId }
        if (completedIndex < 0) return null
        val remaining = request.actions.drop(completedIndex + 1)
        if (remaining.isEmpty()) {
            val completed = scheduler.completeInterrupted(workflowId, verified = true)
            actionJournal?.clear(workflowId)
            audit("operator_recovery", "workflow_completed_from_journal",
                "workflow=" + workflowId + "; last_step=" + completedStepId +
                    "; evidence=" + recoveryEvidence)
            return completed
        }
        val remainingIds = remaining.map { it.id }.toSet()
        val safeRemaining = remaining.map { action ->
            action.copy(dependsOn = action.dependsOn.intersect(remainingIds))
        }
        val resumed = WorkflowRequest(
            id = "resume_" + UUID.randomUUID().toString().replace("-", ""),
            title = request.title.take(120) + " (resume)",
            actions = safeRemaining,
            priority = request.priority
        )
        if (commandPlanId != null && commandJournal != null) {
            universalCommandJournals[resumed.id] = commandJournal to commandPlanId
        }
        audit("operator_recovery", "resume_enqueued",
            "original=" + workflowId + "; verified_step=" + completedStepId +
                "; remaining=" + safeRemaining.size + "; evidence=" + recoveryEvidence)
        return enqueueOperatorWorkflow(resumed)
    }

    /**
     * Retry an interrupted Android or Windows step only after the user inspected
     * the target and explicitly attested that the previous attempt did not take effect.
     */
    @Synchronized
    fun retryInterruptedWorkflow(
        workflowId: String,
        manuallyConfirmedNotExecuted: Boolean = false
    ): SharedTaskScheduler.Snapshot? {
        if (!manuallyConfirmedNotExecuted ||
            !`in`.shraddha.ai.operator.CommandExecutionJournalStartup.isReady()) return null
        val original = scheduler.get(workflowId) ?: return null
        if (original.state != SharedTaskScheduler.State.FAILED) return null
        val request = decodeRequest(original.task.payload) ?: return null
        val commandJournal = appContext?.let { context ->
            runCatching { `in`.shraddha.ai.operator.CommandExecutionJournal(context) }.getOrNull()
        }
        if (appContext != null && commandJournal == null) return null
        val capability = "u_" + workflowId
        val planIdResult = commandJournal?.let {
            runCatching { it.findPlanIdByCapability(capability) }
        }
        if (planIdResult?.isFailure == true) return null
        val commandPlanId = planIdResult?.getOrNull()
        val commandPlanResult = if (commandPlanId != null && commandJournal != null) {
            runCatching { commandJournal.get(commandPlanId) }
        } else null
        if (commandPlanResult?.isFailure == true) return null
        val commandPlan = commandPlanResult?.getOrNull()
        val unresolved = commandPlan?.steps?.firstOrNull {
            it.state in setOf(
                `in`.shraddha.ai.operator.CommandStepState.RUNNING,
                `in`.shraddha.ai.operator.CommandStepState.UNCERTAIN
            )
        }
        val windowsAction = unresolved?.let { pending ->
            request.actions.firstOrNull { it.id == pending.id }
        }?.takeIf {
            it.step.preferredPlatform ==
                `in`.shraddha.ai.operator.UniversalCommandPlatform.WINDOWS_COMPANION
        }

        val retryStepId: String
        if (windowsAction != null && unresolved != null) {
            if (commandJournal == null || commandPlanId == null) return null
            val reconciled = commandJournal.reconcileForCapability(
                capability,
                unresolved.id,
                `in`.shraddha.ai.operator.CommandStepState.FAILED,
                "user_verified_not_executed_on_pc"
            ) ?: return null
            if (reconciled.state != `in`.shraddha.ai.operator.CommandStepState.FAILED) return null
            retryStepId = unresolved.id
        } else {
            val journal = actionJournal ?: return null
            val entry = journal.getResult(workflowId).getOrNull() ?: return null
            if (entry.state !in setOf("EXECUTING", "FAILED", "MANUALLY_NOT_EXECUTED")) return null
            val action = request.actions.firstOrNull { it.id == entry.stepId } ?: return null
            if (action.step.preferredPlatform ==
                `in`.shraddha.ai.operator.UniversalCommandPlatform.WINDOWS_COMPANION) return null
            if (commandPlanId != null && commandJournal != null) {
                val commandStep = commandPlan?.steps?.firstOrNull { it.id == entry.stepId } ?: return null
                when (commandStep.state) {
                    `in`.shraddha.ai.operator.CommandStepState.RUNNING,
                    `in`.shraddha.ai.operator.CommandStepState.UNCERTAIN -> {
                        val reconciled = commandJournal.reconcileForCapability(
                            capability,
                            entry.stepId,
                            `in`.shraddha.ai.operator.CommandStepState.FAILED,
                            "user_verified_not_executed_on_android"
                        ) ?: return null
                        if (reconciled.state != `in`.shraddha.ai.operator.CommandStepState.FAILED) return null
                    }
                    `in`.shraddha.ai.operator.CommandStepState.FAILED,
                    `in`.shraddha.ai.operator.CommandStepState.PENDING -> Unit
                    else -> return null
                }
            }
            if (!journal.markManuallyNotExecuted(workflowId)) return null
            retryStepId = entry.stepId
        }

        val retryIndex = request.actions.indexOfFirst { it.id == retryStepId }
        if (retryIndex < 0) return null
        val retrySteps = request.actions.drop(retryIndex)
        val retryIds = retrySteps.map { it.id }.toSet()
        val safeRetrySteps = retrySteps.map { step ->
            step.copy(dependsOn = step.dependsOn.intersect(retryIds))
        }
        val resumed = WorkflowRequest(
            id = "retry_" + UUID.randomUUID().toString().replace("-", ""),
            title = request.title.take(110) + " (verified retry)",
            actions = safeRetrySteps,
            priority = request.priority
        )
        if (commandPlanId != null && commandJournal != null) {
            universalCommandJournals[resumed.id] = commandJournal to commandPlanId
        }
        val queued = runCatching { enqueueOperatorWorkflow(resumed) }.getOrNull()
        if (queued == null) {
            universalCommandJournals.remove(resumed.id)
            return null
        }
        if (windowsAction == null) actionJournal?.clear(workflowId)
        audit("operator_recovery", "manual_retry_authorized",
            "original=" + workflowId + "; step=" + retryStepId +
                "; platform=" + (if (windowsAction != null) "windows" else "android") +
                "; remaining=" + safeRetrySteps.size)
        return queued
    }

    @Synchronized
    fun queueSnapshot(): List<SharedTaskScheduler.Snapshot> = scheduler.snapshot()

    @Synchronized
    fun activeWorkflowId(): String? = activeWorkflowId

    /** Council is reasoning only; it never silently turns generated prose into device actions. */
    fun reasonWithCouncil(
        goal: String,
        language: String = "AUTO",
        provider: String,
        executor: (CouncilRole, String, String) -> String,
        shouldContinue: () -> Boolean = { true },
        onProgress: (String, Int, Int) -> Unit = { _, _, _ -> }
    ): Result<CouncilExecutionReport> =
        AgentCouncil.execute(goal, language, provider, executor, onProgress, shouldContinue)

    private fun encodeRequest(request: WorkflowRequest): String {
        val dependencies = JSONArray().apply { request.dependsOn.sorted().forEach { put(it) } }
        val actions = JSONArray().apply {
            request.actions.forEach { action ->
                val stepJson = JSONObject()
                    .put("action", action.step.action.name)
                    .put("target", action.step.target)
                    .put("value", action.step.value)
                    .put("expectedVisibleText", action.step.expectedVisibleText)
                    .put("requiresConfirmation", action.step.requiresConfirmation)
                    .put("explicitlyAuthorizedByUser", action.step.explicitlyAuthorizedByUser)
                    .put("requiredContextText", action.step.requiredContextText.take(160))
                    .put("expectedMessageText", action.step.expectedMessageText.take(2000))
                    .put("preferredPlatform", action.step.preferredPlatform?.name.orEmpty())
                val actionJson = JSONObject()
                    .put("id", action.id)
                    .put("title", action.title)
                    .put("priority", action.priority)
                    .put("estimatedMinutes", action.estimatedMinutes)
                    .put("risk", action.risk.name)
                    .put("requiresApproval", action.requiresApproval)
                    .put("dependsOn", JSONArray().apply { action.dependsOn.sorted().forEach { put(it) } })
                    .put("step", stepJson)
                put(actionJson)
            }
        }
        return JSONObject().put("id", request.id).put("title", request.title)
            .put("priority", request.priority).put("dependsOn", dependencies)
            .put("actions", actions).toString()
    }

    private fun decodeRequest(payload: String): WorkflowRequest? = runCatching {
        val json = JSONObject(payload)
        val dependencies = json.getJSONArray("dependsOn")
        val actions = json.getJSONArray("actions")
        val decoded = (0 until actions.length()).map { index ->
            val item = actions.getJSONObject(index)
            val step = item.getJSONObject("step")
            val actionDependencies = item.getJSONArray("dependsOn")
            PlannedOperatorAction(
                id = item.getString("id"),
                title = item.getString("title"),
                step = `in`.shraddha.ai.operator.OperatorStep(
                    action = `in`.shraddha.ai.operator.OperatorActionType.valueOf(step.getString("action")),
                    target = step.optString("target"),
                    value = step.optString("value"),
                    expectedVisibleText = step.optString("expectedVisibleText"),
                    requiresConfirmation = step.optBoolean("requiresConfirmation"),
                    explicitlyAuthorizedByUser = step.optBoolean("explicitlyAuthorizedByUser"),
                    requiredContextText = step.optString("requiredContextText").take(160),
                    expectedMessageText = step.optString("expectedMessageText").take(2000),
                    preferredPlatform = step.optString("preferredPlatform").takeIf { it.isNotBlank() }
                        ?.let { `in`.shraddha.ai.operator.UniversalCommandPlatform.valueOf(it) }
                ),
                dependsOn = (0 until actionDependencies.length()).map { actionDependencies.getString(it) }.toSet(),
                priority = item.optInt("priority", 3),
                estimatedMinutes = item.optInt("estimatedMinutes", 1),
                risk = Risk.valueOf(item.optString("risk", Risk.READ_ONLY.name)),
                requiresApproval = item.optBoolean("requiresApproval")
            )
        }
        WorkflowRequest(
            id = json.getString("id"),
            title = json.getString("title"),
            actions = decoded,
            priority = json.optInt("priority", 3),
            dependsOn = (0 until dependencies.length()).map { dependencies.getString(it) }.toSet()
        )
    }.getOrNull()

    private fun settleIfTerminal(id: String, status: WorkflowStatus) {
        when (status) {
            WorkflowStatus.COMPLETED -> {
                scheduler.complete(id)
                actionJournal?.clear(id)
                universalCommandJournals.remove(id)
                bridges.remove(id)
                activeWorkflowId = null
                audit("main_brain_queue", "completed", "workflow=$id")
            }
            WorkflowStatus.FAILED, WorkflowStatus.CANCELLED -> {
                if (status == WorkflowStatus.CANCELLED) scheduler.cancel(id)
                else scheduler.fail(id, "Operator workflow ended with $status")
                // A user stop must persist untouched future steps as skipped. Keep any
                // already completed or uncertain step unchanged so retry protection remains.
                if (status == WorkflowStatus.CANCELLED || isExecutionCancelled()) {
                    universalCommandJournals[id]?.let { (journal, planId) ->
                        journal.cancelPending(planId)
                    }
                }
                universalCommandJournals.remove(id)
                bridges.remove(id)
                activeWorkflowId = null
                cancellationRequested = false
                audit("main_brain_queue", if (status == WorkflowStatus.CANCELLED) "cancelled" else "failed", "workflow=$id; status=$status")
            }
            else -> Unit
        }
    }
}

sealed class MainBrainExecutionResult {
    data class Started(
        val workflowId: String,
        val session: ShraddhaIntegrationHub.Session,
        val queue: List<SharedTaskScheduler.Snapshot>
    ) : MainBrainExecutionResult()

    data class ApprovalUpdated(
        val workflowId: String,
        val session: ShraddhaIntegrationHub.Session,
        val queue: List<SharedTaskScheduler.Snapshot>
    ) : MainBrainExecutionResult()

    data class NoReadyWorkflow(val queue: List<SharedTaskScheduler.Snapshot>) : MainBrainExecutionResult()
    data class Failed(val workflowId: String, val reason: String, val queue: List<SharedTaskScheduler.Snapshot>) : MainBrainExecutionResult()
}
