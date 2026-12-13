package `in`.shraddha.ai.brain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeAssistantGatewayMatterTest {
    @Test fun supportedHomeAssistantDomainsAreBounded() {
        assertTrue(HomeAssistantGateway.isSupportedEntityDomain("light"))
        assertTrue(HomeAssistantGateway.isSupportedEntityDomain("switch"))
        assertTrue(HomeAssistantGateway.isSupportedEntityDomain("sensor"))
        assertFalse(HomeAssistantGateway.isSupportedEntityDomain("lock"))
        assertFalse(HomeAssistantGateway.isSupportedEntityDomain("script"))
        assertFalse(HomeAssistantGateway.isSupportedEntityDomain("automation"))
    }

    @Test fun homeAssistantConnectionRequiresHttpsAndRootUrl() {
        assertTrue(runCatching { HomeAssistantGateway.normalizeBaseUrl("https://home.example.com/") }.isSuccess)
        assertFalse(runCatching { HomeAssistantGateway.normalizeBaseUrl("http://home.example.com") }.isSuccess)
        assertFalse(runCatching { HomeAssistantGateway.normalizeBaseUrl("https://user:pass@home.example.com") }.isSuccess)
        assertFalse(runCatching { HomeAssistantGateway.normalizeBaseUrl("https://home.example.com/api") }.isSuccess)
        assertFalse(runCatching { HomeAssistantGateway.normalizeBaseUrl("https://home.example.com?token=x") }.isSuccess)
    }
}
