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
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.MessageDigest

@RunWith(AndroidJUnit4::class)
class AndroidSignedReleaseManagerInstrumentedTest {
    private fun digest(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun signedManifest(version: String, bytes: ByteArray, privateKey: java.security.PrivateKey): AndroidSignedReleaseManager.Manifest {
        val keyId = "test-root"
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
