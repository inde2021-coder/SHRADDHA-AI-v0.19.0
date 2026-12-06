package `in`.shraddha.ai.future

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class AndroidPackageInstallCoordinatorInstrumentedTest {
    @Test fun refusesInstallWithoutExplicitUserApproval() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val missing = File(context.cacheDir, "not-a-real-release.apk")
        val result = AndroidPackageInstallCoordinator.requestUpdate(
            context, missing, expectedSha256 = "0".repeat(64), userConfirmed = false
        )
        assertTrue(result is AndroidPackageInstallCoordinator.Result.Rejected)
    }

    @Test fun refusesMissingOrEmptyArtifactEvenAfterApproval() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val missing = File(context.cacheDir, "missing-release-${System.nanoTime()}.apk")
        val empty = File(context.cacheDir, "empty-release-${System.nanoTime()}.apk").apply { writeBytes(byteArrayOf()) }
        try {
            assertTrue(
                AndroidPackageInstallCoordinator.requestUpdate(context, missing, "0".repeat(64), true)
                    is AndroidPackageInstallCoordinator.Result.Rejected
            )
            assertTrue(
                AndroidPackageInstallCoordinator.requestUpdate(context, empty, "0".repeat(64), true)
                    is AndroidPackageInstallCoordinator.Result.Rejected
            )
        } finally {
            empty.delete()
        }
    }

    @Test fun unknownSourcesSettingsIntentTargetsOnlyThisApp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent = AndroidPackageInstallCoordinator.unknownSourcesSettingsIntent(context)
        assertTrue(intent.data?.scheme == "package")
        assertTrue(intent.data?.schemeSpecificPart == context.packageName)
    }
}
