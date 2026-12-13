package com.Lia.assistant.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceGatewaySettingsCatalogTest {
    @Test
    fun defaultGatewayUrlPointsToTheSharedProductionRelayOverHttps() {
        assertEquals("https://shraddha-ai-secure-relay-2bvz.onrender.com", VoiceGatewaySettings.DEFAULT_BASE_URL)
        assertTrue(VoiceGatewaySettings.DEFAULT_BASE_URL.startsWith("https://"))
    }

    @Test
    fun parsesConfiguredProvidersAndExactServerModelNames() {
        val catalog = VoiceGatewaySettings.parseProviderCatalog(
            """{"providers":{"gemini":true,"openai":true,"anthropic":true,"groq":false,"perplexity":true},"catalog":[{"name":"gemini","configured":true,"model":"gemini-3.8-flash"},{"name":"openai","configured":true,"model":"gpt-4.1-mini"},{"name":"anthropic","configured":true,"model":"claude-sonnet-5"},{"name":"perplexity","configured":true,"model":"sonar"}]}"""
        )
        assertEquals(setOf("GEMINI", "OPENAI", "CLAUDE", "PERPLEXITY"), catalog.providers)
        assertEquals("gemini-3.8-flash", catalog.models["gemini"])
        assertEquals("gpt-4.1-mini", catalog.models["openai"])
        assertEquals("claude-sonnet-5", catalog.models["anthropic"])
        assertEquals("sonar", catalog.models["perplexity"])
        assertNull(catalog.models["groq"])
    }

    @Test
    fun rejectsMalformedProviderCatalog() {
        assertThrows(IllegalStateException::class.java) {
            VoiceGatewaySettings.parseProviderCatalog("""{"catalog":[]}""")
        }
    }

    @Test
    fun ignoresBlankAndOversizedModelIdentifiers() {
        val catalog = VoiceGatewaySettings.parseProviderCatalog(
            """{"providers":{"gemini":true},"catalog":[{"name":"gemini","model":""},{"name":"openai","model":"xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx"},{"name":"unknown","model":"model-x"}]}"""
        )
        assertEquals(emptyMap<String, String>(), catalog.models)
    }
    @Test
    fun missingKeystoreKeyCannotReplaceExistingEncryptedGatewaySettings() {
        VoiceGatewaySettings.requireFreshKeyAllowed(hasCiphertext = false, hasIv = false)
        assertThrows(IllegalArgumentException::class.java) {
            VoiceGatewaySettings.requireFreshKeyAllowed(hasCiphertext = true, hasIv = false)
        }
        assertThrows(IllegalArgumentException::class.java) {
            VoiceGatewaySettings.requireFreshKeyAllowed(hasCiphertext = false, hasIv = true)
        }
        assertThrows(IllegalArgumentException::class.java) {
            VoiceGatewaySettings.requireFreshKeyAllowed(hasCiphertext = true, hasIv = true)
        }
    }

}
