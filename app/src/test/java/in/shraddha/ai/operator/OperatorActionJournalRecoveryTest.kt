package `in`.shraddha.ai.operator

import org.junit.Assert.assertEquals
import org.junit.Test

class OperatorActionJournalRecoveryTest {
    private fun assess(target: String) = OperatorActionJournal.assess(
        expectedPackage = "com.example.social",
        beforeFingerprint = "before-fingerprint",
        expectedText = "Hello Rahul",
        expectedTextAbsentBefore = true,
        currentPackage = "com.example.social",
        currentFingerprint = "after-fingerprint",
        actionTarget = target,
        visibleText = listOf("Hello Rahul")
    )

    @Test fun uncertainSendRequiresManualInspectionEvenWhenTextAppears() {
        assertEquals(
            OperatorActionJournal.Recovery.REVIEW_REQUIRED,
            assess("Send message")
        )
    }

    @Test fun uncertainLikeFollowShareAndCommentRequireManualInspection() {
        listOf("Like", "Follow", "Share", "Forward", "Comment", "Submit", "Publish", "Pay", "Delete").forEach { target ->
            assertEquals(
                "target=$target",
                OperatorActionJournal.Recovery.REVIEW_REQUIRED,
                assess(target)
            )
        }
    }

    @Test fun MarathiSendShareAndPaymentActionsAlwaysRequireManualInspection() {
        listOf("पाठवा", "सामायिक करा", "पेमेंट", "भरणा", "खरेदी", "हटवा", "मिटवा").forEach { target ->
            assertEquals(
                "target=$target",
                OperatorActionJournal.Recovery.REVIEW_REQUIRED,
                assess(target)
            )
        }
    }

    @Test fun ordinaryNavigationCanStillUseConservativeScreenRecovery() {
        assertEquals(
            OperatorActionJournal.Recovery.VERIFIED_COMPLETE,
            assess("Open search")
        )
    }
}
