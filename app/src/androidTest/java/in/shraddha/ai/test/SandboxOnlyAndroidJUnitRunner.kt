package `in`.shraddha.ai.test

import android.os.Build
import androidx.test.runner.AndroidJUnitRunner

/**
 * Hard stop for the complete instrumentation suite on physical Android devices.
 * The sandbox suite is intended for disposable Android emulators only.
 */
class SandboxOnlyAndroidJUnitRunner : AndroidJUnitRunner() {
    override fun onStart() {
        val fingerprint = Build.FINGERPRINT.orEmpty().lowercase()
        val model = Build.MODEL.orEmpty().lowercase()
        val product = Build.PRODUCT.orEmpty().lowercase()
        val isVirtual = fingerprint.startsWith("generic") ||
            fingerprint.contains("emulator") ||
            model.contains("sdk_gphone") ||
            model.contains("emulator") ||
            product.contains("sdk_gphone")
        check(isVirtual) {
            "Shraddha AI instrumentation is sandbox-emulator-only. Physical-device tests are disabled until the complete API 34/API 35 sandbox suite passes."
        }
        super.onStart()
    }
}
