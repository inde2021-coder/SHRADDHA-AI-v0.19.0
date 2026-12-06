package `in`.shraddha.ai.future

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.InterruptedIOException
import java.nio.file.Files
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.MessageDigest

@RunWith(AndroidJUnit4::class)
class AndroidSignedReleaseManagerInstrumentedTest {
    private fun digest(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun signedManifest(
        version: String,
        bytes: ByteArray,
        privateKey: java.security.PrivateKey,
        keyId: String = "test-root"
    ): AndroidSignedReleaseManager.Manifest {
        val hash = digest(bytes)
        val canonical = listOf("in.shraddha.ai", version, "shraddha.apk", hash, keyId)
            .joinToString("\n").toByteArray(Charsets.UTF_8)
        val signer = Signature.getInstance("SHA256withRSA")
        signer.initSign(privateKey)
        signer.update(canonical)
        return AndroidSignedReleaseManager.Manifest(
            version, "shraddha.apk", hash, keyId, Base64.encodeToString(signer.sign(), Base64.NO_WRAP)
        )
    }

    private fun signedRotation(
        rootPrivate: java.security.PrivateKey,
        keyId: String,
        publicKey: ByteArray
    ): ReleaseKeyPinStore.RotationEnvelope {
        val encoded = Base64.encodeToString(publicKey, Base64.NO_WRAP)
        val canonical = listOf(keyId, encoded, "root-1").joinToString("\n")
            .toByteArray(Charsets.UTF_8)
        val signer = Signature.getInstance("SHA256withRSA")
        signer.initSign(rootPrivate)
        signer.update(canonical)
        return ReleaseKeyPinStore.RotationEnvelope(keyId, encoded, "root-1",
            Base64.encodeToString(signer.sign(), Base64.NO_WRAP))
    }

    private fun signedRevocation(
        rootPrivate: java.security.PrivateKey,
        sequence: Long,
        keyId: String
    ): ReleaseKeyPinStore.RevocationEnvelope {
        val canonical = "SHRADDHA-RELEASE-KEY-REVOCATION\n$sequence\n$keyId"
            .toByteArray(Charsets.UTF_8)
        val signer = Signature.getInstance("SHA256withRSA")
        signer.initSign(rootPrivate)
        signer.update(canonical)
        return ReleaseKeyPinStore.RevocationEnvelope(sequence, listOf(keyId),
            Base64.encodeToString(signer.sign(), Base64.NO_WRAP))
    }

    @Test fun managerRejectsSigningKeyRevokedAfterManagerWasCreated() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("release_key_pins", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val root = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val release = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val store = ReleaseKeyPinStore(context, "root-1", root.public.encoded)
        val directory = File(context.cacheDir, "release-revoked-" + System.currentTimeMillis()).apply { mkdirs() }
        try {
            store.rotate(signedRotation(root.private, "release-2", release.public.encoded))
            val manager = AndroidSignedReleaseManager(context, store)
            val artifactBytes = "release-before-revocation".toByteArray()
            val artifact = File(directory, "release.apk").apply { writeBytes(artifactBytes) }
            val rootSignedManifest = signedManifest("7.9", artifactBytes, root.private, "root-1")
            assertThrows(SecurityException::class.java) {
                manager.verifyAndStage(rootSignedManifest, artifact)
            }
            val manifest = signedManifest("8.0", artifactBytes, release.private, "release-2")
            store.revoke(signedRevocation(root.private, 1L, "release-2"))
            assertThrows(SecurityException::class.java) {
                manager.verifyAndStage(manifest, artifact)
            }
        } finally {
            directory.deleteRecursively()
            File(context.filesDir, "verified-releases").deleteRecursively()
            prefs.edit().clear().commit()
        }
    }

    @Test fun stagesOnlySignedDigestVerifiedImmutableArtifactsAndRollsBackWithApproval() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val manager = AndroidSignedReleaseManager(context, mapOf("test-root" to pair.public.encoded))
        val directory = File(context.cacheDir, "release-test-${System.nanoTime()}").apply { mkdirs() }
        try {
            val firstBytes = "release-v1".toByteArray()
            val first = File(directory, "first.apk").apply { writeBytes(firstBytes) }
            val firstManifest = signedManifest("1.0", firstBytes, pair.private)
            assertThrows(SecurityException::class.java) {
                manager.activate("1.0", approvalConfirmed = true)
            }
            manager.verifyAndStage(firstManifest, first)
            manager.activate("1.0", approvalConfirmed = true)

            val secondBytes = "release-v2".toByteArray()
            val second = File(directory, "second.apk").apply { writeBytes(secondBytes) }
            manager.verifyAndStage(signedManifest("2.0", secondBytes, pair.private), second)
            manager.activate("2.0", approvalConfirmed = true)
            assertEquals("2.0", manager.status().active)
            assertThrows(SecurityException::class.java) {
                manager.rollback(approvalConfirmed = false)
            }
            assertEquals("1.0", manager.rollback(approvalConfirmed = true).active)
        } finally {
            directory.deleteRecursively()
            File(context.filesDir, "verified-releases").deleteRecursively()
        }
    }

