package `in`.shraddha.ai.future

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import java.io.File
import java.io.FileInputStream
import java.nio.file.Files
import java.security.MessageDigest

/**
 * Requests an Android-managed update for this already-installed app.
 *
 * This class deliberately does not install silently: PackageInstaller owns the
 * confirmation UI and the OS validates the APK signing lineage again.
 */
object AndroidPackageInstallCoordinator {
    private const val HEX = "0123456789abcdef"

    sealed class Result {
        data class ConfirmationRequested(val sessionId: Int) : Result()
        data object NeedsUnknownSourcesApproval : Result()
        data class Rejected(val reason: String) : Result()
    }

    fun unknownSourcesSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))

    fun requestUpdate(context: Context, verifiedApk: File, expectedSha256: String, userConfirmed: Boolean): Result {
        if (!userConfirmed) return Result.Rejected("User approval is required before requesting installation.")
        val app = context.applicationContext
        if (!expectedSha256.matches(Regex("[a-fA-F0-9]{64}"))) {
            return Result.Rejected("A trusted SHA-256 digest is required for installation.")
        }
        if (!verifiedApk.isFile || Files.isSymbolicLink(verifiedApk.toPath()) ||
            !verifiedApk.canonicalPath.startsWith(app.filesDir.canonicalPath + File.separator) ||
            verifiedApk.length() !in 1..(200L * 1024L * 1024L)) {
            return Result.Rejected("Verified APK is missing, unsafe, or outside the size limit.")
        }
        val expectedLength = verifiedApk.length()
        return try {
            val archive = packageInfo(app.packageManager, verifiedApk.absolutePath)
                ?: return Result.Rejected("Android could not read the APK package metadata.")
            if (archive.packageName != app.packageName) {
                return Result.Rejected("APK package identity does not match this installed app.")
            }
            val installed = packageInfo(app.packageManager, app.packageName)
                ?: return Result.Rejected("This update flow only supports updating the already-installed app.")
            if (versionCode(archive) <= versionCode(installed)) {
                return Result.Rejected("APK version must be newer than the installed version.")
            }
            if (!sameSigningIdentity(archive, installed)) {
                return Result.Rejected("APK signing identity does not match the installed app.")
            }
            // Ask for the optional sideload permission only after package, version and
            // signer checks prove this is an eligible update for this installed app.
            if (Build.VERSION.SDK_INT >= 26 && !app.packageManager.canRequestPackageInstalls()) {
                return Result.NeedsUnknownSourcesApproval
            }

            val installer = app.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                if (Build.VERSION.SDK_INT >= 29) setAppPackageName(app.packageName)
                setSize(verifiedApk.length())
            }
            val sessionId = installer.createSession(params)
            try {
                installer.openSession(sessionId).use { session ->
                    FileInputStream(verifiedApk).use { input ->
                        session.openWrite("base.apk", 0, verifiedApk.length()).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            val digest = MessageDigest.getInstance("SHA-256")
                            var copied = 0L
                            try {
                                while (true) {
                                    if (Thread.currentThread().isInterrupted) {
                                        throw java.io.InterruptedIOException("Update handoff was cancelled.")
                                    }
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    copied += count
                                    if (copied > expectedLength || copied > 200L * 1024L * 1024L) {
                                        throw SecurityException("APK changed or exceeded its verified size during handoff.")
                                    }
                                    digest.update(buffer, 0, count)
                                    output.write(buffer, 0, count)
                                }
                                val digestBytes = digest.digest()
                                val copiedDigest = try {
                                    digestBytes.joinToString("") { byte ->
                                        val value = byte.toInt() and 0xff
                                        HEX[value ushr 4].toString() + HEX[value and 0x0f]
                                    }
                                } finally {
                                    digestBytes.fill(0)
                                }
                                if (copied != expectedLength || !copiedDigest.equals(expectedSha256, ignoreCase = true)) {
                                    throw SecurityException("APK digest changed before PackageInstaller handoff.")
                                }
                                session.fsync(output)
                            } finally {
                                buffer.fill(0)
                            }
                        }
                    }
                    val callback = Intent(app, AndroidPackageInstallResultReceiver::class.java)
                        .setAction(AndroidPackageInstallResultReceiver.ACTION_INSTALL_STATUS)
                        .putExtra(PackageInstaller.EXTRA_SESSION_ID, sessionId)
                    val pending = PendingIntent.getBroadcast(
                        app, sessionId, callback,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                    )
                    session.commit(pending.intentSender)
                }
                Result.ConfirmationRequested(sessionId)
            } catch (error: Exception) {
                runCatching { installer.abandonSession(sessionId) }
                throw error
            }
        } catch (error: SecurityException) {
            Result.Rejected(error.message ?: "Android rejected the install request.")
        } catch (error: Exception) {
            Result.Rejected(error.message ?: "Could not hand the verified APK to Android.")
        }
    }

    @Suppress("DEPRECATION")
    private fun packageInfo(pm: PackageManager, source: String): PackageInfo? {
        val signingFlags = if (Build.VERSION.SDK_INT >= 28) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        return if (source.startsWith("/")) {
            pm.getPackageArchiveInfo(source, signingFlags)
        } else if (Build.VERSION.SDK_INT >= 33) {
            pm.getPackageInfo(source, PackageManager.PackageInfoFlags.of(signingFlags.toLong()))
        } else {
            pm.getPackageInfo(source, signingFlags)
        }
    }

    @Suppress("DEPRECATION")
    private fun versionCode(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()

    private fun sameSigningIdentity(candidate: PackageInfo, installed: PackageInfo): Boolean {
        if (Build.VERSION.SDK_INT < 28) {
            @Suppress("DEPRECATION")
            return candidate.signatures?.map { sha256(it.toByteArray()) }?.toSet() ==
                installed.signatures?.map { sha256(it.toByteArray()) }?.toSet()
        }
        val candidateInfo = candidate.signingInfo ?: return false
        val installedInfo = installed.signingInfo ?: return false
        val candidateSigners = candidateInfo.apkContentsSigners
            .map { sha256(it.toByteArray()) }.toSet()
        val installedSigners = installedInfo.apkContentsSigners
            .map { sha256(it.toByteArray()) }.toSet()
        if (candidateSigners.isEmpty() || installedSigners.isEmpty()) return false
        if (candidateSigners == installedSigners) return true

        // For a single-signer certificate rotation, require the candidate APK's
        // Android signing lineage to include the currently installed signer.
        val candidateHistory = candidateInfo.signingCertificateHistory
            ?.map { sha256(it.toByteArray()) }?.toSet().orEmpty()
        return candidateSigners.size == 1 && installedSigners.size == 1 &&
            installedSigners.single() in candidateHistory &&
            candidateSigners.single() in candidateHistory
    }

    private fun sha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return try {
            digest.joinToString("") { byte ->
                val value = byte.toInt() and 0xff
                HEX[value ushr 4].toString() + HEX[value and 0x0f]
            }
        } finally {
            digest.fill(0)
        }
    }
}
