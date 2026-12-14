package `in`.shraddha.ai.link

import `in`.shraddha.ai.test.SandboxOnlyTestGuard
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import `in`.shraddha.ai.future.OnlineAiConsent
import `in`.shraddha.ai.future.ProactiveReturnConsent
import `in`.shraddha.ai.future.ProactiveConversationHandoff
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DeviceLinkManagerConsentInstrumentedTest {
    @Before fun requireSandboxEmulator() = SandboxOnlyTestGuard.requireVirtualAndroidDevice()
    @Test
    fun proactiveReturnConsentDefaultsOffAndCanBeRevoked() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("shraddha_proactive_return", Context.MODE_PRIVATE)
        val hadValue = prefs.contains("notifications_enabled")
        val previous = prefs.getBoolean("notifications_enabled", false)
        try {
            prefs.edit().remove("notifications_enabled").commit()
            assertTrue(!ProactiveReturnConsent.isEnabled(context))

            ProactiveReturnConsent.setEnabled(context, true)
            assertTrue(ProactiveReturnConsent.isEnabled(context))

            ProactiveReturnConsent.setEnabled(context, false)
            assertTrue(!ProactiveReturnConsent.isEnabled(context))
        } finally {
            if (hadValue) prefs.edit().putBoolean("notifications_enabled", previous).commit()
            else prefs.edit().remove("notifications_enabled").commit()
        }
    }

    @Test
    fun proactiveConversationHandoffIsOneShotAndNeverAutoSends() {
        assertTrue(ProactiveConversationHandoff.offer("Please continue the desktop task"))
        assertTrue(ProactiveConversationHandoff.consume() == "Please continue the desktop task")
        assertTrue(ProactiveConversationHandoff.consume() == null)
        assertTrue(!ProactiveConversationHandoff.offer(" ".repeat(3)))
        assertTrue(!ProactiveConversationHandoff.offer("x".repeat(1_201)))
    }

    @Test
    fun everyLegacyCloudAiEntryPointFailsBeforeNetworkWhenConsentIsOff() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val previous = OnlineAiConsent.isAllowed(context)
        DeviceLinkManager.initialize(context)
        try {
            assertTrue(OnlineAiConsent.setAllowed(context, false))

            fun expectBlocked(name: String, request: ((Result<String>) -> Unit) -> Unit) {
                var result: Result<String>? = null
                request { result = it }
                val failure = result?.exceptionOrNull()
                assertNotNull("$name must fail synchronously while consent is off", failure)
                assertTrue(
                    "$name must be rejected by the global consent gate",
                    failure?.message.orEmpty().contains("Online AI permission is off")
                )
            }

            expectBlocked("legacy chat") {
                DeviceLinkManager.askChat("https://example.invalid", "token", "GEMINI", "private prompt", it)
            }
            expectBlocked("provider status") {
                DeviceLinkManager.providerStatus("https://example.invalid", "token", it)
            }
            expectBlocked("summarize") {
                DeviceLinkManager.summarize("https://example.invalid", "token", "gemini", "private text", it)
            }
            expectBlocked("task planner") {
                DeviceLinkManager.planTask("https://example.invalid", "token", "gemini", "private goal", it)
            }
            expectBlocked("studio work") {
                DeviceLinkManager.studioWork("https://example.invalid", "token", "gemini", "general", "create", "private request", it)
            }
            expectBlocked("expert assist") {
                DeviceLinkManager.expertAssist("https://example.invalid", "token", "gemini", "general", "learn", "private question", it)
            }
            expectBlocked("provider comparison") {
                DeviceLinkManager.compareProviders("https://example.invalid", "token", listOf("gemini", "openai"), "private prompt", it)
            }
            expectBlocked("visual analysis") {
                DeviceLinkManager.analyzeScreen("https://example.invalid", "token", "gemini", "describe", byteArrayOf(1), done = it)
            }
        } finally {
            OnlineAiConsent.setAllowed(context, previous)
            DeviceLinkManager.cancelAiRequests()
        }
    }
}
