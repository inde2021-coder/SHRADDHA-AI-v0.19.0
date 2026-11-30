package `in`.shraddha.ai.future

import org.junit.Assert.*
import org.junit.Test

class IndependentReasoningEngineTest {
    @Test fun extractsAsciiQuotedCommunicationTargetAndRequiresApproval() {
        val result = IndependentReasoningEngine.analyze("""Send WhatsApp message to "Rahul" saying hello""")

        assertEquals(IndependentIntent.COMMUNICATION, result.intent)
        assertEquals("Rahul", result.target)
        assertEquals(IndependentRisk.HIGH, result.risk)
        assertEquals(IndependentDecision.REQUIRE_APPROVAL, result.decision)
    }

    @Test fun extractsCurlyQuotedTarget() {
        val result = IndependentReasoningEngine.analyze("Send an email to “Priya”")

        assertEquals("Priya", result.target)
        assertEquals(IndependentIntent.COMMUNICATION, result.intent)
    }

    @Test fun asksForRecipientWhenCommunicationTargetIsMissing() {
        val result = IndependentReasoningEngine.analyze("Send a WhatsApp message")

        assertEquals(IndependentIntent.COMMUNICATION, result.intent)
        assertEquals(IndependentDecision.CLARIFY, result.decision)
        assertNotNull(result.clarification)
        assertTrue(result.plan.isEmpty())
    }

    @Test fun destructiveActionsAreCriticalAndRequireApproval() {
        val result = IndependentReasoningEngine.analyze("""Delete file "report.pdf"""")

        assertEquals(IndependentIntent.DESTRUCTIVE_CHANGE, result.intent)
        assertEquals(IndependentRisk.CRITICAL, result.risk)
        assertEquals(IndependentDecision.REQUIRE_APPROVAL, result.decision)
        assertEquals("report.pdf", result.target)
    }

    @Test fun sensitiveCredentialRequestsAreRefused() {
        val result = IndependentReasoningEngine.analyze("Enter my password into the website")

        assertEquals(IndependentDecision.REFUSE, result.decision)
        assertTrue(result.plan.isEmpty())
    }

    @Test fun vagueContinuationRequestsClarification() {
        val result = IndependentReasoningEngine.analyze("continue")

        assertEquals(IndependentDecision.CLARIFY, result.decision)
        assertTrue(result.plan.isEmpty())
    }

    @Test fun rejectsBlankAndOversizedGoals() {
        try {
            IndependentReasoningEngine.analyze("  ")
            fail("Blank goals must be rejected")
        } catch (_: IllegalArgumentException) { }

        try {
            IndependentReasoningEngine.analyze("x".repeat(4_001))
            fail("Oversized goals must be rejected")
        } catch (_: IllegalArgumentException) { }
    }
    @Test fun unquotedRecipientExtractionStopsBeforeTheMessageBody() {
        val singleName = IndependentReasoningEngine.analyze("Send WhatsApp message to Rahul saying hello")
        assertEquals("Rahul", singleName.target)

        val fullName = IndependentReasoningEngine.analyze("Send WhatsApp message to Rahul Patel saying hello")
        assertEquals("Rahul Patel", fullName.target)
    }

    @Test fun messagingChannelIsNotMistakenForARecipient() {
        val result = IndependentReasoningEngine.analyze("Send a WhatsApp message on WhatsApp")
        assertEquals(IndependentIntent.COMMUNICATION, result.intent)
        assertNull(result.target)
        assertEquals(IndependentDecision.CLARIFY, result.decision)
    }

}
