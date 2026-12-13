package `in`.shraddha.ai.future

import android.content.Context
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.Lia.assistant.MainActivity
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WellbeingActivityPresenceInstrumentedTest {
    @Test
    fun activitySharingIsOffUntilExplicitlyEnabled() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("shraddha_wellbeing_checkin", Context.MODE_PRIVATE)
            .edit().clear().commit()
        val store = WellbeingCheckInStore(context)
        assertTrue("Cross-device activity sharing must default OFF", !store.isActivitySyncEnabled())
        assertTrue(store.setActivitySyncEnabled(true))
        assertTrue(store.isActivitySyncEnabled())
        assertTrue(store.setActivitySyncEnabled(false))
        assertTrue(!store.isActivitySyncEnabled())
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
