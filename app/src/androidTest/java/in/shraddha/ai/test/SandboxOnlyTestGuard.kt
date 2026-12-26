package `in`.shraddha.ai.test

import android.os.Build
import org.junit.Assume.assumeTrue

/** Prevent instrumentation that mutates app data from running on a user's physical device. */
object SandboxOnlyTestGuard {
    fun requireVirtualAndroidDevice() {
        val fingerprint = Build.FINGERPRINT.orEmpty().lowercase()
        val model = Build.MODEL.orEmpty().lowercase()
        val product = Build.PRODUCT.orEmpty().lowercase()
        val hardware = Build.HARDWARE.orEmpty().lowercase()
        val device = Build.DEVICE.orEmpty().lowercase()
        // Match SandboxOnlyAndroidJUnitRunner: GitHub Actions AVDs report ranchu
        // hardware even when their fingerprint/model are not generic emulator values.
        val isVirtual = hardware in setOf("ranchu", "goldfish", "vbox86") ||
            fingerprint.startsWith("generic") ||
            fingerprint.contains("emulator") ||
            model.contains("sdk_gphone") ||
            model.contains("emulator") ||
            product.contains("sdk_gphone") ||
            device.contains("emulator") ||
            device.startsWith("generic")
        assumeTrue("This integration test is sandbox-emulator-only because it mutates app state.", isVirtual)
    }
}
