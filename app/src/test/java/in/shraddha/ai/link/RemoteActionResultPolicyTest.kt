package `in`.shraddha.ai.link

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class RemoteActionResultPolicyTest {
    private val peer = "paired-windows-device"
    private val actionId = "0123456789abcdef0123456789abcdef"
    private val kind = "akkps_workflow"


    @Test fun companionEvidenceNeverCountsAsIndependentTargetVerification() {
        val acceptedEvidence = RemoteActionResultPolicy.decide(
            reportedSuccess = true,
            evidenceRequired = true,
            evidenceAccepted = true,
            companionResult = "Browser DOM changed and record ID appeared.",
            reportedOutcome = "SUCCESS",
        )
        assertFalse(acceptedEvidence.success)
        assertEquals("REVIEW_REQUIRED", acceptedEvidence.outcome)
        assertFalse(acceptedEvidence.automaticRetry)
        assertTrue(acceptedEvidence.result.contains("no independent target-application verifier"))

        val missingEvidence = RemoteActionResultPolicy.decide(
            reportedSuccess = true,
            evidenceRequired = true,
            evidenceAccepted = false,
            companionResult = "Action completed.",
            reportedOutcome = "SUCCESS",
        )
        assertFalse(missingEvidence.success)
        assertEquals("REVIEW_REQUIRED", missingEvidence.outcome)
        assertFalse(missingEvidence.automaticRetry)
    }

    @Test fun acceptedAndroidDispatchRemainsUnverifiedAndNeverAutoRetries() {
        val decision = RemoteActionResultPolicy.decide(
            reportedSuccess = false,
            evidenceRequired = false,
            evidenceAccepted = false,
            companionResult = "EXECUTED_UNVERIFIED: Accessibility dispatch accepted.",
            reportedOutcome = "EXECUTED_UNVERIFIED",
        )
        assertFalse(decision.success)
        assertEquals("EXECUTED_UNVERIFIED", decision.outcome)
        assertFalse(decision.automaticRetry)
    }

    @Test fun timeoutIsUncertainAndNeverRequestsAutomaticRetry() {
        val decision = RemoteActionResultPolicy.uncertainTimeout()
        assertFalse(decision.success)
        assertEquals("UNCERTAIN_TIMEOUT", decision.outcome)
        assertFalse(decision.automaticRetry)
        assertTrue(decision.result.contains("Inspect the target application"))
    }

    @Test fun remoteResultsNeverRequestAutomaticRetry() {
        val decision = RemoteActionResultPolicy.decide(
            reportedSuccess = true,
            evidenceRequired = false,
            evidenceAccepted = false,
            companionResult = "Window opened.",
            reportedOutcome = "COMPLETED",
        )
        assertTrue(decision.success)
        assertEquals("COMPLETED", decision.outcome)
        assertFalse(decision.automaticRetry)
    }

    @Test fun visibleChangeWithoutActionSpecificVerificationRemainsUnsuccessful() {
        val decision = RemoteActionResultPolicy.decide(
            reportedSuccess = false,
            evidenceRequired = false,
            evidenceAccepted = false,
            companionResult = "REVIEW_REQUIRED: visible UI changed, but no action-specific postcondition was supplied.",
            reportedOutcome = "REVIEW_REQUIRED"
        )
        assertFalse(decision.success)
        assertEquals("REVIEW_REQUIRED", decision.outcome)
        assertFalse(decision.automaticRetry)
    }

    @Test fun acceptsOnlyExactPeerActionAndKind() {
        assertTrue(RemoteActionResultPolicy.matches(peer, actionId, kind, peer, actionId, kind))
        assertFalse(RemoteActionResultPolicy.matches(peer, actionId, kind, "other-peer", actionId, kind))
        assertFalse(RemoteActionResultPolicy.matches(peer, actionId, kind, peer, "fedcba9876543210fedcba9876543210", kind))
        assertFalse(RemoteActionResultPolicy.matches(peer, actionId, kind, peer, actionId, "open_app"))
    }

    @Test fun resultPayloadMustBindTheSameActionKindAsItsEnvelope() {
        assertTrue(RemoteActionResultPolicy.payloadKindMatches(kind, kind))
        assertFalse(RemoteActionResultPolicy.payloadKindMatches(kind, "open_app"))
        assertFalse(RemoteActionResultPolicy.payloadKindMatches(kind, ""))
        assertFalse(RemoteActionResultPolicy.payloadKindMatches("", kind))
    }

    @Test fun rejectsMalformedIdentifiersAndBlankBindings() {
        assertFalse(RemoteActionResultPolicy.matches(peer, "short", kind, peer, "short", kind))
        assertFalse(RemoteActionResultPolicy.matches("", actionId, kind, peer, actionId, kind))
        assertFalse(RemoteActionResultPolicy.matches(peer, actionId, "", peer, actionId, kind))
    }
    @Test fun resultPayloadKindMustMatchAuthenticatedEnvelopeKind() {
        assertTrue(RemoteActionResultPolicy.payloadKindMatches("akkps_workflow", "akkps_workflow"))
        assertFalse(RemoteActionResultPolicy.payloadKindMatches("akkps_workflow", "open_app"))
        assertFalse(RemoteActionResultPolicy.payloadKindMatches("akkps_workflow", ""))
        assertFalse(RemoteActionResultPolicy.payloadKindMatches("", "akkps_workflow"))
    }

    @Test fun completionAndTimeoutAreOneShotInBothRaceOrders() {
        val completedFirst = RemoteActionCompletion<String>()
        assertTrue(completedFirst.complete("verified"))
        assertEquals("verified", completedFirst.expire())
        assertFalse(completedFirst.complete("late"))
        assertEquals("verified", completedFirst.result)

        val timeoutFirst = RemoteActionCompletion<String>()
        assertNull(timeoutFirst.expire())
        assertFalse(timeoutFirst.complete("late"))
        assertNull(timeoutFirst.result)
        assertEquals(1L, timeoutFirst.completed.count)
    }

    @Test fun acceptedCompletionReleasesWaiterExactlyOnce() {
        val completion = RemoteActionCompletion<String>()
        assertTrue(completion.complete("done"))
        assertTrue(completion.completed.await(10, java.util.concurrent.TimeUnit.MILLISECONDS))
        assertFalse(completion.complete("duplicate"))
        assertEquals("done", completion.result)
    }

}
