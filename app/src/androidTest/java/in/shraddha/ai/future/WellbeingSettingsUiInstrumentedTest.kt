package `in`.shraddha.ai.future

import android.app.Instrumentation
import android.view.View
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import `in`.shraddha.ai.operator.OperatorActivity
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WellbeingSettingsUiInstrumentedTest {
    @Test
    fun operatorShowsConsentSettingsAndOpensConfigurationDialog() {
        val instrumentation: Instrumentation = InstrumentationRegistry.getInstrumentation()
        ActivityScenario.launch(OperatorActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val matches = ArrayList<View>()
                activity.window.decorView.findViewsWithText(
                    matches,
                    "💚 48-hour Wellbeing Check-in • Consent settings",
                    View.FIND_VIEWS_WITH_TEXT
                )
                assertTrue("Operator UI must expose wellbeing settings", matches.isNotEmpty())
                matches.first().performClick()
            }
            assertTrue("Consent settings action must be clickable", matches.first().performClick())
            val deadline = android.os.SystemClock.uptimeMillis() + 4_000L
            var titleVisible = false
            while (!titleVisible && android.os.SystemClock.uptimeMillis() < deadline) {
                instrumentation.waitForIdleSync()
                val root = instrumentation.uiAutomation.rootInActiveWindow
                titleVisible = root?.findAccessibilityNodeInfosByText(
                    "श्रद्धा AI • Wellbeing Check-in"
                )?.isNotEmpty() == true
                root?.recycle()
                if (!titleVisible) android.os.SystemClock.sleep(50L)
            }
            assertTrue("Consent settings dialog must be visible", titleVisible)
        }
    }
}
