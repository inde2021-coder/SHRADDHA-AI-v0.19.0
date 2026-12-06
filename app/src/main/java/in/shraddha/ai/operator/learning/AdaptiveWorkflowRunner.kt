package `in`.shraddha.ai.operator.learning

import java.util.concurrent.atomic.AtomicBoolean

import `in`.shraddha.ai.accessibility.ShraddhaAccessibilityService
import `in`.shraddha.ai.operator.OperatorEvent
import `in`.shraddha.ai.operator.OperatorTaskState
import `in`.shraddha.ai.operator.ScreenSnapshot
import `in`.shraddha.ai.operator.ScreenResultVerifier
import `in`.shraddha.ai.operator.security.OperatorSafetyPolicy
import `in`.shraddha.ai.operator.files.DeviceFileLocator
import `in`.shraddha.ai.future.LocalAuditTrail

/** Re-resolves every semantic target on every screen; never replays stale coordinates. */
class AdaptiveWorkflowRunner(private val context: android.content.Context, private val emit: (OperatorEvent) -> Unit) {
    @Volatile private var stopped = false
    // Prevent double taps, voice/UI races and duplicate callers from running the
    // same learned workflow concurrently against the same foreground app.
    private val running = AtomicBoolean(false)
    private val audit = LocalAuditTrail(context.applicationContext)
    private val checkpoints = WorkflowCheckpointStore(context.applicationContext)
    @Volatile private var activePackage: String? = null
    @Volatile private var activeWorkflow: String? = null
    @Volatile private var activeIndex: Int = 0
    @Volatile private var completing: Boolean = false

    fun stop() {
        stopped = true
        val pkg = activePackage
        val workflow = activeWorkflow
        if (pkg == null || workflow == null) {
            val event = when {
                completing -> OperatorEvent(
                    OperatorTaskState.OBSERVING,
                    "सभी चरण verify हो चुके हैं; workflow completion सुरक्षित रूप से finalize हो रहा है।"
                )
                running.get() -> OperatorEvent(
                    OperatorTaskState.OBSERVING,
                    "Stop अनुरोध मिल गया। Workflow अभी तैयारी में है; कोई UI action शुरू नहीं होगा और पहला PAUSED checkpoint सुरक्षित किया जाएगा।"
                )
                else -> OperatorEvent(OperatorTaskState.CANCELLED, "ऑपरेटर रोक दिया गया।")
            }
            emit(event)
            return
        }
        val saved = checkpoints.getResult(pkg, workflow).getOrElse {
            emit(OperatorEvent(OperatorTaskState.FAILED,
                "Stop अनुरोध मिल गया, लेकिन encrypted checkpoint पढ़ा नहीं जा सका। कोई नया action शुरू नहीं होगा; saved data सुरक्षित रखा गया है।"))
            return
        } ?: run {
            if (running.get()) {
                // A missing checkpoint is expected both before the first checkpoint and
                // during final cleanup after every step was verified. Distinguish those
                // phases so Stop never reports a false failure at either safe boundary.
                val message = if (completing) {
                    "सभी चरण verify हो चुके हैं; workflow का completion record सुरक्षित किया जा रहा है।"
                } else {
                    "Stop अनुरोध मिल गया। पहला सुरक्षित checkpoint अभी बन रहा है; कोई UI action शुरू नहीं होगा और runner PAUSED checkpoint save करेगा।"
                }
                emit(OperatorEvent(OperatorTaskState.OBSERVING, message))
            } else {
                emit(OperatorEvent(OperatorTaskState.FAILED,
                    "Stop अनुरोध मिल गया, लेकिन resumable checkpoint उपलब्ध नहीं है। कोई नया action शुरू नहीं होगा।"))
            }
            return
        }
        when (WorkflowStopPolicy.decide(saved.state)) {
            WorkflowStopPolicy.Decision.SAVE_PAUSED -> {
                if (!checkpoints.save(saved.copy(state = "PAUSED"))) {
                    emit(OperatorEvent(OperatorTaskState.FAILED,
                        "काम रोकने का checkpoint सुरक्षित नहीं हो सका। कोई अगला action शुरू नहीं होगा।"))
                    return
                }
                emit(OperatorEvent(OperatorTaskState.CANCELLED,
                    "काम सुरक्षित step boundary पर pause कर दिया गया है।"))
            }
            WorkflowStopPolicy.Decision.WAIT_FOR_VERIFICATION -> emit(OperatorEvent(OperatorTaskState.OBSERVING,
                "वर्तमान UI action बीच में नहीं काटा जाएगा। उसका परिणाम verify करके ही task सुरक्षित pause होगा; कोई अगला action शुरू नहीं होगा।"))
            WorkflowStopPolicy.Decision.KEEP_EXISTING -> emit(OperatorEvent(OperatorTaskState.CANCELLED,
                "काम रोक दिया गया। मौजूदा checkpoint state '" + saved.state + "' बदली नहीं गई है।"))
            WorkflowStopPolicy.Decision.NO_CHECKPOINT -> emit(OperatorEvent(OperatorTaskState.FAILED,
                "Stop के समय सुरक्षित checkpoint उपलब्ध नहीं था।"))
        }
    }

