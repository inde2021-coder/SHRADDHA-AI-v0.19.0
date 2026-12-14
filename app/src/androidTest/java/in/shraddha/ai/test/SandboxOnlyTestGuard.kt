package `in`.shraddha.ai.test

import android.os.Build
import org.junit.Assume.assumeTrue

/** Prevent instrumentation that mutates app data from running on a user's physical device. */
object SandboxOnlyTestGuard {
    fun requireVirtualAndroidDevice() {
        val fingerprint = Build.FINGERPRINT.orEmpty().lowercase()
        val model = Build.MODEL.orEmpty().lowercase()
        val product = Build.PRODUCT.orEmpty().lowercase()
        val isVirtual = fingerprint.startsWith("generic") ||
            fingerprint.contains("emulator") ||
            model.contains("sdk_gphone") ||
            model.contains("emulator") ||
            product.contains("sdk_gphone")
        assumeTrue("This integration test is sandbox-emulator-only because it mutates app state.", isVirtual)
    }
}
