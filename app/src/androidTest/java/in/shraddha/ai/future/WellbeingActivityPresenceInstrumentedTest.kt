package `in`.shraddha.ai.future

import `in`.shraddha.ai.test.SandboxOnlyTestGuard
import android.content.Context
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.Lia.assistant.MainActivity
import `in`.shraddha.ai.operator.OperatorActivity
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WellbeingActivityPresenceInstrumentedTest {
    @Before fun requireSandboxEmulator() = SandboxOnlyTestGuard.requireVirtualAndroidDevice()
    @Test
    fun activitySharingIsOffUntilExplicitlyEnabled() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("shraddha_wellbeing_checkin", Context.MODE_PRIVATE)
            .edit().clear().commit()
        val store = WellbeingCheckInStore(context)
        assertTrue("Cross-device activity sharing must default OFF", !store.isActivitySyncEnabled())
        assertTrue(store.setActivitySyncEnabled(true))
        assertTrue(store.isActivitySyncEnabled())
        assertTrue(store.recordPeerActivity("paired_device_123", System.currentTimeMillis()))
        assertTrue(store.peerActivityAt("paired_device_123") != null)
        assertTrue(store.setActivitySyncEnabled(false))
        assertTrue(!store.isActivitySyncEnabled())
        assertTrue("Opting out must purge cached peer timestamps", store.peerActivityAt("paired_device_123") == null)
    }

    @Test
    fun concurrentWorkersCanClaimOnlyOneDailyPrompt() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("shraddha_wellbeing_checkin", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val now = System.currentTimeMillis()
        val first = WellbeingCheckInStore(context)
        val second = WellbeingCheckInStore(context)
        assertTrue(first.configure(
            enabled = true,
            primaryNumber = "+919876543210",
            callerDeviceId = "paired_device_123",
            thresholdHours = 48,
            quietStartMinutes = 0,
            quietEndMinutes = 0
        ))
        prefs.edit().putLong("last_activity_at", now - 49L * 60L * 60L * 1000L).commit()
        val gate = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val results = listOf(first, second).map { store ->
                pool.submit<Boolean> {
                    gate.await(2, TimeUnit.SECONDS)
                    store.claimPrompt(now)
                }
            }
            gate.countDown()
            val claimed = results.count { it.get(3, TimeUnit.SECONDS) }
            assertTrue("Only one worker may claim the daily notification", claimed == 1)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun resumingAnotherAppScreenAlsoRefreshesActivityTimestamp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("shraddha_wellbeing_checkin", Context.MODE_PRIVATE).edit().clear().commit()
        val store = WellbeingCheckInStore(context)
        val before = System.currentTimeMillis()
        ActivityScenario.launch(OperatorActivity::class.java).use {
            assertTrue("Any resumed app screen must refresh activity", store.lastActivityAt() >= before)
        }
    }

    @Test
    fun launcherResumeAndUserInteractionRefreshLocalActivityTimestamp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("shraddha_wellbeing_checkin", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()

        val store = WellbeingCheckInStore(context)
        val beforeLaunch = System.currentTimeMillis()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val onResumeTimestamp = store.lastActivityAt()
            assertTrue("Launcher onResume must record local activity", onResumeTimestamp >= beforeLaunch)

            val beforeInteraction = System.currentTimeMillis()
            scenario.onActivity { activity -> activity.onUserInteraction() }
            val afterInteraction = store.lastActivityAt()
            assertTrue("User interaction must refresh local activity timestamp", afterInteraction >= beforeInteraction)
        }
    }
}
