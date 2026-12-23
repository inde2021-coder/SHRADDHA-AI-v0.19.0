package com.Lia.assistant.action

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsAppMessageLinkTest {
    @Test fun buildsOfficialPersonalWhatsAppLinkWithExactInternationalRecipient() {
        assertEquals(
            "https://wa.me/919876543210?text=Namaste%20ji",
            WhatsAppMessageLink.build("+919876543210", "Namaste ji")
        )
    }

    @Test fun safelyEncodesHindiAndReservedMessageCharacters() {
        val link = WhatsAppMessageLink.build("+919876543210", "नमस्ते & hello + 1")
        assertTrue(link.startsWith("https://wa.me/919876543210?text="))
        assertTrue(link.contains("%E0%A4%A8"))
        assertTrue(link.contains("%26"))
        assertTrue(link.contains("%2B"))
        assertTrue(!link.contains(" "))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidRecipient() {
        WhatsAppMessageLink.build("919876543210", "Hello")
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsBlankMessage() {
        WhatsAppMessageLink.build("+919876543210", "  ")
    }
}
