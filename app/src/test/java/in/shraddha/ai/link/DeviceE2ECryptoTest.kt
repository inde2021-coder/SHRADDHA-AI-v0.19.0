package `in`.shraddha.ai.link

import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class DeviceE2ECryptoTest {
    private val session = "session_123456789012"
    private val deviceA = "a".repeat(24)
    private val deviceB = "b".repeat(24)

    @Test fun p256PeersDeriveSameKeyAndFingerprint() {
        val android = DeviceE2ECrypto.create()
        val windows = DeviceE2ECrypto.create()
        val (androidKey, androidFingerprint) =
            android.derivePeerKey(windows.publicKeyBase64(), session, deviceA, deviceB)
        val (windowsKey, windowsFingerprint) =
            windows.derivePeerKey(android.publicKeyBase64(), session, deviceB, deviceA)
        assertArrayEquals(androidKey, windowsKey)
        assertEquals(androidFingerprint, windowsFingerprint)
        androidKey.fill(0)
        windowsKey.fill(0)
    }

    @Test fun peerKeyAndFingerprintAreBoundToTheSameSession() {
        val alice = DeviceE2ECrypto.create()
        val bob = DeviceE2ECrypto.create()
        val (firstKey, firstFingerprint) =
            alice.derivePeerKey(bob.publicKeyBase64(), "session_one_123456", deviceA, deviceB)
        val (secondKey, secondFingerprint) =
            alice.derivePeerKey(bob.publicKeyBase64(), "session_two_123456", deviceA, deviceB)
        assertNotEquals(firstKey.toList(), secondKey.toList())
        assertNotEquals(firstFingerprint, secondFingerprint)
        firstKey.fill(0)
        secondKey.fill(0)
    }

    @Test fun rejectsDelimiterInjectionAndNonCanonicalPeerIdentifiers() {
        val local = DeviceE2ECrypto.create()
        val peer = DeviceE2ECrypto.create().publicKeyBase64()
        listOf(
            Triple("session_123456789012|other", deviceA, deviceB),
            Triple(session, "a".repeat(23) + "|", deviceB),
            Triple(session, deviceA, "b".repeat(23) + "|"),
            Triple(session, "A".repeat(24), deviceB),
            Triple(session, deviceA, deviceA),
            Triple("short", deviceA, deviceB)
        ).forEach { (sessionId, localId, peerId) ->
            assertThrows(IllegalArgumentException::class.java) {
                local.derivePeerKey(peer, sessionId, localId, peerId)
            }
        }
    }

    @Test fun visualFrameAadBindsCanonicalSessionPeersTypeAndSequence() {
        assertArrayEquals(
            "$session|$deviceA|$deviceB|visual_frame|2|42".toByteArray(Charsets.UTF_8),
            DeviceE2ECrypto.visualFrameAad(session, deviceA, deviceB, 2, 42L)
        )
        listOf(
            Triple("session|other", deviceA, deviceB),
            Triple(session, deviceA, deviceA),
            Triple(session, "a".repeat(23) + "|", deviceB)
        ).forEach { (sessionId, source, target) ->
            assertThrows(IllegalArgumentException::class.java) {
                DeviceE2ECrypto.visualFrameAad(sessionId, source, target, 1, 1L)
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            DeviceE2ECrypto.visualFrameAad(session, deviceA, deviceB, 3, 1L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            DeviceE2ECrypto.visualFrameAad(session, deviceA, deviceB, 1, 0L)
        }
    }

    @Test fun aesGcmAuthenticatesPayloadAndAssociatedData() {
        val alice = DeviceE2ECrypto.create()
        val bob = DeviceE2ECrypto.create()
        val keyA = alice.derivePeerKey(bob.publicKeyBase64(), session, deviceA, deviceB).first
        val keyB = bob.derivePeerKey(alice.publicKeyBase64(), session, deviceB, deviceA).first
        val aad = "$session|$deviceA|$deviceB|remote_action".toByteArray()
        val plain = """{"kind":"back"}""".toByteArray()
        val sealed = DeviceE2ECrypto.encrypt(keyA, plain, aad)
        assertArrayEquals(plain, DeviceE2ECrypto.decrypt(keyB, sealed.nonce, sealed.ciphertext, aad))
        assertThrows(javax.crypto.AEADBadTagException::class.java) {
            DeviceE2ECrypto.decrypt(keyB, sealed.nonce, sealed.ciphertext, "wrong".toByteArray())
        }
        keyA.fill(0)
        keyB.fill(0)
    }

    @Test fun quickShareCategoryAndOneTimeRequestAreBoundToAesGcmAad() {
        val sender = DeviceE2ECrypto.create()
        val receiver = DeviceE2ECrypto.create()
        val senderKey = sender.derivePeerKey(receiver.publicKeyBase64(), session, deviceA, deviceB).first
        val receiverKey = receiver.derivePeerKey(sender.publicKeyBase64(), session, deviceB, deviceA).first
        val requestId = "shareRequest123456"
        val aad = "$session|$deviceA|$deviceB|data_share_payload|$requestId|media".toByteArray(Charsets.UTF_8)
        val payload = """{"fileName":"photo.jpg","sizeBytes":4,"sha256":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","payload":"/////w=="}""".toByteArray()
        val sealed = DeviceE2ECrypto.encrypt(senderKey, payload, aad)
        assertArrayEquals(payload, DeviceE2ECrypto.decrypt(receiverKey, sealed.nonce, sealed.ciphertext, aad))
        val wrongCategory = "$session|$deviceA|$deviceB|data_share_payload|$requestId|documents".toByteArray()
        assertThrows(javax.crypto.AEADBadTagException::class.java) {
            DeviceE2ECrypto.decrypt(receiverKey, sealed.nonce, sealed.ciphertext, wrongCategory)
        }
        senderKey.fill(0)
        receiverKey.fill(0)
    }

    @Test fun peersWithDifferentEphemeralKeysDoNotDeriveSameSecret() {
        val a = DeviceE2ECrypto.create()
        val b = DeviceE2ECrypto.create()
        val c = DeviceE2ECrypto.create()
        val ab = a.derivePeerKey(b.publicKeyBase64(), session, deviceA, deviceB).first
        val ac = a.derivePeerKey(c.publicKeyBase64(), session, deviceA, "c".repeat(24)).first
        assertNotEquals(ab.toList(), ac.toList())
        ab.fill(0)
        ac.fill(0)
    }

    @Test fun rejectsNonP256PeerKeysAndNonCanonicalBase64() {
        val local = DeviceE2ECrypto.create()
        val wrongCurveKey = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp384r1"))
        }.generateKeyPair().public.encoded
        val wrongCurveBase64 = java.util.Base64.getEncoder().encodeToString(wrongCurveKey)
        assertThrows(IllegalArgumentException::class.java) {
            local.derivePeerKey(wrongCurveBase64, session, deviceA, deviceB)
        }
        val peer = DeviceE2ECrypto.create().publicKeyBase64()
        assertThrows(IllegalArgumentException::class.java) {
            local.derivePeerKey(peer.trimEnd('='), session, deviceA, deviceB)
        }
        assertThrows(IllegalArgumentException::class.java) {
            local.derivePeerKey("A".repeat(10_000), session, deviceA, deviceB)
        }
    }

    @Test fun rejectsOversizedAadAndEncodedCiphertextBeforeDecoding() {
        val key = ByteArray(32) { 7 }
        assertThrows(IllegalArgumentException::class.java) {
            DeviceE2ECrypto.encrypt(key, byteArrayOf(1), ByteArray(1_025))
        }
        assertThrows(IllegalArgumentException::class.java) {
            DeviceE2ECrypto.decrypt(key, "A".repeat(16), "A".repeat(3_333_357), byteArrayOf())
        }
        key.fill(0)
    }
}
