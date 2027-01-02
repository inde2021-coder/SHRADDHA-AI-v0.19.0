package com.Lia.assistant.voice

import org.junit.Assert.assertTrue
import org.junit.Test

class ChatErrorLocalizerTest {
    @Test fun hindiQuotaErrorIsActionableAndLocalized() {
        val message = ChatErrorLocalizer.localize("Gemini rate limit or quota reached (HTTP 429).", false)
        assertTrue(message.contains("quota"))
        assertTrue(message.contains("कुछ समय बाद"))
    }

    @Test fun hindiNetworkErrorSuggestsCheckingConnection() {
        val message = ChatErrorLocalizer.localize("Couldn't reach Gemini after 3 attempts.", false)
        assertTrue(message.contains("Internet connection"))
    }

    @Test fun hindiConsentErrorClearlyConfirmsNoUpload() {
        val message = ChatErrorLocalizer.localize("Online AI is disabled. Your content was not sent to a provider.", false)
        assertTrue(message.contains("आपका संदेश किसी provider को नहीं भेजा गया"))
    }

    @Test fun englishErrorRetainsUsefulProviderDiagnostic() {
        val message = ChatErrorLocalizer.localize("Gemini request failed (HTTP 400): invalid request", true)
        assertTrue(message.contains("HTTP 400"))
        assertTrue(message.contains("model configuration"))
    }

    @Test fun unknownHindiErrorKeepsTechnicalDetail() {
        val message = ChatErrorLocalizer.localize("Unexpected decoder state", false)
        assertTrue(message.contains("तकनीकी जानकारी"))
        assertTrue(message.contains("Unexpected decoder state"))
    }
}
