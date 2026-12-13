package `in`.shraddha.ai.operator

import java.util.concurrent.locks.ReentrantLock

import `in`.shraddha.ai.accessibility.ShraddhaAccessibilityService
import `in`.shraddha.ai.operator.security.OperatorSafetyPolicy

/** Bounds every planner-controlled field, including the message later used as delivery evidence. */
internal object OperatorStepInputPolicy {
    fun isValid(step: OperatorStep): Boolean {
        val fields = listOf(
            step.target to 200,
            step.value to 2_000,
            step.expectedVisibleText to 500,
            step.expectedMessageText to 2_000,
            step.requiredContextText to 1_000
        )
        return fields.all { (value, limit) ->
            value.length <= limit && value.none { character ->
                val type = Character.getType(character.code)
                (type == Character.CONTROL.toInt() &&
                    character !in charArrayOf('\n', '\r', '\t')) ||
                    type == Character.FORMAT.toInt()
            }
        }
    }
}

/** Local, permission-gated observe -> resolve -> act -> verify engine. */
class OperatorEngine(
    private val emit: (OperatorEvent) -> Unit,
    private val audit: (event: String, outcome: String, detail: String) -> Unit = { _, _, _ -> }
) {
    companion object {
        // Weak references avoid keeping completed screen/view-model engines alive.
        private val activeEngines = java.util.WeakHashMap<OperatorEngine, Unit>()

        fun emergencyStopAll() {
            val snapshot = synchronized(activeEngines) { activeEngines.keys.toList() }
            snapshot.forEach { engine -> runCatching { engine.cancel() } }
        }
    }

    init {
        synchronized(activeEngines) { activeEngines[this] = Unit }
    }
    private fun auditSafePackage(value: String?): String =
        value.orEmpty()
            .replace(Regex("""[\p{Cc}\p{Cf}]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .take(120)

    private fun record(event: String, outcome: String, step: OperatorStep, snapshot: ScreenSnapshot? = null) {
        // Do not persist target labels: they may contain personal or secret-field text.
        // Package metadata is also normalized to prevent log-line/control-character injection.
        runCatching {
            audit(event, outcome, "action=${step.action}; package=${auditSafePackage(snapshot?.packageName)}")
        }
    }
    @Volatile private var cancelled = false
    @Volatile private var paused = false
    private val pauseLock = ReentrantLock()
    private val pauseChanged = pauseLock.newCondition()

    /** Pause is cooperative: the current UI action is allowed to finish, then no next step starts. */
    fun pause() {
        pauseLock.lock()
        try {
            if (cancelled) return
            paused = true
        } finally {
            pauseLock.unlock()
        }
        emit(OperatorEvent(OperatorTaskState.OBSERVING, "काम रोका गया है। Resume करने तक अगला action शुरू नहीं होगा।"))
    }

    /** Resume a cooperatively paused task without replaying the current or completed step. */
    fun resume() {
        pauseLock.lock()
        try {
            paused = false
            pauseChanged.signalAll()
        } finally {
            pauseLock.unlock()
        }
        if (!cancelled) emit(OperatorEvent(OperatorTaskState.OBSERVING, "काम फिर से शुरू किया जा रहा है।"))
    }

    fun isPaused(): Boolean = paused

    fun isCancelled(): Boolean = cancelled

    fun cancel() {
        pauseLock.lock()
        try {
            cancelled = true
            paused = false
            pauseChanged.signalAll()
        } finally {
            pauseLock.unlock()
        }
        emit(OperatorEvent(OperatorTaskState.CANCELLED, "काम उपयोगकर्ता ने रोक दिया।"))
    }

    /** Shared cooperative gate for platform adapters: wait before the next step, abort on Cancel. */
    fun awaitResumeOrCancel(): Boolean {
        pauseLock.lock()
        try {
            while (paused && !cancelled) {
                try {
                    pauseChanged.await()
                } catch (interrupted: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return false
                }
            }
            return !cancelled
        } finally {
            pauseLock.unlock()
        }
    }

    /** Serialize the final pause/cancel check with dispatch of one already-resolved UI action. */
    private fun dispatchWhileRunning(action: () -> Boolean): Boolean? {
        pauseLock.lock()
        try {
            if (cancelled || paused) return null
            return action()
        } finally {
            pauseLock.unlock()
        }
    }

    fun observe(): ScreenSnapshot? {
        if (cancelled) return null
        emit(OperatorEvent(OperatorTaskState.OBSERVING, "स्क्रीन की वर्तमान स्थिति देखी जा रही है…"))
        val snapshot = ShraddhaAccessibilityService.captureVisibleScreen() ?: run {
            emit(OperatorEvent(OperatorTaskState.FAILED, "Accessibility सेवा उपलब्ध नहीं है या स्क्रीन पढ़ने योग्य नहीं है।"))
            return null
        }
        emit(OperatorEvent(OperatorTaskState.OBSERVING, "स्क्रीन पढ़ ली गई: ${snapshot.elements.size} दृश्य तत्व।", snapshot))
        return snapshot
    }

    private fun screenFingerprint(snapshot: ScreenSnapshot): String =
        buildString {
            append(snapshot.packageName).append('|').append(snapshot.activityName)
            snapshot.elements.forEach { element ->
                append('|').append(element.id).append(':').append(element.text).append(':')
                    .append(element.description).append(':').append(element.hintText).append(':')
                    .append(element.className).append(':').append(element.packageName).append(':')
                    .append(element.bounds.flattenToString()).append(':').append(element.clickable)
                    .append(':').append(element.editable).append(':').append(element.password)
                    .append(':').append(element.scrollable).append(':').append(element.longClickable)
            }
        }

    private fun resolveEditableField(step: OperatorStep, snapshot: ScreenSnapshot): ScreenElement? {
        val wanted = step.target.trim()
        if (wanted.isBlank()) return null
        val matches = snapshot.elements.filter { element ->
            element.editable && !element.password &&
                listOf(element.id, element.text, element.description, element.hintText)
                    .any { it.isNotBlank() && it.trim().equals(wanted, ignoreCase = true) }
        }
        return matches.singleOrNull()
    }

    private fun verifyTypedField(
        step: OperatorStep,
        beforeField: ScreenElement?,
        after: ScreenSnapshot
    ): Boolean {
        val original = beforeField ?: return false
        val candidates = after.elements.filter { current ->
            current.editable && !current.password && current.text == step.value &&
                sameFieldIdentity(original, current)
        }
        return candidates.size == 1
    }

    /** A field is the same target only when its stable resource ID matches, or its fallback
     * class/bounds/package identity remains unchanged. A matching value alone is insufficient. */
    private fun sameFieldIdentity(original: ScreenElement, current: ScreenElement): Boolean {
        if (original.packageName != current.packageName) return false
        if (original.id.isNotBlank() && !original.id.startsWith("node_")) {
            return current.id == original.id
        }
        return current.className == original.className &&
            current.bounds == original.bounds &&
            (original.hintText.isBlank() || current.hintText.equals(original.hintText, ignoreCase = true))
    }

    /** Each invocation handles one planner step; every action starts from a new live snapshot. */
    fun execute(step: OperatorStep, confirmed: Boolean = false): Boolean {
        if (!awaitResumeOrCancel()) {
            record("operator_action", if (cancelled) "cancelled" else "interrupted_while_paused", step)
            return false
        }
        if (cancelled) {
            record("operator_action", "cancelled", step)
            return false
        }
        // Planner output is untrusted input: bound every field before policy matching,
        // screen resolution, audit formatting or accessibility dispatch.
        val malformedInput = !OperatorStepInputPolicy.isValid(step)
        if (malformedInput) {
            emit(OperatorEvent(OperatorTaskState.FAILED,
                "Action input सीमा से बाहर है या उसमें निषिद्ध control characters हैं; कोई कार्रवाई नहीं की गई।"))
            record("operator_action", "invalid_bounded_input", step)
            return false
        }
        val safety = OperatorSafetyPolicy.assess(
            step.action.name, step.target, step.value, step.expectedVisibleText,
            step.explicitlyAuthorizedByUser, step.requiredContextText
        )
        if (safety.risk == OperatorSafetyPolicy.Risk.BLOCK) {
            emit(OperatorEvent(OperatorTaskState.FAILED, safety.reason))
            record("operator_action", "blocked", step)
            return false
        }
        if (step.action in setOf(
                OperatorActionType.LONG_CLICK, OperatorActionType.SWIPE_UP,
                OperatorActionType.SWIPE_DOWN, OperatorActionType.SWIPE_LEFT,
                OperatorActionType.SWIPE_RIGHT
            ) && step.expectedVisibleText.isBlank()) {
            emit(OperatorEvent(OperatorTaskState.FAILED,
                "Long press और swipe से पहले नई स्क्रीन पर दिखने वाला exact postcondition देना आवश्यक है।"))
            record("operator_action", "missing_gesture_postcondition", step)
            return false
        }
        if ((step.requiresConfirmation || safety.risk == OperatorSafetyPolicy.Risk.CONFIRM) && !confirmed) {
            emit(OperatorEvent(OperatorTaskState.WAITING_CONFIRMATION, safety.reason))
            record("operator_action", "awaiting_confirmation", step)
            return false
        }

        // Freshly observe and resolve the target immediately before dispatch.
        val before = observe() ?: run {
            record("operator_action", "observe_failed", step)
            return false
        }
        // A non-app snapshot cannot safely anchor a UI action or its audit evidence.
        // OPEN_APP is the sole exception because it intentionally starts outside the target app.
        if (step.action != OperatorActionType.OPEN_APP && before.packageName.isBlank()) {
            emit(OperatorEvent(OperatorTaskState.FAILED,
                "वर्तमान foreground app की पहचान उपलब्ध नहीं है; कोई कार्रवाई नहीं की गई।", before))
            record("operator_action", "foreground_identity_missing", step, before)
            return false
        }
        if (step.action == OperatorActionType.CLICK_TEXT &&
            step.target.trim().lowercase(java.util.Locale.ROOT).let { label -> label in setOf("send", "send message", "भेजें", "भेजो", "सेंड") || label.contains("send") || label.contains("भेज") || label.contains("सेंड") }) {
            if (!step.explicitlyAuthorizedByUser ||
                !OperatorPostconditionPolicy.hasUniqueVisibleContext(before, step.requiredContextText)) {
                emit(OperatorEvent(OperatorTaskState.FAILED,
                    "Send रोक दिया गया: live screen पर exact recipient की unique पुष्टि नहीं हुई। कोई message नहीं भेजा गया।", before))
                record("operator_action", "send_recipient_context_unverified", step, before)
                return false
            }
        }
        val beforeField = if (step.action == OperatorActionType.TYPE_TEXT) {
            resolveEditableField(step, before)
        } else null
        if (step.action == OperatorActionType.TYPE_TEXT && beforeField == null) {
            emit(OperatorEvent(OperatorTaskState.FAILED, "लक्षित editable field गायब या ambiguous है; कोई text नहीं लिखा गया।", before))
            record("operator_action", "target_missing_or_ambiguous", step, before)
            return false
        }
        if (step.action == OperatorActionType.TYPE_TEXT && beforeField != null) {
            // Re-check the live field's own labels, not only the planner's target string.
            // OTP/code fields are not consistently exposed as Android password fields.
            val liveFieldLabel = listOf(
                beforeField.id, beforeField.text, beforeField.description, beforeField.hintText
            ).filter { it.isNotBlank() }.joinToString(" ")
            val fieldSafety = OperatorSafetyPolicy.assess(
                step.action.name, liveFieldLabel, step.value, step.expectedVisibleText
            )
            if (fieldSafety.risk == OperatorSafetyPolicy.Risk.BLOCK) {
                emit(OperatorEvent(OperatorTaskState.FAILED,
                    "संवेदनशील input field पहचाना गया; कोई text नहीं लिखा गया। ${fieldSafety.reason}", before))
                record("operator_action", "sensitive_live_input_field_blocked", step, before)
                return false
            }
        }
        if (step.action in setOf(
                OperatorActionType.CLICK_TEXT,
                OperatorActionType.LONG_CLICK,
                OperatorActionType.BACK,
                OperatorActionType.HOME,
                OperatorActionType.SCROLL_FORWARD,
                OperatorActionType.SCROLL_BACKWARD,
                OperatorActionType.SWIPE_UP,
                OperatorActionType.SWIPE_DOWN,
                OperatorActionType.SWIPE_LEFT,
                OperatorActionType.SWIPE_RIGHT
            ) && step.expectedVisibleText.isNotBlank() && !step.explicitlyAuthorizedByUser) {
            val postconditionAlreadyVisible = before.elements.any { element ->
                !element.password &&
                    (element.text.contains(step.expectedVisibleText, true) ||
                        element.description.contains(step.expectedVisibleText, true) ||
                        element.hintText.contains(step.expectedVisibleText, true))
            }
            if (postconditionAlreadyVisible) {
                emit(OperatorEvent(OperatorTaskState.FAILED,
                    "अपेक्षित postcondition पहले से स्क्रीन पर है; नई कार्रवाई का परिणाम प्रमाणित नहीं होगा।", before))
                record("operator_action", "postcondition_preexisting", step, before)
                return false
            }
        }
        val clickTarget = if (step.action == OperatorActionType.CLICK_TEXT) {
            OperatorTargetResolutionPolicy.selectUnique(
                step.target, before.elements.filter { it.clickable && !it.password }
            ) { element -> listOf(element.text, element.description) }
        } else null
        if (step.action == OperatorActionType.CLICK_TEXT && clickTarget == null) {
            emit(OperatorEvent(OperatorTaskState.FAILED, "लक्षित control गायब या ambiguous है; कार्रवाई रोक दी गई।", before))
            record("operator_action", "target_missing_or_ambiguous", step, before)
            return false
        }
        val longClickTarget = if (step.action == OperatorActionType.LONG_CLICK) {
            OperatorTargetResolutionPolicy.selectUnique(
                step.target, before.elements.filter { it.longClickable && !it.password }
            ) { element -> listOf(element.text, element.description) }
        } else null
        if (step.action == OperatorActionType.LONG_CLICK && longClickTarget == null) {
            emit(OperatorEvent(OperatorTaskState.FAILED,
                "Long-press target गायब, संवेदनशील या ambiguous है; कोई gesture नहीं किया गया।", before))
            record("operator_action", "long_click_target_missing_or_ambiguous", step, before)
            return false
        }
        val scrollTarget = if (step.action in setOf(
                OperatorActionType.SCROLL_FORWARD, OperatorActionType.SCROLL_BACKWARD
            )) before.elements.filter { it.scrollable }.singleOrNull() else null
        if (step.action in setOf(OperatorActionType.SCROLL_FORWARD, OperatorActionType.SCROLL_BACKWARD) &&
            scrollTarget == null) {
            emit(OperatorEvent(OperatorTaskState.FAILED,
                "Scrollable target गायब या ambiguous है; अनुमान से scroll नहीं किया गया।", before))
            record("operator_action", "scroll_target_missing_or_ambiguous", step, before)
            return false
        }

        // Pause/cancel can arrive while the live target is being resolved.
        // Re-check the cooperative gate immediately before dispatch.
        if (!awaitResumeOrCancel()) {
            record("operator_action", if (cancelled) "cancelled_before_dispatch" else "paused_before_dispatch", step, before)
            return false
        }
        // Resolve once, then compare a second live snapshot immediately before dispatch.
        // This closes the pause/resume and UI-transition gap without retargeting stale bounds.
        val dispatchSnapshot = observe()
        if (dispatchSnapshot == null ||
            dispatchSnapshot.packageName != before.packageName ||
            screenFingerprint(dispatchSnapshot) != screenFingerprint(before)) {
            emit(OperatorEvent(OperatorTaskState.FAILED,
                "कार्रवाई से पहले स्क्रीन बदल गई; target दोबारा resolve किए बिना कोई action नहीं किया गया।",
                dispatchSnapshot))
            record("operator_action", "screen_changed_before_dispatch", step, dispatchSnapshot)
            return false
        }
        // Pause/cancel may arrive while observe() is reading the second snapshot.
        // Gate again, then take one final snapshot so no action uses stale resolution
        // after a pause/resume or a UI transition during that observation.
        if (!awaitResumeOrCancel()) {
            record("operator_action", if (cancelled) "cancelled_at_dispatch_gate" else "paused_at_dispatch_gate", step, dispatchSnapshot)
            return false
        }
        val finalSnapshot = observe()
        if (finalSnapshot == null ||
            finalSnapshot.packageName != dispatchSnapshot.packageName ||
            screenFingerprint(finalSnapshot) != screenFingerprint(dispatchSnapshot)) {
            emit(OperatorEvent(OperatorTaskState.FAILED,
                "अंतिम dispatch जाँच में स्क्रीन बदल गई; कोई action नहीं किया गया।", finalSnapshot))
            record("operator_action", "screen_changed_at_dispatch_gate", step, finalSnapshot)
            return false
        }
        if (cancelled) {
            record("operator_action", "cancelled_at_dispatch_gate", step, finalSnapshot)
            return false
        }
        val rateLimit = ExternalActionRateLimitPolicy.tryAcquire(
            finalSnapshot.packageName, step.action, step.target
        )
        if (!rateLimit.allowed) {
            val waitSeconds = ((rateLimit.retryAfterMillis + 999L) / 1_000L).coerceAtLeast(1L)
            emit(OperatorEvent(
                OperatorTaskState.FAILED,
                "इस app में बाहरी actions की सुरक्षित गति सीमा पूरी हुई। लगभग ${waitSeconds} सेकंड बाद फिर प्रयास करें; कोई नया action dispatch नहीं किया गया।",
                finalSnapshot
            ))
            record("operator_action", "external_action_rate_limited", step, finalSnapshot)
            return false
        }
        emit(OperatorEvent(OperatorTaskState.EXECUTING, "कार्रवाई: ${step.action}", finalSnapshot))
        val ok = dispatchWhileRunning {
            when (step.action) {
            OperatorActionType.OPEN_APP -> ShraddhaAccessibilityService.openApp(step.target)
            OperatorActionType.CLICK_TEXT -> ShraddhaAccessibilityService.clickVisibleText(
                step.target, clickTarget?.id, clickTarget?.className, clickTarget?.bounds,
                clickTarget?.packageName
            )
            OperatorActionType.LONG_CLICK -> ShraddhaAccessibilityService.longClickVisibleText(
                step.target, longClickTarget?.id, longClickTarget?.className, longClickTarget?.bounds,
                longClickTarget?.packageName
            )
            OperatorActionType.SELECT_FILE -> ShraddhaAccessibilityService.selectFileInPicker(step.target) { fresh ->
                if (cancelled || fresh == null) false else {
                    // Picker search-open, query entry and file selection are separate
                    // UI transitions. Each must produce a fresh observation.
                    emit(OperatorEvent(OperatorTaskState.OBSERVING,
                        "File picker transition के बाद नई स्क्रीन पढ़ी गई।", fresh))
                    true
                }
            }
            OperatorActionType.TYPE_TEXT -> ShraddhaAccessibilityService.fillEditableField(
                step.target, step.value.take(2000),
                beforeField?.id, beforeField?.className, beforeField?.bounds, beforeField?.packageName
            )
            OperatorActionType.BACK -> ShraddhaAccessibilityService.goBack()
            OperatorActionType.HOME -> ShraddhaAccessibilityService.goHome()
            OperatorActionType.SCROLL_FORWARD -> ShraddhaAccessibilityService.scrollForward(
                scrollTarget?.id, scrollTarget?.className, scrollTarget?.bounds, scrollTarget?.packageName
            )
            OperatorActionType.SCROLL_BACKWARD -> ShraddhaAccessibilityService.scrollBackward(
                scrollTarget?.id, scrollTarget?.className, scrollTarget?.bounds, scrollTarget?.packageName
            )
            OperatorActionType.SWIPE_UP -> ShraddhaAccessibilityService.remoteSwipe(.5f, .78f, .5f, .22f)
            OperatorActionType.SWIPE_DOWN -> ShraddhaAccessibilityService.remoteSwipe(.5f, .22f, .5f, .78f)
            OperatorActionType.SWIPE_LEFT -> ShraddhaAccessibilityService.remoteSwipe(.78f, .5f, .22f, .5f)
            OperatorActionType.SWIPE_RIGHT -> ShraddhaAccessibilityService.remoteSwipe(.22f, .5f, .78f, .5f)
            }
        }
        if (ok == null) {
            record("operator_action", if (cancelled) "cancelled_before_dispatch" else "paused_before_dispatch", step, finalSnapshot)
            emit(OperatorEvent(
                if (cancelled) OperatorTaskState.CANCELLED else OperatorTaskState.OBSERVING,
                if (cancelled) "कार्रवाई dispatch होने से पहले रद्द कर दी गई।"
                else "Dispatch से पहले pause आया; stale screen target का उपयोग नहीं किया गया। Resume के बाद नई स्क्रीन देखकर फिर निर्णय लें।",
                finalSnapshot
            ))
            return false
        }
        if (!ok) {
            emit(OperatorEvent(OperatorTaskState.FAILED, "कार्रवाई नहीं हुई या बीच का UI target बदल गया। अनुमान से आगे नहीं बढ़ा।", before))
            record("operator_action", "dispatch_failed", step, before)
            return false
        }

        emit(OperatorEvent(OperatorTaskState.VERIFYING, "कार्रवाई के बाद नई स्क्रीन पढ़ी जा रही है…"))
        try {
            Thread.sleep(450)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            record("operator_action", "verification_interrupted", step, before)
            return false
        }
        if (cancelled) {
            record("operator_action", "cancelled_before_verification", step, before)
            return false
        }
        val after = observe() ?: run {
            record("operator_action", "verification_unavailable", step, before)
            return false
        }
        val screenChanged = screenFingerprint(before) != screenFingerprint(after)
        val actionVerified = when (step.action) {
            OperatorActionType.TYPE_TEXT -> verifyTypedField(step, beforeField, after)
            OperatorActionType.SELECT_FILE -> screenChanged &&
                step.expectedVisibleText.isNotBlank() &&
                OperatorPostconditionPolicy.verify(step, before, after)
            OperatorActionType.OPEN_APP ->
                ShraddhaAccessibilityService.isRequestedAppForeground(step.target)
            OperatorActionType.CLICK_TEXT -> {
                val sendAction = step.target.trim().lowercase(java.util.Locale.ROOT).let { label ->
                    label in setOf("send", "send message", "भेजें", "भेजो", "सेंड") ||
                        label.contains("send") || label.contains("भेज") || label.contains("सेंड")
                }
                if (sendAction) {
                    ExternalActionEvidencePolicy.verifyMessageDelivery(
                        before, after, step.expectedMessageText, step.requiredContextText
                    )
                } else {
                    step.expectedVisibleText.isNotBlank() &&
                        OperatorPostconditionPolicy.verify(step, before, after)
                }
            }
            OperatorActionType.SCROLL_FORWARD, OperatorActionType.SCROLL_BACKWARD ->
                step.expectedVisibleText.isNotBlank() && OperatorPostconditionPolicy.verify(step, before, after)
            OperatorActionType.LONG_CLICK,
            OperatorActionType.SWIPE_UP, OperatorActionType.SWIPE_DOWN,
            OperatorActionType.SWIPE_LEFT, OperatorActionType.SWIPE_RIGHT ->
                step.expectedVisibleText.isNotBlank() && OperatorPostconditionPolicy.verify(step, before, after)
            OperatorActionType.BACK, OperatorActionType.HOME ->
                step.expectedVisibleText.isNotBlank() &&
                    OperatorPostconditionPolicy.verify(step, before, after)
        }
        if (!actionVerified) {
            val sendAction = step.action == OperatorActionType.CLICK_TEXT &&
                step.target.trim().lowercase(java.util.Locale.ROOT).let { it.contains("send") || it.contains("भेज") || it.contains("सेंड") }
            emit(OperatorEvent(OperatorTaskState.FAILED,
                if (sendAction) "भेजने का परिणाम target app के नए message/Sent view से independently verify नहीं हुआ। परिणाम अनिश्चित है; duplicate रोकने के लिए स्वतः दोबारा नहीं भेजा जाएगा।"
                else "Postcondition सत्यापित नहीं हुआ। स्क्रीन बदलना अकेले सफलता का प्रमाण नहीं है।", after))
            record("operator_action", if (sendAction) "external_action_uncertain_no_retry" else "verification_failed", step, after)
            return false
        }
        emit(OperatorEvent(OperatorTaskState.COMPLETED,
            "चरण पूरा हुआ; fresh screen evidence से postcondition जाँचा गया।", after))
        record("operator_action", "verified", step, after)
        return true
    }
}
