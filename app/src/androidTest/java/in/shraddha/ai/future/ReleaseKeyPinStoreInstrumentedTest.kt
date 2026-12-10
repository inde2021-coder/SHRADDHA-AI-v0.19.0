package `in`.shraddha.ai.future

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Signature

@RunWith(AndroidJUnit4::class)
class ReleaseKeyPinStoreInstrumentedTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    private fun resetStore() {
        context.getSharedPreferences("release_key_pins", Context.MODE_PRIVATE).edit().clear().commit()
        runCatching {
            KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry("shraddha_release_pin_store_aes_v1")
        }
    }

    private fun envelope(
        rootPrivate: java.security.PrivateKey,
        nextKeyId: String,
        nextPublic: ByteArray
    ): ReleaseKeyPinStore.RotationEnvelope {
        val encoded = Base64.encodeToString(nextPublic, Base64.NO_WRAP)
        val canonical = "SHRADDHA-RELEASE-KEY-ROTATION\n$nextKeyId\n$encoded".toByteArray(Charsets.UTF_8)
        val signer = Signature.getInstance("SHA256withRSA")
        signer.initSign(rootPrivate)
        signer.update(canonical)
        return ReleaseKeyPinStore.RotationEnvelope(
            newKeyId = nextKeyId,
            newPublicKeyBase64 = encoded,
            signedByKeyId = "root-1",
            signatureBase64 = Base64.encodeToString(signer.sign(), Base64.NO_WRAP)
        )
    }

    @Test fun persistsRootAndAcceptsOnlyRotationSignedByPinnedRoot() {
        resetStore()
        val root = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val next = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        try {
            val store = ReleaseKeyPinStore(context, "root-1", root.public.encoded)
            assertEquals(setOf("root-1", "release-2"), store.rotate(envelope(root.private, "release-2", next.public.encoded)))
            assertEquals(setOf("release-2"), store.releaseSigningKeys().keys)
            val reloaded = ReleaseKeyPinStore(context, "root-1", root.public.encoded)
            assertEquals(setOf("root-1", "release-2"), reloaded.trustedKeys().keys)
        } finally {
            resetStore()
        }
    }

    @Test fun rejectsRsaTrustKeysBelow2048Bits() {
        resetStore()
        val weak = KeyPairGenerator.getInstance("RSA").apply { initialize(1024) }.generateKeyPair()
        val root = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        try {
            assertThrows(SecurityException::class.java) {
                ReleaseKeyPinStore(context, "weak-root", weak.public.encoded)
            }
            val store = ReleaseKeyPinStore(context, "root-1", root.public.encoded)
            assertThrows(SecurityException::class.java) {
                store.rotate(envelope(root.private, "weak-release", weak.public.encoded))
            }
        } finally {
            resetStore()
        }
    }

    @Test fun rejectsForgedRotationAndRootMismatch() {
        resetStore()
        val root = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val otherRoot = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val next = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        try {
            val store = ReleaseKeyPinStore(context, "root-1", root.public.encoded)
            val forged = envelope(root.private, "release-2", next.public.encoded).copy(signatureBase64 = "AAAA")
            assertThrows(SecurityException::class.java) { store.rotate(forged) }
            assertThrows(SecurityException::class.java) {
                ReleaseKeyPinStore(context, "root-1", otherRoot.public.encoded)
            }
        } finally {
            resetStore()
        }
    }

    private fun revocation(
        rootPrivate: java.security.PrivateKey,
        sequence: Long,
        ids: List<String>
    ): ReleaseKeyPinStore.RevocationEnvelope {
        val canonicalIds = ids.sorted()
        val canonical = "SHRADDHA-RELEASE-KEY-REVOCATION\n$sequence\n${canonicalIds.joinToString(",")}"
            .toByteArray(Charsets.UTF_8)
        val signer = Signature.getInstance("SHA256withRSA")
        signer.initSign(rootPrivate)
        signer.update(canonical)
        return ReleaseKeyPinStore.RevocationEnvelope(
            sequence = sequence,
            revokedKeyIds = ids,
            signatureBase64 = Base64.encodeToString(signer.sign(), Base64.NO_WRAP)
        )
    }

    @Test fun rootSignedRevocationIsMonotonicAndRemovesKeyFromTrustedSet() {
        resetStore()
        val root = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val release = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        try {
            val store = ReleaseKeyPinStore(context, "root-1", root.public.encoded)
            store.rotate(envelope(root.private, "release-2", release.public.encoded))
            assertEquals(setOf("release-2"), store.revoke(revocation(root.private, 1L, listOf("release-2"))))
            assertEquals(setOf("root-1"), store.trustedKeys().keys)
            assertEquals(emptySet<String>(), store.releaseSigningKeys().keys)
            assertThrows(SecurityException::class.java) {
                store.revoke(revocation(root.private, 1L, listOf("release-2")))
            }
            assertThrows(SecurityException::class.java) {
                store.rotate(envelope(root.private, "release-3", release.public.encoded)
                    .copy(signedByKeyId = "release-2"))
            }
            val reloaded = ReleaseKeyPinStore(context, "root-1", root.public.encoded)
            assertEquals(setOf("root-1"), reloaded.trustedKeys().keys)
        } finally {
            resetStore()
        }
    }

    @Test fun rejectsForgedRevocationAndNeverRevokesEmbeddedRoot() {
        resetStore()
        val root = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val other = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        try {
            val store = ReleaseKeyPinStore(context, "root-1", root.public.encoded)
            val forged = revocation(other.private, 1L, listOf("root-1")).copy(signatureBase64 = "AAAA")
            assertThrows(SecurityException::class.java) { store.revoke(forged) }
            assertThrows(IllegalArgumentException::class.java) {
                store.revoke(revocation(root.private, 1L, listOf("root-1")))
            }
        } finally {
            resetStore()
        }
    }

    @Test fun rejectsOversizedEncodedTrustInputsBeforeBase64Decoding() {
        resetStore()
        val root = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val release = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        try {
            val store = ReleaseKeyPinStore(context, "root-1", root.public.encoded)
            val oversizedRotation = ReleaseKeyPinStore.RotationEnvelope(
                newKeyId = "release-2", newPublicKeyBase64 = "A".repeat(8193),
                signedByKeyId = "root-1", signatureBase64 = "A"
            )
            assertThrows(IllegalArgumentException::class.java) { store.rotate(oversizedRotation) }
            store.rotate(envelope(root.private, "release-2", release.public.encoded))
            val oversizedRevocation = ReleaseKeyPinStore.RevocationEnvelope(
                sequence = 1L, revokedKeyIds = listOf("release-2"),
                signatureBase64 = "A".repeat(1025)
            )
            assertThrows(IllegalArgumentException::class.java) { store.revoke(oversizedRevocation) }
            assertEquals(setOf("release-2"), store.releaseSigningKeys().keys)
        } finally {
            resetStore()
        }
    }

    @Test fun rejectsKeyIdReuseAndUnknownRotationSigner() {
        resetStore()
        val root = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val next = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        try {
            val store = ReleaseKeyPinStore(context, "root-1", root.public.encoded)
            store.rotate(envelope(root.private, "release-2", next.public.encoded))
            assertThrows(SecurityException::class.java) {
                store.rotate(envelope(root.private, "release-2", next.public.encoded))
            }
            val unknownSigner = envelope(root.private, "release-3", next.public.encoded).copy(signedByKeyId = "unknown")
            assertThrows(SecurityException::class.java) { store.rotate(unknownSigner) }
        } finally {
            resetStore()
        }
    }
}
