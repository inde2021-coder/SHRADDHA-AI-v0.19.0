package `in`.shraddha.ai.operator

import android.content.pm.PackageManager
import android.text.InputType
import android.text.method.PasswordTransformationMethod
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import android.content.Context
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SecureFieldEntryActivityInstrumentedTest {
    @Test
    fun secureEntryScreenRendersMaskedSecretAndExplicitActions() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ActivityScenario.launch(SecureFieldEntryActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val root = activity.window.decorView.rootView
                val edits = mutableListOf<EditText>()
                val buttons = mutableListOf<Button>()
                val labels = mutableListOf<String>()
                fun visit(view: View) {
                    if (view is EditText) edits += view
                    if (view is Button) buttons += view
                    if (view is TextView) labels += view.text.toString()
                    if (view is ViewGroup) {
                        for (index in 0 until view.childCount) visit(view.getChildAt(index))
                    }
                }
                visit(root)

                assertTrue("Expected package, field label and secret inputs", edits.size >= 3)
                val secretField = edits.firstOrNull { it.hint?.contains("Password / OTP") == true }
                assertNotNull("Secret input must be present", secretField)
                assertTrue("Secret input must use password masking",
                    (secretField!!.inputType and InputType.TYPE_MASK_VARIATION) == InputType.TYPE_TEXT_VARIATION_PASSWORD &&
                        secretField.transformationMethod is PasswordTransformationMethod)
                assertTrue("Secure entry must disable screenshots and task previews",
                    activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
                assertTrue("Keyboard must not learn the one-time secret",
                    secretField.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0)
                assertTrue("One-time purpose must be visible",
                    labels.any { it.contains("ONE-TIME SECURE FIELD ENTRY") })
                assertTrue("Target-scoped privacy notice must be visible",
                    labels.any { it.contains("केवल उसी app") && it.contains("cloud") })
                assertTrue("Explicit arm action must be present",
                    buttons.any { it.text.toString().contains("Arm & switch") })
                assertTrue("Close action must be present",
                    buttons.any { it.text.toString() == "Close" })
            }
        }

        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_ACTIVITIES)
        val entry = info.activities?.firstOrNull { it.name == SecureFieldEntryActivity::class.java.name }
        assertNotNull("Secure field entry activity must be registered", entry)
        assertFalse("Secret entry activity must remain private to the app", entry!!.exported)
    }
    @Test
    fun operatorToolsLauncherOpensPrivateSecureEntryScreen() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val monitor = instrumentation.addMonitor(SecureFieldEntryActivity::class.java.name, null, false)
        ActivityScenario.launch(OperatorActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val buttons = mutableListOf<Button>()
                fun visit(view: View) {
                    if (view is Button) buttons += view
                    if (view is ViewGroup) {
                        for (index in 0 until view.childCount) visit(view.getChildAt(index))
                    }
                }
                visit(activity.window.decorView.rootView)
                val launcher = buttons.firstOrNull {
                    it.text.toString().contains("Password / OTP")
                }
                assertNotNull("Operator Tools must expose the one-time secure entry launcher", launcher)
                launcher!!.performClick()
            }
            val opened = instrumentation.waitForMonitorWithTimeout(monitor, 5000)
            assertNotNull("Launcher must open SecureFieldEntryActivity", opened)
            instrumentation.removeMonitor(monitor)
        }
    }

}
