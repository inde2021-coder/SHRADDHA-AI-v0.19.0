package `in`.shraddha.ai.operator.learning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkflowCheckpointPolicyTest {
    private fun checkpoint(
        packageName: String = "com.example.target",
        workflowName: String = "Submit form",
        workflowHash: String = "a".repeat(64),
        nextStep: Int = 1,
        totalSteps: Int = 3,
        state: String = "READY",
        expectedText: String = "",
        beforeScreenFingerprint: String = "",
        expectedTextAbsentBefore: Boolean = false,
        updatedAt: Long = 1L
    ) = WorkflowCheckpoint(
        packageName, workflowName, workflowHash, nextStep, totalSteps, state,
        expectedText, beforeScreenFingerprint, expectedTextAbsentBefore, updatedAt
    )

    @Test fun validatesCheckpointIdentityBeforeAnyStoreLookupOrRemoval() {
        assertTrue(WorkflowCheckpointPolicy.isValidIdentity("com.example.target", "Submit form"))
        assertFalse(WorkflowCheckpointPolicy.isValidIdentity("", "Submit form"))
        assertFalse(WorkflowCheckpointPolicy.isValidIdentity("com.example.target", "x".repeat(121)))
        assertFalse(WorkflowCheckpointPolicy.isValidIdentity("com.example.target", "Submit\u202Eform"))
        assertFalse(WorkflowCheckpointPolicy.isValidIdentity("com..target", "Submit form"))
        assertFalse(WorkflowCheckpointPolicy.isValidIdentity("com.1target.app", "Submit form"))
        assertFalse(WorkflowCheckpointPolicy.isValidIdentity("com.${"a".repeat(64)}.app", "Submit form"))
    }

    @Test fun acceptsWellFormedCheckpoint() {
        assertTrue(WorkflowCheckpointPolicy.isValid(checkpoint()))
    }

    @Test fun rejectsMalformedPackageAndWorkflowNames() {
        assertFalse(WorkflowCheckpointPolicy.isValid(checkpoint(packageName = "not a package")))
        assertFalse(WorkflowCheckpointPolicy.isValid(checkpoint(workflowName = " ")))
        assertFalse(WorkflowCheckpointPolicy.isValid(checkpoint(workflowName = "x".repeat(121))))
    }

    @Test fun rejectsMalformedWorkflowHash() {
        assertFalse(WorkflowCheckpointPolicy.isValid(checkpoint(workflowHash = "short")))
    }

    @Test fun rejectsOutOfRangeStepIndexesAndCounts() {
        assertFalse(WorkflowCheckpointPolicy.isValid(checkpoint(nextStep = 4)))
        assertFalse(WorkflowCheckpointPolicy.isValid(checkpoint(nextStep = -1)))
        assertFalse(WorkflowCheckpointPolicy.isValid(checkpoint(totalSteps = 101)))
    }

    @Test fun rejectsUnknownStatesAndOversizedRecoveryText() {
        assertFalse(WorkflowCheckpointPolicy.isValid(checkpoint(state = "DONE")))
        assertFalse(WorkflowCheckpointPolicy.isValid(checkpoint(expectedText = "x".repeat(301))))
        assertFalse(WorkflowCheckpointPolicy.isValid(checkpoint(beforeScreenFingerprint = "x".repeat(129))))
    }


    @Test fun rejectsControlCharactersAndMalformedRecoveryFingerprints() {
        assertFalse(WorkflowCheckpointPolicy.isValid(checkpoint(workflowName = "Submit\u202Eform")))
        assertFalse(WorkflowCheckpointPolicy.isValid(checkpoint(workflowName = "Submit\nform")))
        assertFalse(WorkflowCheckpointPolicy.isValid(checkpoint(expectedText = "Saved\u0000")))
        assertFalse(WorkflowCheckpointPolicy.isValid(checkpoint(beforeScreenFingerprint = "not-a-sha")))
        assertFalse(WorkflowCheckpointPolicy.isValid(checkpoint(
            expectedText = "Saved", beforeScreenFingerprint = "", expectedTextAbsentBefore = true
        )))
    }

    @Test fun interruptedRecoveryRejectsBidiAndFormatControls() {
        assertEquals(
            InterruptedStepRecovery.Decision.AMBIGUOUS,
            InterruptedStepRecovery.assess(
                "Payment\u202E complete", listOf("Payment complete"),
                "a".repeat(64), "b".repeat(64), true
            )
        )
        assertEquals(
            InterruptedStepRecovery.Decision.AMBIGUOUS,
            InterruptedStepRecovery.assess(
                "Payment complete", listOf("Payment\u2066 complete"),
                "a".repeat(64), "b".repeat(64), true
            )
        )
    }

    @Test fun acceptsManualAuthenticationWaitCheckpoint() {
        assertTrue(WorkflowCheckpointPolicy.isValid(checkpoint(state = "WAITING_AUTHENTICATION")))
    }

    @Test fun rejectsInvalidTimestamp() {
        assertFalse(WorkflowCheckpointPolicy.isValid(checkpoint(updatedAt = 0L)))
    }

    @Test fun interruptedRecoveryRequiresAWholeVisiblePhrase() {
        assertEquals(
            InterruptedStepRecovery.Decision.VERIFIED_COMPLETE,
            InterruptedStepRecovery.assess(
                "Payment complete", listOf("Order status: Payment complete."),
                "a".repeat(64), "b".repeat(64), true
            )
        )
        assertEquals(
            InterruptedStepRecovery.Decision.AMBIGUOUS,
            InterruptedStepRecovery.assess(
                "OK", listOf("TOKEN"), "a".repeat(64), "b".repeat(64), true
            )
        )
    }

    @Test fun interruptedRecoveryRejectsUnchangedOrUntrustedEvidence() {
        assertEquals(
            InterruptedStepRecovery.Decision.AMBIGUOUS,
            InterruptedStepRecovery.assess(
                "Saved", listOf("Saved"), "a".repeat(64), "a".repeat(64), true
            )
        )
        assertEquals(
            InterruptedStepRecovery.Decision.AMBIGUOUS,
            InterruptedStepRecovery.assess(
                "Saved", listOf("Saved"), "a".repeat(64), "b".repeat(64), false
            )
        )
        assertEquals(
            InterruptedStepRecovery.Decision.AMBIGUOUS,
            InterruptedStepRecovery.assess(
                "Saved", listOf("x".repeat(2_001)), "a".repeat(64), "b".repeat(64), true
            )
        )
    }

    @Test fun interruptedRecoveryRejectsMissingCurrentScreenFingerprint() {
        assertEquals(
            InterruptedStepRecovery.Decision.AMBIGUOUS,
            InterruptedStepRecovery.assess(
                "Payment complete", listOf("Payment complete"),
                "a".repeat(64), "", true
            )
        )
    }

    @Test fun stopPausesOnlyAtVerifiedStepBoundaries() {
        assertEquals(WorkflowStopPolicy.Decision.SAVE_PAUSED, WorkflowStopPolicy.decide("READY"))
        assertEquals(WorkflowStopPolicy.Decision.WAIT_FOR_VERIFICATION, WorkflowStopPolicy.decide("EXECUTING"))
        assertEquals(WorkflowStopPolicy.Decision.KEEP_EXISTING, WorkflowStopPolicy.decide("WAITING_CONFIRMATION"))
        assertEquals(WorkflowStopPolicy.Decision.KEEP_EXISTING, WorkflowStopPolicy.decide("FAILED"))
        assertEquals(WorkflowStopPolicy.Decision.NO_CHECKPOINT, WorkflowStopPolicy.decide(null))
    }
}
