package `in`.shraddha.ai.future

import `in`.shraddha.ai.accessibility.ShraddhaAccessibilityService
import `in`.shraddha.ai.operator.AndroidAccessibilityCommandAdapter
import `in`.shraddha.ai.operator.OperatorEngine
import `in`.shraddha.ai.operator.OperatorEvent
import `in`.shraddha.ai.operator.ScreenSnapshot
import `in`.shraddha.ai.operator.UniversalCommandAdapterRegistry

/**
 * Android host for the approval-gated macro coordinator.
 *
 * The host captures a redacted Accessibility snapshot before dispatch and a second
 * snapshot after the adapter returns. The coordinator still requires a changed screen,
 * a previously absent expected label, and that label in the fresh snapshot.
 *
 * This class does not create approvals: the caller must explicitly call approveCurrentStep
 * for every step. It must be invoked from a worker thread because OperatorEngine performs
 * bounded UI observation and waits for accessibility transitions.
 */
class AndroidMacroProtocolHost(
    onOperatorEvent: (OperatorEvent) -> Unit
) {
    private val operatorEngine = OperatorEngine(emit = onOperatorEvent)
    private val adapters = UniversalCommandAdapterRegistry().apply {
        register(AndroidAccessibilityCommandAdapter(operatorEngine))
    }
    private val executor = MacroProtocolExecutor(adapters)

    fun start(plan: MacroProtocolPlan): WorkflowSnapshot = executor.start(plan)

    fun approveCurrentStep(accepted: Boolean): WorkflowSnapshot =
        executor.approveCurrentStep(accepted)

    fun resume(): WorkflowSnapshot = executor.resume()

    /**
     * Dispatches one freshly approved step, then verifies it against a new redacted
     * Accessibility snapshot. Any unavailable/truncated snapshot fails closed.
     */
    @Synchronized
    fun executeAndVerifyApprovedStep(): WorkflowSnapshot {
        check(executor.current().status == WorkflowStatus.RUNNING) {
            "A fresh approval is required before capturing and dispatching a macro step"
        }
        val before = ShraddhaAccessibilityService.captureVisibleScreen()
            ?: return failBeforeDispatch("Android Accessibility screen snapshot unavailable")
        val dispatch = executor.executeApprovedStep()
        if (dispatch.status != WorkflowStatus.VERIFYING) return dispatch

        val after = ShraddhaAccessibilityService.captureVisibleScreen()
            ?: return executor.verifyCurrentStep(unavailableEvidence())

        val command = executor.currentCommandForHost()
            ?: return executor.verifyCurrentStep(unavailableEvidence())
        val expected = command.expectedVisibleText.trim()
        val evidence = MacroProtocolVerificationEvidence(
            beforeFingerprint = fingerprint(before),
            currentFingerprint = fingerprint(after),
            expectedTextAbsentBefore = expected.isNotBlank() &&
                before.elements.none { visibleText(it).contains(expected, ignoreCase = true) },
            visibleText = after.elements.flatMap { element ->
                listOf(element.text, element.description, element.hintText)
            }.filter { it.isNotBlank() }.take(500),
            capturedAtElapsedNanos = System.nanoTime()
        )
        return executor.verifyCurrentStep(evidence)
    }

    fun cancel(): WorkflowSnapshot {
        operatorEngine.cancel()
        return executor.cancel()
    }

    fun current(): WorkflowSnapshot = executor.current()

    private fun failBeforeDispatch(reason: String): WorkflowSnapshot {
        // No action has been sent. A missing pre-dispatch snapshot cannot be repaired
        // by guessing; mark the active workflow failed without invoking an adapter.
        return executor.failBeforeDispatch(reason)
    }

    private fun unavailableEvidence() = MacroProtocolVerificationEvidence(
        beforeFingerprint = "",
        currentFingerprint = "",
        expectedTextAbsentBefore = false,
        visibleText = emptyList(),
        capturedAtElapsedNanos = System.nanoTime()
    )

    private fun visibleText(element: `in`.shraddha.ai.operator.ScreenElement): String =
        listOf(element.text, element.description, element.hintText).joinToString(" ")

    private fun fingerprint(snapshot: ScreenSnapshot): String {
        val canonical = buildString {
            append(snapshot.packageName).append('|').append(snapshot.activityName)
            snapshot.elements.forEach { element ->
                append('|').append(element.id).append(':')
                    .append(element.text).append(':').append(element.description)
                    .append(':').append(element.hintText).append(':')
                    .append(element.className).append(':').append(element.packageName)
                    .append(':').append(element.screenLeft).append(',')
                    .append(element.screenTop).append(',')
                    .append(element.screenRight).append(',')
                    .append(element.screenBottom).append(':')
                    .append(element.clickable).append(':').append(element.editable)
                    .append(':').append(element.password).append(':').append(element.scrollable)
            }
        }
        return java.security.MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
    }
}
