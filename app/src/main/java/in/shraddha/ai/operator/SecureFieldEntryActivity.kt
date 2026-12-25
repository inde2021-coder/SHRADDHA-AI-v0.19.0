package `in`.shraddha.ai.operator

import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.os.Bundle
import android.text.InputType
import android.text.method.PasswordTransformationMethod
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import `in`.shraddha.ai.accessibility.ShraddhaAccessibilityService
import `in`.shraddha.ai.accessibility.SensitiveFieldEntryPolicy

/**
 * User-controlled, short-lived one-time secret entry.
 * The user approves locally, then switches to the named app; no value is persisted or uploaded.
 */
class SecureFieldEntryActivity : Activity() {
    private lateinit var packageInput: EditText
    private lateinit var targetLabel: EditText
    internal lateinit var secretInput: EditText
    private lateinit var status: TextView
    private var pendingSecret: CharArray? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Keep one-time credentials out of screenshots and task-switcher previews.
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpUi(24), dpUi(24), dpUi(24), dpUi(24))
        }
        root.addView(TextView(this).apply {
            text = "ONE-TIME SECURE FIELD ENTRY"
            textSize = 20f
        })
        root.addView(TextView(this).apply {
            text = "Target app का package ID और sensitive field का exact label दें। Fill arm करने के बाद Shraddha AI को target app में वापस लाएँ। अगले 2 मिनट में केवल उसी app की matching password/OTP field में एक बार entry होगी। Secret AI, cloud, workflow या logs में नहीं जाएगा।"
            textSize = 14f
        })
        packageInput = EditText(this).apply {
            hint = "Target app package (जैसे com.example.app)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(intent.getStringExtra(EXTRA_PACKAGE).orEmpty())
            importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
        }
        root.addView(packageInput, LinearLayout.LayoutParams(-1, -2))
        targetLabel = EditText(this).apply {
            hint = "Field का exact label / hint (Password / OTP)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
        }
        root.addView(targetLabel, LinearLayout.LayoutParams(-1, -2))
        secretInput = EditText(this).apply {
            hint = "Password / OTP — केवल इस बार"
            // setSingleLine(true) can replace the transformation method on some Android versions.
            // Configure line behavior first, then apply password input and masking last.
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            transformationMethod = PasswordTransformationMethod.getInstance()
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_ACTION_DONE
            importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
            isLongClickable = false
            setTextIsSelectable(false)
            setOnLongClickListener { true }
        }
        root.addView(secretInput, LinearLayout.LayoutParams(-1, -2))
        status = TextView(this).apply {
            text = "Secret भरें और Arm & switch दबाएँ।"
            textSize = 14f
        }
        root.addView(status)
        root.addView(action("Arm & switch to target app") { requestArm() })
        root.addView(action("Close") { clearInputs(); finish() })
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun requestArm() {
        val packageName = packageInput.text?.toString()?.trim().orEmpty()
        val target = targetLabel.text?.toString()?.trim().orEmpty()
        if (!SensitiveFieldEntryPolicy.isValidPackageName(packageName) ||
            packageName == applicationContext.packageName) {
            status.text = "Installed target app का valid package ID दें; Shraddha AI को target न चुनें।"
            return
        }
        if (!SensitiveFieldEntryPolicy.isValidTargetLabel(target)) {
            status.text = "Sensitive field का exact label लिखें।"
            return
        }
        val installed = runCatching {
            @Suppress("DEPRECATION")
            packageManager.getApplicationInfo(packageName, 0)
        }.isSuccess
        if (!installed) {
            status.text = "यह app इस device पर installed नहीं मिला। कोई secret arm नहीं किया गया।"
            return
        }
        val secretText = secretInput.text
        val secretLength = secretText?.length ?: 0
        if (secretLength !in 1..512) {
            secretText?.clear()
            status.text = "Secret खाली है या निर्धारित सीमा से बड़ा है।"
            return
        }
        // Copy directly from Editable to avoid creating an immutable secret String.
        val secret = CharArray(secretLength) { index -> secretText!![index] }
        secretText?.clear()
        pendingSecret?.fill(0.toChar())
        pendingSecret = secret
        try {
        AlertDialog.Builder(this)
            .setTitle("One-time secret entry approve करें?")
            .setMessage("App: $packageName\nField: $target\nValidity: 2 minutes\n\nआपके approve करने के बाद target app खोलें। केवल exact matching sensitive field में एक बार भरने की कोशिश होगी।")
            .setNegativeButton("Cancel") { _, _ ->
                secret.fill(0.toChar())
                pendingSecret = null
                status.text = "रद्द किया गया। Secret discard कर दिया गया।"
            }
            .setPositiveButton("Approve & arm once") { _, _ ->
                val armed = try {
                    ShraddhaAccessibilityService.armSensitiveFieldOnce(target, secret, packageName)
                } catch (_: Exception) {
                    false
                } finally {
                    secret.fill(0.toChar())
                    if (pendingSecret === secret) pendingSecret = null
                }
                if (armed) {
                    status.text = "One-time entry 2 मिनट के लिए arm हो गई। अब target app खोलें; matching field न मिलने पर कोई दूसरा field नहीं भरा जाएगा।"
                    clearInputs()
                    moveTaskToBack(true)
                } else {
                    status.text = "Accessibility service उपलब्ध नहीं या request invalid है। Secret discard कर दिया गया।"
                }
            }
            .setOnCancelListener {
                secret.fill(0.toChar())
                if (pendingSecret === secret) pendingSecret = null
                status.text = "रद्द किया गया। Secret discard कर दिया गया।"
            }
            .create()
            .apply {
                setOnDismissListener {
                    secret.fill(0.toChar())
                    if (pendingSecret === secret) pendingSecret = null
                }
                show()
            }
        } catch (_: Exception) {
            secret.fill(0.toChar())
            if (pendingSecret === secret) pendingSecret = null
            status.text = "Approval dialog नहीं खुल सका। Secret discard कर दिया गया।"
        }
    }

    private fun action(label: String, click: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { click() }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun clearInputs() {
        secretInput.text?.clear()
        targetLabel.text?.clear()
    }

    override fun onDestroy() {
        pendingSecret?.fill(0.toChar())
        pendingSecret = null
        clearInputs()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_PACKAGE = "target_package_name"
    }

    private fun dpUi(value: Int): Int = (value * resources.displayMetrics.density).toInt()

}
