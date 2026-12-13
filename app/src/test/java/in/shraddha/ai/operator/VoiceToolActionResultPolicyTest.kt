package `in`.shraddha.ai.operator

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceToolActionResultPolicyTest {
    @Test
    fun userGatedAndNonDispatchResultsAreRecordedWithoutManualRecovery() {
        listOf(
            "needs_user_action",
            "confirmation_required",
            "needs_clarification",
            "unsupported",
            "blocked",
            "draft"
        ).forEach { status ->
            assertEquals(status, "RESULT_RECORDED", VoiceToolActionResultPolicy.journalState(status))
        }
        assertEquals(
            "RESULT_RECORDED",
            VoiceToolActionResultPolicy.journalState("success", "list_paired_devices", "")
        )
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
    fun legacyQueuedAndAmbiguousRecordsAreMigratedToUncertain() {
        listOf("queued", "error", "failed", "verification_pending").forEach { status ->
            assertEquals(
                status,
                "UNCERTAIN",
                VoiceToolActionResultPolicy.normalizeStoredState("RESULT_RECORDED", status)
            )
        }
        assertEquals(
            "RESULT_RECORDED",
            VoiceToolActionResultPolicy.normalizeStoredState("RESULT_RECORDED", "success")
        )
        assertEquals(
            "MANUALLY_VERIFIED",
            VoiceToolActionResultPolicy.normalizeStoredState("MANUALLY_VERIFIED", "success")
        )
    }

    @Test
    fun resultStatusMatchingIsCaseInsensitive() {
        assertEquals("UNCERTAIN", VoiceToolActionResultPolicy.journalState("success"))
        assertEquals("UNCERTAIN", VoiceToolActionResultPolicy.journalState("QUEUED"))
        assertEquals("UNCERTAIN", VoiceToolActionResultPolicy.journalState("SUCCESS", "execute_social_media_task", "social_post_published"))
        assertEquals("RESULT_RECORDED", VoiceToolActionResultPolicy.journalState("SUCCESS", "read_screen", "screen_read"))
        assertEquals(true, VoiceToolActionResultPolicy.requiresManualVerification("success", "execute_social_media_task", "social_post_published"))
    }
}
