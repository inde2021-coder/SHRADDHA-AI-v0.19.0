package `in`.shraddha.ai.operator

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceToolActionResultPolicyTest {
    @Test
    fun successfulAndUserGatedResultsAreRecordedWithoutManualRecovery() {
        listOf(
            "success",
            "needs_user_action",
            "confirmation_required",
            "needs_clarification"
        ).forEach { status ->
            assertEquals(status, "RESULT_RECORDED", VoiceToolActionResultPolicy.journalState(status))
        }
    }

    @Test
    fun queuedAndAmbiguousResultsRemainUncertainForManualReconciliation() {
        listOf(
            "queued",
            "error",
            "failed",
            "verification_pending",
            "unknown",
            ""
        ).forEach { status ->
            assertEquals(status, "UNCERTAIN", VoiceToolActionResultPolicy.journalState(status))
        }
    }

    @Test
    fun resultStatusMatchingIsCaseInsensitive() {
        assertEquals("UNCERTAIN", VoiceToolActionResultPolicy.journalState("QUEUED"))
        assertEquals("RESULT_RECORDED", VoiceToolActionResultPolicy.journalState("SUCCESS"))
    }
}
