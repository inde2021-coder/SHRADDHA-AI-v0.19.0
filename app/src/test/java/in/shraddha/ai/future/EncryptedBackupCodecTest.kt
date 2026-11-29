package `in`.shraddha.ai.future

import org.junit.Assert.*
import org.junit.Test

class EncryptedBackupCodecTest {
    @Test fun roundTripEncryptsAndRestoresPayload() {
        val plain = """{"schema":"shraddha-backup-v2","notes":"private memory"}"""
        val encrypted = EncryptedBackupCodec.encrypt(plain, "a-long-passphrase-2026".toCharArray())
        assertTrue(encrypted.contains("shraddha-encrypted-backup-v2"))
        assertFalse(encrypted.contains("private memory"))
        assertEquals(plain, EncryptedBackupCodec.decrypt(encrypted, "a-long-passphrase-2026".toCharArray()))
    }

    @Test fun wrongPassphraseIsRejectedAndCleared() {
        val encrypted = EncryptedBackupCodec.encrypt("secret", "correct-passphrase".toCharArray())
        val wrong = "incorrect-passphrase".toCharArray()
        assertThrows(Exception::class.java) {
            EncryptedBackupCodec.decrypt(encrypted, wrong)
        }
        assertTrue(wrong.all { it == '\u0000' })
    }

    @Test fun passphraseBuffersAreClearedAfterLegacyEncryptionAndDecryption() {
        val encryptPassphrase = "a-long-passphrase-2026".toCharArray()
        val encrypted = EncryptedBackupCodec.encrypt("private legacy data", encryptPassphrase)
        assertTrue(encryptPassphrase.all { it == '\u0000' })

        val decryptPassphrase = "a-long-passphrase-2026".toCharArray()
        assertEquals("private legacy data", EncryptedBackupCodec.decrypt(encrypted, decryptPassphrase))
        assertTrue(decryptPassphrase.all { it == '\u0000' })
    }

    @Test fun legacyCodecRejectsOverlongPassphrasesAndClearsTheBuffer() {
        val tooLong = "x".repeat(EncryptedBackupCodec.MAX_PASSPHRASE_LENGTH + 1).toCharArray()
        try {
            EncryptedBackupCodec.encrypt("private data", tooLong)
            throw AssertionError("Overlong legacy passphrase must be rejected")
        } catch (_: IllegalArgumentException) {
            assertTrue(tooLong.all { it == '\u0000' })
        }
    }

    @Test fun plaintextAndUnsupportedEnvelopeAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            EncryptedBackupCodec.encrypt("data", "short".toCharArray())
        }
        assertThrows(Exception::class.java) {
            EncryptedBackupCodec.decrypt("""{"schema":"shraddha-backup-v1"}""", "long-passphrase".toCharArray())
        }
    }
}