    fun resumableCheckpoint(profile: AppTrainingProfile, workflowName: String): WorkflowCheckpoint? =
        resumableCheckpointResult(profile, workflowName).getOrNull()

    /** Preserves the distinction between no checkpoint and unreadable/corrupt encrypted state. */
    fun resumableCheckpointResult(profile: AppTrainingProfile, workflowName: String): Result<WorkflowCheckpoint?> = runCatching {
        val steps = profile.workflows[workflowName] ?: return@runCatching null
        val saved = checkpoints.getResult(profile.packageName, workflowName).getOrThrow()
            ?: return@runCatching null
        if (saved.workflowHash != checkpoints.fingerprint(steps) ||
            saved.totalSteps != steps.size ||
            saved.nextStep !in 0..steps.size ||
            saved.state !in setOf("READY", "PAUSED", "WAITING_CONFIRMATION", "WAITING_AUTHENTICATION")) return@runCatching null
        saved
    }

    fun clearCheckpoint(profile: AppTrainingProfile, workflowName: String): Boolean =
        checkpoints.clear(profile.packageName, workflowName)

    /** Resume is allowed only from a verified step boundary; interrupted in-flight actions are never replayed. */
    fun run(
        profile: AppTrainingProfile,
        workflowName: String,
        values: Map<String, String>,
        confirmed: Boolean = false,
        resume: Boolean = false
    ): Boolean {
        if (!running.compareAndSet(false, true)) {
            return fail("यह Workflow पहले से चल रहा है। Duplicate execution रोक दी गई है।")
        }
        completing = false
        try {
        // A stop may arrive immediately after MainBrain publishes this runner to the UI.
        // Do not reset the stop flag here: doing so could lose that early user request.
        val steps = profile.workflows[workflowName] ?: return fail("इस ऐप प्रोफ़ाइल में '$workflowName' वर्कफ़्लो नहीं मिला।")
        if (steps.isEmpty() || steps.size > 100) return fail("वर्कफ़्लो खाली है या निर्धारित सीमा से बड़ा है।")
        val preflight = WorkflowPlanValidator.validate(profile.packageName, workflowName, steps, values)
        if (!preflight.valid) return fail(preflight.message)
        val fingerprint = checkpoints.fingerprint(steps)
        var saved = checkpoints.getResult(profile.packageName, workflowName).getOrElse {
            return fail("Encrypted workflow checkpoint could not be read. Existing checkpoint data was preserved; no workflow action was started.")
        }
        var reconciledStartIndex: Int? = null
        if (resume && saved?.state == "EXECUTING") {
            // A process may die after the UI side effect but before the verified checkpoint
            // is committed. Resume only when a persisted, non-secret postcondition is visible.
            // Otherwise stop and require a human to inspect the app; never blindly replay.
            if (saved.workflowHash != fingerprint || saved.totalSteps != steps.size ||
                saved.nextStep !in steps.indices) {
                return fail("Interrupted action का checkpoint पुराने workflow से मेल नहीं खाता। कोई action दोबारा नहीं चलाया गया।")
            }
            val current = ShraddhaAccessibilityService.captureVisibleScreen()
                ?: return fail("Interrupted action की स्थिति जाँचने के लिए Accessibility सेवा उपलब्ध नहीं है।")
            if (current.packageName != profile.packageName &&
                current.packageName !in setOf("com.google.android.documentsui", "com.google.android.providers.media.module", "com.android.documentsui")) {
                return fail("Interrupted action के बाद अलग ऐप खुला है। सुरक्षा के लिए automatic resume रोक दिया गया।")
            }
            val visible = current.elements.flatMap { listOf(it.text, it.description) }.filter { it.isNotBlank() }
            when (InterruptedStepRecovery.assess(
                expectedText = saved.expectedText,
                visibleText = visible,
                beforeScreenFingerprint = saved.beforeScreenFingerprint,
                currentScreenFingerprint = recoveryFingerprint(current),
                expectedTextAbsentBefore = saved.expectedTextAbsentBefore
            )) {
                InterruptedStepRecovery.Decision.VERIFIED_COMPLETE -> {
                    val next = saved.nextStep + 1
                    val recoveredStep = steps[saved.nextStep]
                    if (!checkpoints.save(saved.copy(nextStep = next, state = "READY", expectedText = ""))) {
                        return fail("Recovered action सत्यापित हुआ, लेकिन सुरक्षित checkpoint save नहीं हुआ। आगे कोई action नहीं चलेगा।")
                    }
                    saved = checkpoints.getResult(profile.packageName, workflowName).getOrElse {
                        return fail("Recovered step was saved, but the updated checkpoint could not be read. No further action was started.")
                    }
                    reconciledStartIndex = next
                    audit.append("operator_step", "recovered_verified", "${profile.packageName}:${recoveredStep.action}")
                    emit(OperatorEvent(OperatorTaskState.VERIFYING,
                        "फोन restart के बाद पिछला चरण स्क्रीन के प्रमाण से पूरा सत्यापित हुआ; अगला चरण सुरक्षित रूप से शुरू होगा।", current))
                }
                InterruptedStepRecovery.Decision.AMBIGUOUS -> {
                    return fail("फोन बंद होने के समय वाला चरण निश्चित रूप से सत्यापित नहीं हो सका। कोई action दोबारा नहीं चलाया गया। ऐप में स्थिति जाँचें; फिर workflow को स्पष्ट रूप से resume/restart करें।")
                }
            }
        }
        val startIndex = if (reconciledStartIndex != null) {
            reconciledStartIndex!!
        } else if (resume) {
            val valid = resumableCheckpoint(profile, workflowName)
                ?: return fail("सुरक्षित resume checkpoint नहीं मिला। वर्कफ़्लो को शुरू से चलाएँ।")
            if (valid.state == "WAITING_CONFIRMATION" && !confirmed) {
                emit(OperatorEvent(OperatorTaskState.WAITING_CONFIRMATION, "आगे बढ़ने के लिए इस चरण की स्पष्ट पुष्टि आवश्यक है।"))
                return false
            }
            valid.nextStep
        } else {
            0
        }
        // A confirmation acknowledges only the exact checkpointed step. It must never
        // pre-authorize later destructive steps in the same workflow.
        var checkpointConfirmationAvailable =
            resume && saved?.state == "WAITING_CONFIRMATION" && confirmed
        if (!resume && !checkpoints.clear(profile.packageName, workflowName)) {
            return fail("Old workflow checkpoint could not be cleared safely. No workflow action was started.")
        }
        if (startIndex >= steps.size) {
            if (!checkpoints.clear(profile.packageName, workflowName)) {
                return fail("सभी चरण पहले ही सत्यापित हैं, लेकिन completion checkpoint साफ़ नहीं हुआ। कोई action दोबारा execute नहीं होगा; सुरक्षित cleanup के लिए फिर प्रयास करें।")
            }
            emit(OperatorEvent(OperatorTaskState.COMPLETED, "इस वर्कफ़्लो के सभी चरण पहले ही सत्यापित हो चुके हैं।"))
            return true
        }
        activePackage = profile.packageName
        activeWorkflow = workflowName
        val stepsHash = fingerprint
        for ((index, step) in steps.withIndex()) {
            if (index < startIndex) continue
            activeIndex = index
            if (stopped) {
                // Stop can arrive immediately after MainBrain publishes this runner,
                // before run() has populated activePackage/activeWorkflow. Persist the
                // first safe boundary here so that early Stop remains resumable.
                val paused = checkpoints.save(WorkflowCheckpoint(
                    profile.packageName, workflowName, stepsHash, index, steps.size, "PAUSED"
                ))
                if (!paused) return fail("शुरुआती Stop अनुरोध मिला, लेकिन सुरक्षित PAUSED checkpoint save नहीं हुआ। कोई action execute नहीं किया गया।")
                emit(OperatorEvent(
                    OperatorTaskState.CANCELLED,
                    "Workflow शुरू होने से पहले रोक दिया गया। सुरक्षित checkpoint से Resume किया जा सकता है।"
                ))
                return false
            }
            val inputResolution = WorkflowRuntimeInputPolicy.resolve(step, values)
            if (!inputResolution.valid) {
                return fail("चरण ${index + 1}: ${inputResolution.error}")
            }
            val resolvedInput = inputResolution.value.orEmpty()
            val before = ShraddhaAccessibilityService.captureVisibleScreen()
                ?: return fail("स्क्रीन पढ़ने के लिए Accessibility सेवा चालू करें।")
            if (before.packageName != profile.packageName &&
                before.packageName !in setOf("com.google.android.documentsui", "com.google.android.providers.media.module", "com.android.documentsui")) {
                return fail("खुला हुआ ऐप ${before.packageName} है, जबकि प्रशिक्षित ऐप ${profile.packageName} है।")
            }
            val nonEditableText = before.elements.filterNot { it.editable }
                .flatMap { listOf(it.text, it.description, it.hintText) }
            val editableLabels = before.elements.filter { it.editable }
                .flatMap { listOf(it.description, it.hintText, it.id) }
            if (AuthenticationScreenPolicy.requiresManualSignIn(
                    visibleNonEditableText = nonEditableText,
                    hasPasswordField = before.elements.any { it.password },
                    editableFieldLabels = editableLabels
                )) {
                val savedForAuth = checkpoints.save(WorkflowCheckpoint(
                    packageName = profile.packageName,
                    workflowName = workflowName,
                    workflowHash = stepsHash,
                    nextStep = index,
                    totalSteps = steps.size,
                    state = "WAITING_AUTHENTICATION"
                ))
                if (!savedForAuth) return fail("Login screen पहचानी गई, लेकिन सुरक्षित checkpoint save नहीं हुआ। कोई action नहीं किया गया।")
                emit(OperatorEvent(
                    OperatorTaskState.WAITING_AUTHENTICATION,
                    "Login/verification screen मिली। ऐप में स्वयं sign in करें; Shraddha password या OTP नहीं भरेगी। फिर Operator में इसी Workflow को Checkpoint से Resume करें।",
                    before
                ))
                return false
            }
            val risk = OperatorSafetyPolicy.assess(step.action, step.targetLabel, resolvedInput, step.expectedText)
            if (risk.risk == OperatorSafetyPolicy.Risk.BLOCK) {
                checkpoints.save(WorkflowCheckpoint(profile.packageName, workflowName, stepsHash, index, steps.size, "FAILED"))
                return fail(risk.reason)
            }
            if (risk.risk == OperatorSafetyPolicy.Risk.CONFIRM || step.destructive) {
                if (!checkpointConfirmationAvailable) {
                    checkpoints.save(WorkflowCheckpoint(profile.packageName, workflowName, stepsHash, index, steps.size, "WAITING_CONFIRMATION"))
                    val reason = if (risk.risk == OperatorSafetyPolicy.Risk.CONFIRM) risk.reason
                        else "यह प्रशिक्षित चरण बदलाव कर सकता है; स्पष्ट पुष्टि आवश्यक है।"
                    emit(OperatorEvent(OperatorTaskState.WAITING_CONFIRMATION, "चरण ${index + 1}: $reason"))
                    return false
                }
                checkpointConfirmationAvailable = false
            }
            // Mark in-flight before the side effect. A process death here is intentionally not auto-resumable.
            val inFlightSaved = checkpoints.save(WorkflowCheckpoint(
                packageName = profile.packageName,
                workflowName = workflowName,
                workflowHash = stepsHash,
                nextStep = index,
                totalSteps = steps.size,
                state = "EXECUTING",
                // Checkpoints are encrypted at rest. Store only the postcondition, never
                // the text/value entered into a field.
                expectedText = step.expectedText.take(300),
                beforeScreenFingerprint = recoveryFingerprint(before),
                expectedTextAbsentBefore = step.expectedText.isNotBlank() &&
                    before.elements.none { element ->
                        element.text.contains(step.expectedText, true) ||
                            element.description.contains(step.expectedText, true)
                    }
            ))
            if (!inFlightSaved) return fail("इस चरण का encrypted recovery checkpoint save नहीं हुआ; सुरक्षा के लिए action execute नहीं किया गया।")
            if (stopped) {
                val paused = checkpoints.save(WorkflowCheckpoint(profile.packageName, workflowName, stepsHash, index, steps.size, "PAUSED"))
                if (!paused) return fail("Stop अनुरोध मिल गया, लेकिन सुरक्षित PAUSED checkpoint save नहीं हुआ। कोई action execute नहीं किया गया।")
                emit(OperatorEvent(OperatorTaskState.CANCELLED, "चरण शुरू होने से पहले रोक दिया गया; सुरक्षित checkpoint से resume किया जा सकता है।", before))
                return false
            }
            audit.append("operator_step", "started", "${profile.packageName}:${step.action}")
            emit(OperatorEvent(OperatorTaskState.EXECUTING, "${index + 1}/${steps.size}: ${step.action}", before))
            val anchor = profile.anchors.firstOrNull { it.role.equals(step.targetRole, true) && (step.targetLabel.isBlank() || it.label.equals(step.targetLabel, true)) }
            val match = anchor?.let { SemanticMatcher.best(before.elements, it) }
            val ok = when (step.action.uppercase()) {
                "CLICK", "TAP" -> if (match != null && match.score >= .50f) ShraddhaAccessibilityService.clickByResourceId(match.element.id).let { clicked -> clicked || ShraddhaAccessibilityService.clickVisibleText(match.element.text.ifBlank { match.element.description }) } else false
                "LONG_CLICK" -> if (match != null && match.score >= .50f) {
                    ShraddhaAccessibilityService.longClickVisibleText(match.element.text.ifBlank { match.element.description })
                } else false
                "TYPE" -> {
                    val value = resolvedInput
                    // Never fall back to whichever field happens to have focus.
                    // A workflow must identify one trained, visible, non-sensitive field.
                    if (match != null && match.score >= .50f && match.element.id.isNotBlank()) {
                        ShraddhaAccessibilityService.fillByResourceId(match.element.id, value)
                    } else {
                        false
                    }
                }
                "BACK" -> ShraddhaAccessibilityService.goBack()
                "SCROLL" -> if (step.scrollDirection.equals("UP", true)) ShraddhaAccessibilityService.scrollBackward() else ShraddhaAccessibilityService.scrollForward()
                "SWIPE" -> when (step.swipeDirection.uppercase()) {
                    "UP" -> ShraddhaAccessibilityService.remoteSwipe(.5f, .78f, .5f, .22f)
                    "DOWN" -> ShraddhaAccessibilityService.remoteSwipe(.5f, .22f, .5f, .78f)
                    "LEFT" -> ShraddhaAccessibilityService.remoteSwipe(.78f, .5f, .22f, .5f)
                    "RIGHT" -> ShraddhaAccessibilityService.remoteSwipe(.22f, .5f, .78f, .5f)
                    else -> false
                }
                "SELECT_FILE" -> {
                    val requested = resolvedInput
                    val search = DeviceFileLocator(context).search(requested, values["__file_folder"].orEmpty())
                    if (search.matches.size == 1) ShraddhaAccessibilityService.selectFileInPicker(search.matches.first().displayName) else false
                }
                else -> false
            }
            if (!ok) {
                checkpoints.save(WorkflowCheckpoint(profile.packageName, workflowName, stepsHash, index, steps.size, "FAILED"))
                audit.append("operator_step", "failed", "${profile.packageName}:${step.action}")
                return fail("चरण ${index + 1} का लक्ष्य भरोसेमंद तरीके से नहीं मिला या ऐप ने कार्रवाई रोकी। AI ने अनुमान से टैप नहीं किया।")
            }
            Thread.sleep(500)
            val after: ScreenSnapshot = ShraddhaAccessibilityService.captureVisibleScreen() ?: run {
                checkpoints.save(WorkflowCheckpoint(profile.packageName, workflowName, stepsHash, index, steps.size, "FAILED"))
                return fail("कार्रवाई के बाद स्क्रीन सत्यापित नहीं हो सकी।")
            }
            if (after.packageName != profile.packageName &&
                after.packageName !in setOf("com.google.android.documentsui", "com.google.android.providers.media.module", "com.android.documentsui")) {
                checkpoints.save(WorkflowCheckpoint(profile.packageName, workflowName, stepsHash, index, steps.size, "FAILED"))
                return fail("कार्रवाई के बाद foreground ऐप बदल गया। सुरक्षा के लिए workflow रोक दिया गया।")
            }
            val expectedWasAbsentBefore = step.expectedText.isNotBlank() &&
                before.elements.none { element ->
                    element.text.contains(step.expectedText, true) ||
                        element.description.contains(step.expectedText, true)
                }
            val verification = WorkflowStepResultVerification.assess(
                expectedText = step.expectedText,
                expectedTextAbsentBefore = expectedWasAbsentBefore,
                beforeFingerprint = recoveryFingerprint(before),
                currentFingerprint = recoveryFingerprint(after),
                visibleText = after.elements.flatMap { listOf(it.text, it.description) }
            )
            if (verification != WorkflowStepResultVerification.Decision.VERIFIED) {
                checkpoints.save(WorkflowCheckpoint(profile.packageName, workflowName, stepsHash, index, steps.size, "FAILED"))
                return fail("चरण ${index + 1} का स्वतंत्र परिणाम प्रमाण नहीं मिला। कोई अगला चरण execute नहीं होगा।")
            }
            val next = index + 1
            if (!checkpoints.save(WorkflowCheckpoint(profile.packageName, workflowName, stepsHash, next, steps.size, "READY"))) {
                return fail("चरण UI पर सत्यापित हुआ, लेकिन अगला सुरक्षित checkpoint save नहीं हुआ। Workflow रोक दिया गया है।")
            }
            // If Stop arrived while an external UI action was in flight, finish
            // verifying that action, persist the next safe boundary, then pause.
            // Never leave an uncertain action eligible for automatic replay.
            if (stopped) {
                val paused = checkpoints.save(WorkflowCheckpoint(profile.packageName, workflowName, stepsHash, next, steps.size, "PAUSED"))
                if (!paused) return fail("वर्तमान चरण सत्यापित हुआ, लेकिन PAUSED checkpoint सुरक्षित नहीं हो सका। आगे कोई चरण execute नहीं होगा।")
                emit(OperatorEvent(OperatorTaskState.CANCELLED, "वर्तमान चरण सत्यापित हुआ। Workflow अगले सुरक्षित चरण से रुका है।", after))
                return false
            }
            if (step.action.equals("SELECT_FILE", true) && resolvedInput.isNotBlank()) {
                `in`.shraddha.ai.operator.CommandFollowUpContextRuntime.remember(
                    `in`.shraddha.ai.operator.CommandReferenceType.FILE,
                    resolvedInput,
                    resolvedInput
                )
            }
            audit.append("operator_step", "verified", "${profile.packageName}:${step.action}")
            emit(OperatorEvent(OperatorTaskState.VERIFYING, "चरण ${index + 1} पूरा; स्क्रीन दोबारा पढ़ी गई।", after))
        }
        completing = true
        if (!checkpoints.clear(profile.packageName, workflowName)) {
            return fail("सभी चरण verify हो चुके हैं, लेकिन encrypted completion checkpoint साफ़ नहीं हुआ। कोई चरण दोबारा execute नहीं होगा; cleanup पूरा होने तक workflow को complete नहीं दिखाया जाएगा।")
        }
        activePackage = null
        activeWorkflow = null
        audit.append("operator_workflow", "completed", "${profile.packageName}:$workflowName")
        emit(OperatorEvent(OperatorTaskState.COMPLETED, "सीखे गए वर्कफ़्लो के सभी चरण पूरे और सत्यापित हुए।", ShraddhaAccessibilityService.captureVisibleScreen()))
        return true
        } finally {
            activePackage = null
            activeWorkflow = null
            completing = false
            running.set(false)
        }
    }
    private fun recoveryFingerprint(snapshot: ScreenSnapshot): String {
        val canonical = buildString {
            append(snapshot.packageName).append('|').append(snapshot.activityName)
            snapshot.elements.forEach { element ->
                append('|').append(element.id).append(':').append(element.text).append(':')
                    .append(element.description).append(':').append(element.bounds.flattenToString())
            }
        }
        return java.security.MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    private fun fail(message: String): Boolean { emit(OperatorEvent(OperatorTaskState.FAILED, message)); return false }
}
