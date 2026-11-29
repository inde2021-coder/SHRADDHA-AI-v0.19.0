package com.Lia.assistant.action

import org.junit.Assert.*
import org.junit.Test

class MessageSendApprovalTest {
    private val recipient = "+14155552671"
    private val requestId = "request_1234567890"
    private val body = "Your booking is confirmed."

    @Test fun exactApprovalCanBeConsumedOnlyOnce() {
        val approval = MessageSendApproval.afterExplicitConfirmation("whatsapp", recipient, body, requestId, 10_000L)
        assertTrue(approval.consume("whatsapp", recipient, body, requestId, 11_000L))
        assertFalse(approval.consume("whatsapp", recipient, body, requestId, 11_001L))
    }

    @Test fun approvalCannotBeReusedForChangedRecipientBodyOrChannel() {
        assertFalse(MessageSendApproval.afterExplicitConfirmation("whatsapp", recipient, body, requestId, 10_000L)
            .consume("sms", recipient, body, requestId, 11_000L))
        assertFalse(MessageSendApproval.afterExplicitConfirmation("whatsapp", recipient, body, requestId, 10_000L)
            .consume("whatsapp", "+14155552672", body, requestId, 11_000L))
        assertFalse(MessageSendApproval.afterExplicitConfirmation("whatsapp", recipient, body, requestId, 10_000L)
            .consume("whatsapp", recipient, body + " changed", requestId, 11_000L))
    }

    @Test fun expiredOrFutureApprovalIsRejected() {
        assertFalse(MessageSendApproval.afterExplicitConfirmation("sms", recipient, body, requestId, 10_000L)
            .consume("sms", recipient, body, requestId, 130_001L))
        assertFalse(MessageSendApproval.afterExplicitConfirmation("sms", recipient, body, requestId, 10_000L)
            .consume("sms", recipient, body, requestId, 9_999L))
    }

    @Test fun invalidApprovalInputsAreRejected() {
        assertTrue(runCatching { MessageSendApproval.afterExplicitConfirmation("email", recipient, body, requestId) }.isFailure)
        assertTrue(runCatching { MessageSendApproval.afterExplicitConfirmation("sms", "123", body, requestId) }.isFailure)
        assertTrue(runCatching { MessageSendApproval.afterExplicitConfirmation("sms", recipient, "", requestId) }.isFailure)
    }
}

class MessageRequestIdTest {
    @Test fun exactSameIntentReusesStableIdAcrossReviewReopens() {
        val first = MessageRequestId.forExactMessage("whatsapp", "+919876543210", "नमस्ते")
        val reopened = MessageRequestId.forExactMessage("whatsapp", "+919876543210", "नमस्ते")
        assertEquals(first, reopened)
        assertEquals(64, first.length)
    }

    @Test fun changedChannelRecipientOrBodyGetsDifferentId() {
        val base = MessageRequestId.forExactMessage("whatsapp", "+919876543210", "नमस्ते")
        assertNotEquals(base, MessageRequestId.forExactMessage("sms", "+919876543210", "नमस्ते"))
        assertNotEquals(base, MessageRequestId.forExactMessage("whatsapp", "+919876543211", "नमस्ते"))
        assertNotEquals(base, MessageRequestId.forExactMessage("whatsapp", "+919876543210", "नमस्ते!"))
    }

    @Test fun invalidIntentCannotMintRequestId() {
        assertTrue(runCatching { MessageRequestId.forExactMessage("email", "+919876543210", "Hi") }.isFailure)
        assertTrue(runCatching { MessageRequestId.forExactMessage("sms", "123", "Hi") }.isFailure)
        assertTrue(runCatching { MessageRequestId.forExactMessage("sms", "+919876543210", "") }.isFailure)
    }
}
