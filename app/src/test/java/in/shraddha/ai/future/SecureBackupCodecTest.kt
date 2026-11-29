package `in`.shraddha.ai.future

import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SecureBackupCodecTest {
    @Test fun encryptsAndDecryptsHindiAndEnglishBackup() {
        val payload = """{"name":"श्रद्धा","project":"Shraddha AI","notes":["नमस्ते","secure memory"]}"""
        val envelope = SecureBackupCodec.encrypt(payload, "correct horse battery".toCharArray())
        assertTrue(envelope.startsWith("SBA1."))
        assertEquals(payload, SecureBackupCodec.decrypt(envelope, "correct horse battery".toCharArray()))
    }

    @Test fun wrongPassphraseIsRejected() {
        val envelope = SecureBackupCodec.encrypt("private data", "correct horse battery".toCharArray())
        try {
            SecureBackupCodec.decrypt(envelope, "incorrect passphrase".toCharArray())
            throw AssertionError("Wrong passphrase must not decrypt")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("Wrong passphrase"))
        }
    }

    @Test fun modifiedCiphertextFailsAuthentication() {
        val envelope = SecureBackupCodec.encrypt("private data", "correct horse battery".toCharArray())
        val parts = envelope.split('.').toMutableList()
        val ciphertext = Base64.getUrlDecoder().decode(parts[3])
        ciphertext[0] = (ciphertext[0].toInt() xor 0x01).toByte()
        parts[3] = Base64.getUrlEncoder().withoutPadding().encodeToString(ciphertext)
        val tampered = parts.joinToString(".")
        try {
            SecureBackupCodec.decrypt(tampered, "correct horse battery".toCharArray())
            throw AssertionError("Tampered backup must fail authentication")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun clearsPassphraseBuffersAfterSuccessfulEncryptionAndDecryption() {
        val encryptPassphrase = "correct horse battery".toCharArray()
        val envelope = SecureBackupCodec.encrypt("private backup", encryptPassphrase)
        assertTrue(encryptPassphrase.all { it == '\u0000' })

        val decryptPassphrase = "correct horse battery".toCharArray()
        assertEquals("private backup", SecureBackupCodec.decrypt(envelope, decryptPassphrase))
        assertTrue(decryptPassphrase.all { it == '\u0000' })
    }

    @Test fun clearsPassphraseBufferWhenAuthenticationFails() {
        val envelope = SecureBackupCodec.encrypt("private backup", "correct horse battery".toCharArray())
        val wrongPassphrase = "incorrect passphrase".toCharArray()
        try {
            SecureBackupCodec.decrypt(envelope, wrongPassphrase)
            throw AssertionError("Wrong passphrase must fail")
        } catch (_: IllegalArgumentException) {
            assertTrue(wrongPassphrase.all { it == '\u0000' })
        }
    }

    @Test fun clearsPassphraseBufferWhenEncryptionRejectsWeakInput() {
        val weakPassphrase = "short".toCharArray()
        try {
            SecureBackupCodec.encrypt("private backup", weakPassphrase)
            throw AssertionError("Weak passphrase must fail")
        } catch (_: IllegalArgumentException) {
            assertTrue(weakPassphrase.all { it == '\u0000' })
        }
    }

    @Test fun enforcesPlaintextLimitInUtf8BytesAndClearsPassphrase() {
        val passphrase = "correct horse battery".toCharArray()
        val multibytePayload = "😀".repeat(400_000)
        try {
            SecureBackupCodec.encrypt(multibytePayload, passphrase)
            throw AssertionError("Oversized UTF-8 backup must be rejected")
        } catch (_: IllegalArgumentException) {
            assertTrue(passphrase.all { it == '\u0000' })
        }
    }

    @Test fun rejectsAndClearsPassphrasesLongerThanTheUiLimit() {
        val tooLong = "x".repeat(SecureBackupCodec.MAX_PASSPHRASE_LENGTH + 1).toCharArray()
        try {
            SecureBackupCodec.encrypt("private backup", tooLong)
            throw AssertionError("Overlong passphrase must be rejected")
        } catch (_: IllegalArgumentException) {
            assertTrue(tooLong.all { it == '\u0000' })
        }
    }

    @Test fun rejectsAndClearsOverlongPassphraseDuringDecryption() {
        val envelope = SecureBackupCodec.encrypt("private backup", "correct horse battery".toCharArray())
        val tooLong = "x".repeat(SecureBackupCodec.MAX_PASSPHRASE_LENGTH + 1).toCharArray()
        try {
            SecureBackupCodec.decrypt(envelope, tooLong)
            throw AssertionError("Overlong decryption passphrase must be rejected")
        } catch (_: IllegalArgumentException) {
            assertTrue(tooLong.all { it == '\u0000' })
        }
    }

    @Test fun rejectsNonAsciiEnvelopeAndClearsPassphrase() {
        val passphrase = "correct horse battery".toCharArray()
        try {
            SecureBackupCodec.decrypt("SBA1." + "😀".repeat(20), passphrase)
            throw AssertionError("Non-ASCII envelope data must be rejected")
        } catch (_: IllegalArgumentException) {
            assertTrue(passphrase.all { it == '\u0000' })
        }
    }

    @Test fun clearsPassphraseWhenDecryptRejectsUnsupportedEnvelope() {
        val passphrase = "correct horse battery".toCharArray()
        try {
            SecureBackupCodec.decrypt("SBA9.a.b.c", passphrase)
            throw AssertionError("Unsupported envelope must fail")
        } catch (_: IllegalArgumentException) {
            assertTrue(passphrase.all { it == '\u0000' })
        }
    }

    @Test fun rejectsWeakPassphrasesAndUnsupportedVersions() {
        try {
            SecureBackupCodec.encrypt("data", "short".toCharArray())
            throw AssertionError("Weak passphrase should be rejected")
        } catch (_: IllegalArgumentException) { }
        try {
            SecureBackupCodec.decrypt("SBA9.a.b.c", "correct horse battery".toCharArray())
            throw AssertionError("Unknown version should be rejected")
        } catch (_: IllegalArgumentException) { }
    }
}
