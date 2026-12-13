package `in`.shraddha.ai.operator

import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OperatorConfirmationTest {
    private val step = OperatorStep(
        action = OperatorActionType.CLICK_TEXT,
        target = "Send",
        value = "hello",
        expectedVisibleText = "Sent"
    )

    @Test fun approvalIsBoundToExactStep() {
        val grant = OperatorConfirmation.afterExplicitUserApproval(step, 1_000L)
        assertFalse(grant.consume(step.copy(target = "Delete"), 1_001L))
        assertTrue(grant.consume(step, 1_001L))
    }

    @Test fun approvalIsBoundToRecipientMessageAuthorizationAndPlatform() {
        val original = step.copy(
            explicitlyAuthorizedByUser = true,
            requiredContextText = "Rahul",
            expectedMessageText = "hello",
            preferredPlatform = UniversalCommandPlatform.ANDROID_ACCESSIBILITY
        )
        val changedSteps = listOf(
            original.copy(explicitlyAuthorizedByUser = false),
            original.copy(requiredContextText = "Sita"),
            original.copy(expectedMessageText = "different message"),
            original.copy(preferredPlatform = UniversalCommandPlatform.WINDOWS_COMPANION),
            original.copy(expectedVisibleText = "Delivered elsewhere"),
            original.copy(requiresConfirmation = true)
        )
        changedSteps.forEach { changed ->
            val grant = OperatorConfirmation.afterExplicitUserApproval(original, 1_000L)
            assertFalse("approval must not transfer to changed step: $changed", grant.consume(changed, 1_001L))
            assertTrue("failed mismatch must not consume original approval", grant.consume(original, 1_001L))
        }
    }

    @Test fun approvalExpiresAfterThirtySeconds() {
        val grant = OperatorConfirmation.afterExplicitUserApproval(step, 1_000L)
        assertFalse(grant.consume(step, 31_001L))
    }

    @Test fun approvalRejectsElapsedTimeSubtractionOverflow() {
        val grant = OperatorConfirmation.afterExplicitUserApproval(step, Long.MAX_VALUE)
        assertFalse(grant.consume(step, Long.MIN_VALUE))
    }

    @Test fun approvalCannotBeReplayed() {
        val grant = OperatorConfirmation.afterExplicitUserApproval(step, 1_000L)
        assertTrue(grant.consume(step, 1_001L))
        assertFalse(grant.consume(step, 1_002L))
    }

    @Test fun approvalCannotBeUsedBeforeIssueTime() {
        val grant = OperatorConfirmation.afterExplicitUserApproval(step, 1_000L)
        assertFalse(grant.consume(step, 999L))
    }
    @Test fun approvalRejectsHiddenUnicodeFormatControls() {
        assertThrows(IllegalArgumentException::class.java) { OperatorConfirmation.afterExplicitUserApproval(step.copy(target = "Se\u202End"), 1_000L) }
        assertThrows(IllegalArgumentException::class.java) { OperatorConfirmation.afterExplicitUserApproval(step.copy(value = "hello\u2066world"), 1_000L) }
        assertThrows(IllegalArgumentException::class.java) { OperatorConfirmation.afterExplicitUserApproval(step.copy(target = "Send\u0085"), 1_000L) }
    }

}
