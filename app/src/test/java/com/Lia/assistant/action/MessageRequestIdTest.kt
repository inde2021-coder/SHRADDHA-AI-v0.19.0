package com.Lia.assistant.action

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageRequestIdTest {
    @Test fun identicalMessageIntentHasStableIdAcrossReviewReopens() {
        val first = MessageRequestId.forExactMessage("sms", "+919876543210", "नमस्ते")
        val reopened = MessageRequestId.forExactMessage("sms", "+919876543210", "नमस्ते")
        assertEquals(first, reopened)
        assertEquals(64, first.length)
        assertTrue(first.matches(Regex("^[a-f0-9]{64}$")))
    }

    @Test fun channelRecipientOrBodyChangeProducesDifferentId() {
        val baseline = MessageRequestId.forExactMessage("sms", "+919876543210", "Hello")
        assertNotEquals(baseline, MessageRequestId.forExactMessage("whatsapp", "+919876543210", "Hello"))
        assertNotEquals(baseline, MessageRequestId.forExactMessage("sms", "+919876543211", "Hello"))
        assertNotEquals(baseline, MessageRequestId.forExactMessage("sms", "+919876543210", "Hello!"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidChannel() {
        MessageRequestId.forExactMessage("telegram", "+919876543210", "Hello")
    }
}