    @Test fun rejectsSymbolicLinkReleaseArtifactBeforeVerification() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val manager = AndroidSignedReleaseManager(context, mapOf("test-root" to pair.public.encoded))
        val directory = File(context.cacheDir, "release-symlink-" + System.nanoTime()).apply { mkdirs() }
        try {
            val realArtifact = File(directory, "real.apk").apply { writeBytes("release".toByteArray()) }
            val linkedArtifact = File(directory, "linked.apk")
            Files.createSymbolicLink(linkedArtifact.toPath(), realArtifact.toPath())
            val manifest = signedManifest("5.5", realArtifact.readBytes(), pair.private)
            assertThrows(SecurityException::class.java) {
                manager.verifyAndStage(manifest.copy(artifactName = "linked.apk"), linkedArtifact)
            }
        } finally {
            directory.deleteRecursively()
            File(context.filesDir, "verified-releases").deleteRecursively()
        }
    }

    @Test fun interruptedReleaseStagingDoesNotCommitPartialVersionSlot() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val manager = AndroidSignedReleaseManager(context, mapOf("test-root" to pair.public.encoded))
        val directory = File(context.cacheDir, "release-cancel-" + System.nanoTime()).apply { mkdirs() }
        val bytes = ByteArray(256 * 1024) { (it % 251).toByte() }
        val artifact = File(directory, "release.apk").apply { writeBytes(bytes) }
        try {
            val manifest = signedManifest("6.0", bytes, pair.private)
            Thread.currentThread().interrupt()
            assertThrows(InterruptedIOException::class.java) {
                manager.verifyAndStage(manifest, artifact)
            }
            assertEquals(false, File(context.filesDir, "verified-releases/6.0").exists())
        } finally {
            Thread.interrupted()
            directory.deleteRecursively()
            File(context.filesDir, "verified-releases").deleteRecursively()
        }
    }

    @Test fun rejectsManifestTamperingAndArtifactDigestMismatch() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val manager = AndroidSignedReleaseManager(context, mapOf("test-root" to pair.public.encoded))
        val directory = File(context.cacheDir, "release-tamper-${System.nanoTime()}").apply { mkdirs() }
        try {
            val original = "authentic".toByteArray()
            val artifact = File(directory, "artifact.apk").apply { writeBytes(original) }
            val signed = signedManifest("3.0", original, pair.private)
            val tampered = signed.copy(version = "4.0")
            assertThrows(SecurityException::class.java) { manager.verifyAndStage(tampered, artifact) }
            artifact.writeBytes("modified".toByteArray())
            assertThrows(SecurityException::class.java) { manager.verifyAndStage(signed, artifact) }
        } finally {
            directory.deleteRecursively()
            File(context.filesDir, "verified-releases").deleteRecursively()
        }
    }
}
