package `in`.shraddha.ai.operator

import org.junit.Assert.assertEquals
import org.junit.Test

class OperatorActionJournalRecoveryTest {
    private fun assess(target: String) = OperatorActionJournal.assess(
        expectedPackage = "com.example.social",
        beforeFingerprint = "a".repeat(64),
        expectedText = "Hello Rahul",
        expectedTextAbsentBefore = true,
        currentPackage = "com.example.social",
        currentFingerprint = "b".repeat(64),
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


    @Test fun shortPostconditionsRequireWholePhraseBoundaries() {
        assertEquals(
            OperatorActionJournal.Recovery.REVIEW_REQUIRED,
            OperatorActionJournal.assess(
                expectedPackage = "com.example.social",
                beforeFingerprint = "a".repeat(64),
                expectedText = "OK",
                expectedTextAbsentBefore = true,
                currentPackage = "com.example.social",
                currentFingerprint = "b".repeat(64),
                actionTarget = "Open search",
                visibleText = listOf("TOKEN")
            )
        )
    }

    @Test fun malformedAndroidPackageSegmentsCannotVerifyRecovery() {
        listOf("com.1example.social", "com.${"a".repeat(64)}.social", "com..social").forEach { packageName ->
            assertEquals(
                packageName,
                OperatorActionJournal.Recovery.REVIEW_REQUIRED,
                OperatorActionJournal.assess(
                    expectedPackage = packageName,
                    beforeFingerprint = "a".repeat(64),
                    expectedText = "Saved",
                    expectedTextAbsentBefore = true,
                    currentPackage = packageName,
                    currentFingerprint = "b".repeat(64),
                    actionTarget = "Open search",
                    visibleText = listOf("Saved")
                )
            )
        }
    }

    @Test fun malformedFingerprintsAndControlTextCannotVerifyRecovery() {
        assertEquals(
            OperatorActionJournal.Recovery.REVIEW_REQUIRED,
            OperatorActionJournal.assess(
                expectedPackage = "com.example.social",
                beforeFingerprint = "before",
                expectedText = "Saved",
                expectedTextAbsentBefore = true,
                currentPackage = "com.example.social",
                currentFingerprint = "after",
                actionTarget = "Open search",
                visibleText = listOf("Saved")
            )
        )
        assertEquals(
            OperatorActionJournal.Recovery.REVIEW_REQUIRED,
            OperatorActionJournal.assess(
                expectedPackage = "com.example.social",
                beforeFingerprint = "a".repeat(64),
                expectedText = "Saved",
                expectedTextAbsentBefore = true,
                currentPackage = "com.example.social",
                currentFingerprint = "b".repeat(64),
                actionTarget = "Open search",
                visibleText = listOf("Saved\u202E")
            )
        )
    }

    @Test fun ordinaryNavigationCanStillUseConservativeScreenRecovery() {
        assertEquals(
            OperatorActionJournal.Recovery.VERIFIED_COMPLETE,
            assess("Open search")
        )
    }
}
