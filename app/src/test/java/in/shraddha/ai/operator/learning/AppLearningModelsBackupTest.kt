package `in`.shraddha.ai.operator.learning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLearningModelsBackupTest {
    @Test
    fun learnedProfileRoundTripsThroughPortableJson() {
        val original = AppTrainingProfile(
            packageName = "com.example.target",
            displayName = "Example App",
            version = 2,
            updatedAt = 1_800_000_000_000L,
            anchors = listOf(
                SemanticAnchor(
                    role = "button",
                    label = "Submit",
                    resourceId = "com.example.target:id/submit",
                    packageName = "com.example.target",
                    confidence = 0.95f
                )
            ),
            workflows = mapOf(
                "Open settings" to listOf(
                    LearnedStep(
                        id = "step-001",
                        action = "tap",
                        targetRole = "button",
                        targetLabel = "Settings",
                        expectedText = "Settings"
                    ),
                    LearnedStep(
                        id = "step-002", action = "SCROLL", expectedText = "Previous section",
                        scrollDirection = "UP"
                    )
                )
            ),
            notes = "User-approved profile"
        )

        val restored = AppTrainingProfile.fromJson(original.toJson())

        assertEquals(original.packageName, restored.packageName)
        assertEquals(original.displayName, restored.displayName)
        assertEquals(original.version, restored.version)
        assertEquals(original.anchors, restored.anchors)
        assertEquals(original.workflows, restored.workflows)
        assertEquals(original.notes, restored.notes)
    }

    @Test
    fun legacyLearnedScrollStepDefaultsToDownAndNewDirectionRoundTrips() {
        val legacy = LearnedStep.fromJson(
            org.json.JSONObject().put("id", "legacy-scroll").put("action", "SCROLL")
        )
        assertEquals("DOWN", legacy.scrollDirection)

        val saved = LearnedStep(action = "SCROLL", expectedText = "Top section", scrollDirection = "UP")
        val restored = LearnedStep.fromJson(saved.toJson())
        assertEquals("UP", restored.scrollDirection)
        val swipe = LearnedStep(action = "SWIPE", expectedText = "Next screen", swipeDirection = "LEFT")
        val restoredSwipe = LearnedStep.fromJson(swipe.toJson())
        assertEquals("LEFT", restoredSwipe.swipeDirection)
    }

    @Test
    fun legacyProfileWithoutTimestampGetsAValidRecoveryTimestamp() {
        val legacy = AppTrainingProfile.fromJson(
            org.json.JSONObject()
                .put("packageName", "com.example.legacy")
                .put("displayName", "Legacy App")
        )

        assertTrue(legacy.updatedAt > 0L)
    }

    @Test
    fun workflowRestoreIsDataOnlyAndDoesNotRunActions() {
        val restored = AppTrainingProfile.fromJson(
            AppTrainingProfile(
                packageName = "com.example.target",
                displayName = "Example",
                workflows = mapOf("Send form" to listOf(
                    LearnedStep(action = "tap", targetLabel = "Submit", destructive = true)
                ))
            ).toJson()
        )

        assertTrue(restored.workflows.containsKey("Send form"))
        assertTrue(restored.workflows.getValue("Send form").single().destructive)
    }
}
