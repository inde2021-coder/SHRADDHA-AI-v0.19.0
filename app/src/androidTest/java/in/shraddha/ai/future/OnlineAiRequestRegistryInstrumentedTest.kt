package `in`.shraddha.ai.future

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import okio.Timeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

class OnlineAiRequestRegistryInstrumentedTest {
    private class FakeCall : Call {
        private val cancelled = AtomicBoolean(false)
        private val executed = AtomicBoolean(false)
        override fun request(): Request = Request.Builder().url("https://example.invalid/").build()
        override fun execute(): Response = error("Not used by this registry test")
        override fun enqueue(responseCallback: Callback) = Unit
        override fun cancel() { cancelled.set(true) }
        override fun isExecuted(): Boolean = executed.get()
        override fun isCanceled(): Boolean = cancelled.get()
        override fun timeout(): Timeout = Timeout()
        override fun clone(): Call = FakeCall()
    }

    @Test
    fun consentRevocationCancelsEveryRegisteredCloudCall() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val previous = OnlineAiConsent.isAllowed(context)
        val first = FakeCall()
        val second = FakeCall()
        try {
            assertTrue(OnlineAiConsent.setAllowed(context, true))
            OnlineAiRequestRegistry.register(context, first)
            OnlineAiRequestRegistry.register(context, second)
            assertTrue(OnlineAiConsent.setAllowed(context, false))
            assertTrue(first.isCanceled())
            assertTrue(second.isCanceled())
        } finally {
            OnlineAiRequestRegistry.cancelAll()
            OnlineAiConsent.setAllowed(context, previous)
        }
    }

    @Test
    fun registryRejectsNewCallAfterConsentIsOff() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val previous = OnlineAiConsent.isAllowed(context)
        val call = FakeCall()
        try {
            assertTrue(OnlineAiConsent.setAllowed(context, false))
            try {
                OnlineAiRequestRegistry.register(context, call)
                throw AssertionError("A cloud call must not register after consent revocation")
            } catch (_: IllegalStateException) {
                assertFalse(call.isCanceled())
            }
        } finally {
            OnlineAiRequestRegistry.cancelAll()
            OnlineAiConsent.setAllowed(context, previous)
        }
    }
    @Test
    fun revocationAndRegistrationUseTheSameGate() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val previous = OnlineAiConsent.isAllowed(context)
        val call = FakeCall()
        try {
            assertTrue(OnlineAiConsent.setAllowed(context, true))
            OnlineAiRequestRegistry.register(context, call)
            assertTrue(OnlineAiConsent.setAllowed(context, false))
            assertTrue(call.isCanceled())
            try {
                OnlineAiRequestRegistry.register(context, FakeCall())
                throw AssertionError("Registration must fail after the revoke transaction")
            } catch (_: IllegalStateException) {
                assertTrue(call.isCanceled())
            }
        } finally {
            OnlineAiRequestRegistry.cancelAll()
            OnlineAiConsent.setAllowed(context, previous)
        }
    }
}
