package `in`.shraddha.ai.future

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.file.Files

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

    @Test fun rejectsSymbolicLinkApkBeforePackageMetadataInspection() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val target = File(context.cacheDir, "symlink-target-" + System.nanoTime()).apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val linked = File(context.filesDir, "linked-release-" + System.nanoTime() + ".apk")
        try {
            Files.createSymbolicLink(linked.toPath(), target.toPath())
            val result = AndroidPackageInstallCoordinator.requestUpdate(
                context, linked, expectedSha256 = "0".repeat(64), userConfirmed = true
            )
            assertTrue(result is AndroidPackageInstallCoordinator.Result.Rejected)
        } finally {
            linked.delete()
            target.delete()
        }
    }

    @Test fun missingSystemConfirmationIntentPersistsRecoverableStatus() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("package_install_status", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val callback = Intent(AndroidPackageInstallResultReceiver.ACTION_INSTALL_STATUS)
            .putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION)
            .putExtra(PackageInstaller.EXTRA_SESSION_ID, 77)
        AndroidPackageInstallResultReceiver().onReceive(context, callback)
        assertEquals("CONFIRMATION_UNAVAILABLE", prefs.getString("status", null))
        assertTrue(prefs.getString("message", "").orEmpty().isNotBlank())
        prefs.edit().clear().commit()
    }

    @Test fun ignoresUnrelatedPackageInstallerBroadcast() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("package_install_status", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        AndroidPackageInstallResultReceiver().onReceive(context, Intent("unrelated.action"))
        assertEquals(null, prefs.getString("status", null))
    }

    @Test fun unknownSourcesSettingsIntentTargetsOnlyThisApp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent = AndroidPackageInstallCoordinator.unknownSourcesSettingsIntent(context)
        assertTrue(intent.data?.scheme == "package")
        assertTrue(intent.data?.schemeSpecificPart == context.packageName)
    }
}
