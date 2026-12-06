package `in`.shraddha.ai.operator

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import `in`.shraddha.ai.accessibility.ShraddhaAccessibilityService

/**
 * User-controlled, one-time secret entry. Values are not persisted, logged, or sent to AI/cloud.
 */
class SecureFieldEntryActivity : Activity() {
    private lateinit var targetLabel: EditText
    private lateinit var secretInput: EditText
    private lateinit var status: TextView
    private var expectedPackage: String = ""
    private var pendingSecret: CharArray? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
        }
        root.addView(TextView(this).apply {
            text = "ONE-TIME SECURE FIELD ENTRY"
            textSize = 20f
        })
        root.addView(TextView(this).apply {
            text = "पहले target app में password / OTP वाली स्क्रीन खोलें। Shraddha केवल आपके चुने हुए एक sensitive field में जानकारी भरेगी। Secret को पढ़ा, सेव, लॉग या AI/Cloud पर भेजा नहीं जाएगा।"
            textSize = 14f
        })
        targetLabel = EditText(this).apply {
            hint = "Field का exact label / hint (जैसे Password या OTP)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
        }
        root.addView(targetLabel, LinearLayout.LayoutParams(-1, -2))
        secretInput = EditText(this).apply {
            hint = "Password / OTP — केवल इस बार"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
        }
        root.addView(secretInput, LinearLayout.LayoutParams(-1, -2))
        status = TextView(this).apply {
            text = "Secret भरने के बाद Fill once दबाएँ।"
            textSize = 14f
        }
        root.addView(status)
        root.addView(action("Fill once — पुष्टि के बाद") { requestFill() })
        root.addView(action("Close") { clearInputs(); finish() })
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun requestFill() {
        val target = targetLabel.text?.toString()?.trim().orEmpty()
        if (target.isBlank() || target.length > 128) {
            status.text = "Field का exact label लिखें।"
            return
        }
        val snapshot = ShraddhaAccessibilityService.captureVisibleScreen()
        if (snapshot == null) {
            status.text = "Accessibility सेवा उपलब्ध नहीं। कोई secret नहीं भरा गया।"
            return
        }
        expectedPackage = snapshot.packageName
        val secret = secretInput.text?.toString()?.toCharArray() ?: charArrayOf()
        secretInput.text?.clear()
        pendingSecret?.fill(0.toChar())
        pendingSecret = secret
        if (secret.isEmpty() || secret.size > 512) {
            secret.fill(0.toChar())
            pendingSecret = null
            status.text = "Secret खाली है या निर्धारित सीमा से बड़ा है।"
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Sensitive field में भरने की अनुमति?")
            .setMessage("App: $expectedPackage\nField: $target\n\nकेवल इसी एक field में secret भरा जाएगा। इसे वापस पढ़ा या save नहीं किया जाएगा।")
            .setNegativeButton("Cancel") { _, _ ->
                secret.fill(0.toChar())
                pendingSecret = null
                status.text = "रद्द किया गया। Secret discard कर दिया गया।"
            }
            .setPositiveButton("Approve & fill once") { _, _ ->
                val ok = ShraddhaAccessibilityService.fillSensitiveFieldOnce(target, secret, expectedPackage)
                pendingSecret = null
                status.text = if (ok) {
                    "Field action भेजी गई। Secret read-back नहीं किया गया; वेबसाइट/app में स्वयं स्थिति जाँचें।"
                } else {
                    "एक unique matching sensitive field नहीं मिली या fill अस्वीकार हुआ। Secret discard कर दिया गया।"
                }
            }
            .setOnCancelListener {
                secret.fill(0.toChar())
                status.text = "रद्द किया गया। Secret discard कर दिया गया।"
            }
            .show()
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
}
