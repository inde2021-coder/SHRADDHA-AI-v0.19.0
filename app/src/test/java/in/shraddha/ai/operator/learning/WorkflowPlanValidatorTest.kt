package `in`.shraddha.ai.operator.learning

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkflowPlanValidatorTest {
    private fun step(
        id: String = "step-1",
        action: String = "CLICK",
        role: String = "button",
        label: String = "Save",
        input: String = "",
        expected: String = "Saved",
        scrollDirection: String = "DOWN",
        swipeDirection: String = "UP"
    ) = LearnedStep(
        id = id,
        action = action,
        targetRole = role,
        targetLabel = label,
        inputTemplate = input,
        expectedText = expected,
        scrollDirection = scrollDirection,
        swipeDirection = swipeDirection
    )

    @Test fun acceptsSupportedPlanWithExplicitTargets() {
        val result = WorkflowPlanValidator.validate(
            "com.example.crm", "Save customer",
            listOf(step(), step("step-2", "BACK", "", "", expected = "Previous screen")),
            emptyMap()
        )
        assertTrue(result.valid)
    }

    @Test fun acceptsLongClickOnlyAsAnExplicitTargetedStep() {
        val result = WorkflowPlanValidator.validate(
            "com.example.crm", "Open context menu",
            listOf(step(action = "LONG_CLICK", role = "button", label = "More options")),
            emptyMap()
        )
        assertTrue(result.valid)
    }

    @Test fun rejectsUnknownActionBeforeExecution() {
        val result = WorkflowPlanValidator.validate(
            "com.example.crm", "Unknown action",
            listOf(step(action = "RUN_SHELL")), emptyMap()
        )
        assertFalse(result.valid)
    }

    @Test fun rejectsInteractiveActionWithoutTarget() {
        val result = WorkflowPlanValidator.validate(
            "com.example.crm", "Untargeted click",
            listOf(step(role = "", label = "")), emptyMap()
        )
        assertFalse(result.valid)
    }

    @Test fun rejectsDuplicateStepIds() {
        val result = WorkflowPlanValidator.validate(
            "com.example.crm", "Duplicate IDs",
            listOf(step(id = "same"), step(id = "same", action = "BACK", role = "", label = "")),
            emptyMap()
        )
        assertFalse(result.valid)
    }

    @Test fun blocksSensitiveInputInLaterStepBeforeAnyStepCanRun() {
        val result = WorkflowPlanValidator.validate(
            "com.example.crm", "Two step plan",
            listOf(
                step(),
                step(id = "step-2", action = "TYPE", role = "input", label = "OTP", input = "otp")
            ),
            mapOf("otp" to "123456")
        )
        assertFalse(result.valid)
    }

    @Test fun rejectsStepWithoutObservablePostcondition() {
        val result = WorkflowPlanValidator.validate(
            "com.example.crm", "Unverifiable navigation",
            listOf(step(action = "BACK", role = "", label = "", expected = "")), emptyMap()
        )
        assertFalse(result.valid)
    }

    @Test fun rejectsMalformedPackageIdentity() {
        val result = WorkflowPlanValidator.validate(
            "not a package", "Save customer", listOf(step()), emptyMap()
        )
        assertFalse(result.valid)
    }
    @Test fun acceptsBothExplicitScrollDirections() {
        val down = WorkflowPlanValidator.validate(
            "com.example.crm", "Scroll down",
            listOf(step(action = "SCROLL", role = "label", label = "", scrollDirection = "DOWN")),
            emptyMap()
        )
        val up = WorkflowPlanValidator.validate(
            "com.example.crm", "Scroll up",
            listOf(step(action = "SCROLL", role = "label", label = "", scrollDirection = "UP")),
            emptyMap()
        )
        assertTrue(down.valid)
        assertTrue(up.valid)
    }

    @Test fun acceptsAllFourSwipeDirections() {
        listOf("UP", "DOWN", "LEFT", "RIGHT").forEach { direction ->
            val result = WorkflowPlanValidator.validate(
                "com.example.crm", "Swipe $direction",
                listOf(step(action = "SWIPE", role = "", label = "", swipeDirection = direction)),
                emptyMap()
            )
            assertTrue(result.valid)
        }
    }

    @Test fun rejectsUnknownSwipeDirection() {
        val result = WorkflowPlanValidator.validate(
            "com.example.crm", "Invalid swipe",
            listOf(step(action = "SWIPE", role = "", label = "", swipeDirection = "DIAGONAL")),
            emptyMap()
        )
        assertFalse(result.valid)
    }

    @Test fun rejectsUnknownScrollDirection() {
        val result = WorkflowPlanValidator.validate(
            "com.example.crm", "Invalid scroll",
            listOf(step(action = "SCROLL", role = "label", label = "", scrollDirection = "SIDEWAYS")),
            emptyMap()
        )
        assertFalse(result.valid)
    }

}
