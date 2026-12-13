package `in`.shraddha.ai.future

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Password-protected, portable backup envelope. Never stores the passphrase or device Keystore key. */
object SecureBackupCodec {
    const val MIN_PASSPHRASE_LENGTH = 12
    const val MAX_PASSPHRASE_LENGTH = 128
    private const val ITERATIONS = 210_000
    private const val MAX_PLAINTEXT_BYTES = 1_500_000
    private const val VERSION = "SBA1"
    private val aad = "ShraddhaAI:$VERSION".toByteArray(StandardCharsets.UTF_8)

    fun encrypt(plaintext: String, passphrase: CharArray): String = try {
        require(passphrase.size in MIN_PASSPHRASE_LENGTH..MAX_PASSPHRASE_LENGTH) { "Backup passphrase must contain 12-128 characters" }
        val bytes = plaintext.toByteArray(StandardCharsets.UTF_8)
        var salt: ByteArray? = null
        var iv: ByteArray? = null
        var ciphertext: ByteArray? = null
        try {
            require(bytes.isNotEmpty() && bytes.size <= MAX_PLAINTEXT_BYTES) { "Backup payload is empty or exceeds 1.5 MB" }
            val saltBytes = ByteArray(16).also(SecureRandom()::nextBytes)
            salt = saltBytes
            val ivBytes = ByteArray(12).also(SecureRandom()::nextBytes)
            iv = ivBytes
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, derive(passphrase, saltBytes), GCMParameterSpec(128, ivBytes))
            cipher.updateAAD(aad)
            val encryptedBytes = cipher.doFinal(bytes)
            ciphertext = encryptedBytes
            val encoder = Base64.getUrlEncoder().withoutPadding()
            listOf(VERSION, encoder.encodeToString(saltBytes), encoder.encodeToString(ivBytes), encoder.encodeToString(encryptedBytes)).joinToString(".")
        } finally {
            bytes.fill(0)
            salt?.fill(0)
            iv?.fill(0)
            ciphertext?.fill(0)
        }
    } finally {
        passphrase.fill(0.toChar())
    }

    fun decrypt(envelope: String, passphrase: CharArray): String = try {
        require(passphrase.size in MIN_PASSPHRASE_LENGTH..MAX_PASSPHRASE_LENGTH) { "Backup passphrase must contain 12-128 characters" }
        require(envelope.length in 40..2_100_000) { "Encrypted backup is empty or too large" }
        require(envelope.all { it.code in 0x21..0x7e }) { "Encrypted backup envelope must contain only ASCII data" }
        val parts = envelope.split('.', limit = 4)
        require(parts.size == 4 && parts[0] == VERSION) { "Unsupported or invalid encrypted backup format" }
        val decoder = Base64.getUrlDecoder()
        var salt: ByteArray? = null
        var iv: ByteArray? = null
        var ciphertext: ByteArray? = null
        try {
            val saltBytes = decoder.decode(parts[1])
            salt = saltBytes
            val ivBytes = decoder.decode(parts[2])
            iv = ivBytes
            val ciphertextBytes = decoder.decode(parts[3])
            ciphertext = ciphertextBytes
            require(saltBytes.size == 16 && ivBytes.size == 12 &&
                ciphertextBytes.size in 17..(MAX_PLAINTEXT_BYTES + 16)) {
                "Encrypted backup fields are invalid"
            }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, derive(passphrase, saltBytes), GCMParameterSpec(128, ivBytes))
            cipher.updateAAD(aad)
            val clear = try {
                cipher.doFinal(ciphertextBytes)
            } catch (_: AEADBadTagException) {
                throw IllegalArgumentException("Wrong passphrase or backup integrity check failed")
            }
            try {
                StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(clear)).toString()
            } finally {
                clear.fill(0)
            }
        } finally {
            salt?.fill(0)
            iv?.fill(0)
            ciphertext?.fill(0)
        }
    } finally {
        passphrase.fill(0.toChar())
    }

    private fun derive(passphrase: CharArray, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(passphrase, salt, ITERATIONS, 256)
        return try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            try {
                SecretKeySpec(bytes, "AES")
            } finally {
                bytes.fill(0)
            }
        } finally {
            spec.clearPassword()
        }
    }
}
