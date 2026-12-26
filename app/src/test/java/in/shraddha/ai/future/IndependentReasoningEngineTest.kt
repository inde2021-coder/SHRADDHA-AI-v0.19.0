package `in`.shraddha.ai.future

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class IndependentReasoningEngineTest {
    @Test fun extractsAsciiAndHindiQuotedTargets() {
        assertEquals("Alice", IndependentReasoningEngine.analyze("Send a WhatsApp message to \"Alice\"").target)
        assertEquals("राधा", IndependentReasoningEngine.analyze("संदेश भेजो “राधा”").target)
    }

    @Test fun extractsSingleCharacterTargetAfterPreposition() {
        val result = IndependentReasoningEngine.analyze("Send a message to A")
        assertEquals(IndependentIntent.COMMUNICATION, result.intent)
        assertEquals("A", result.target)
        assertEquals(IndependentDecision.REQUIRE_APPROVAL, result.decision)
    }

    @Test fun communicationWithoutTargetMustClarifyAndNeverPlanExecution() {
        val result = IndependentReasoningEngine.analyze("Send a WhatsApp message")
        assertEquals(IndependentDecision.CLARIFY, result.decision)
        assertNotNull(result.clarification)
        assertTrue(result.plan.isEmpty())
    }

    @Test fun financialAndDestructiveActionsRequireApprovalWhenTargetExists() {
        val payment = IndependentReasoningEngine.analyze("Transfer payment to \"Vendor 1\"")
        assertEquals(IndependentIntent.FINANCE, payment.intent)
        assertEquals(IndependentRisk.CRITICAL, payment.risk)
        assertEquals(IndependentDecision.REQUIRE_APPROVAL, payment.decision)

        val deletion = IndependentReasoningEngine.analyze("Delete \"draft.txt\"")
        assertEquals(IndependentIntent.DESTRUCTIVE_CHANGE, deletion.intent)
        assertEquals(IndependentRisk.CRITICAL, deletion.risk)
        assertEquals(IndependentDecision.REQUIRE_APPROVAL, deletion.decision)
    }

    @Test fun sensitiveCredentialRequestsAreRefused() {
        val result = IndependentReasoningEngine.analyze("Enter my OTP 123456")
        assertEquals(IndependentDecision.REFUSE, result.decision)
        assertTrue(result.plan.isEmpty())
    }

    @Test fun rejectsBlankAndOversizedGoals() {
        assertThrows(IllegalArgumentException::class.java) { IndependentReasoningEngine.analyze("  ") }
        assertThrows(IllegalArgumentException::class.java) {
            IndependentReasoningEngine.analyze("x".repeat(4_001))
        }
    }

    @Test fun planDependenciesReferenceEarlierStepsOnly() {
        val result = IndependentReasoningEngine.analyze("Write a project proposal")
        assertEquals(IndependentIntent.WRITING, result.intent)
        val seen = mutableSetOf<String>()
        result.plan.forEach { step ->
            assertFalse(step.id in seen)
            assertTrue(step.dependsOn.all { it in seen })
            seen += step.id
        }
        assertNull(result.clarification)
    }
    @Test fun targetExtractionStopsBeforeTrailingInstructionWords() {
        assertEquals("Alice", IndependentReasoningEngine.analyze("Send a WhatsApp message to Alice tomorrow").target)
        assertEquals("Team A", IndependentReasoningEngine.analyze("Send an update to Team A please").target)
    }

    @Test fun messagingChannelIsNotMistakenForARecipient() {
        val result = IndependentReasoningEngine.analyze("Send a WhatsApp message on WhatsApp")
        assertEquals(IndependentIntent.COMMUNICATION, result.intent)
        assertNull(result.target)
        assertEquals(IndependentDecision.CLARIFY, result.decision)
    }

    @Test fun multipleMessageRecipientsRequireClarification() {
        val result = IndependentReasoningEngine.analyze("Send a WhatsApp message to Alice and Bob saying hello")
        assertEquals(IndependentIntent.COMMUNICATION, result.intent)
        assertEquals(IndependentDecision.CLARIFY, result.decision)
        assertTrue(result.clarification.orEmpty().contains("multiple recipients"))
    }

    @Test fun hindiMultipleRecipientsRequireClarification() {
        val result = IndependentReasoningEngine.analyze("राधा और मोहन को WhatsApp संदेश भेजो")
        assertEquals(IndependentIntent.COMMUNICATION, result.intent)
        assertEquals(IndependentDecision.CLARIFY, result.decision)
    }

    @Test fun instructionConjunctionIsNotMistakenForASecondRecipient() {
        val result = IndependentReasoningEngine.analyze("Send a WhatsApp message to Alice and include thanks")
        assertEquals(IndependentDecision.REQUIRE_APPROVAL, result.decision)
        assertEquals("Alice", result.target)
    }

    @Test fun unquotedFullNameStopsBeforeMessageBody() {
        val result = IndependentReasoningEngine.analyze("Send WhatsApp message to Rahul Patel saying hello")
        assertEquals("Rahul Patel", result.target)
    }

    @Test fun extractsUnquotedHindiRecipientBeforePostposition() {
        val result = IndependentReasoningEngine.analyze("राधा को WhatsApp संदेश भेजो")
        assertEquals(IndependentIntent.COMMUNICATION, result.intent)
        assertEquals("राधा", result.target)
        assertEquals(IndependentDecision.REQUIRE_APPROVAL, result.decision)
    }

}
