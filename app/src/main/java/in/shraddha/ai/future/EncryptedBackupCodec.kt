package `in`.shraddha.ai.future

import java.nio.charset.StandardCharsets
import java.util.Base64
import org.json.JSONObject
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Legacy authenticated backup envelope retained for compatibility with older v2 files. */
object EncryptedBackupCodec {
    const val MIN_PASSPHRASE_LENGTH = 12
    const val MAX_PASSPHRASE_LENGTH = 128
    private const val SCHEMA = "shraddha-encrypted-backup-v2"
    private const val ITERATIONS = 240_000
    private const val MAX_PLAINTEXT = 2_000_000

    fun encrypt(plaintext: String, passphrase: CharArray): String = try {
        require(passphrase.size in MIN_PASSPHRASE_LENGTH..MAX_PASSPHRASE_LENGTH) {
            "Backup passphrase must contain 12-128 characters"
        }
        val clear = plaintext.toByteArray(StandardCharsets.UTF_8)
        var salt: ByteArray? = null
        var iv: ByteArray? = null
        var encrypted: ByteArray? = null
        try {
            require(clear.isNotEmpty() && clear.size <= MAX_PLAINTEXT) { "Backup data is empty or too large" }
            val saltBytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
            salt = saltBytes
            val ivBytes = ByteArray(12).also { SecureRandom().nextBytes(it) }
            iv = ivBytes
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, derive(passphrase, saltBytes), GCMParameterSpec(128, ivBytes))
            val cipherBytes = cipher.doFinal(clear)
            encrypted = cipherBytes
            JSONObject()
                .put("schema", SCHEMA)
                .put("kdf", "PBKDF2-HMAC-SHA256")
                .put("iterations", ITERATIONS)
                .put("cipher", "AES-256-GCM")
                .put("salt", Base64.getEncoder().encodeToString(saltBytes))
                .put("iv", Base64.getEncoder().encodeToString(ivBytes))
                .put("payload", Base64.getEncoder().encodeToString(cipherBytes))
                .toString(2)
        } finally {
            clear.fill(0)
            salt?.fill(0)
            iv?.fill(0)
            encrypted?.fill(0)
        }
    } finally {
        passphrase.fill('\u0000')
    }

    fun decrypt(envelope: String, passphrase: CharArray): String = try {
        require(passphrase.size in MIN_PASSPHRASE_LENGTH..MAX_PASSPHRASE_LENGTH) {
            "Backup passphrase must contain 12-128 characters"
        }
        require(envelope.length in 1..(MAX_PLAINTEXT + 16_384)) { "Backup file is too large" }
        val envelopeBytes = envelope.toByteArray(StandardCharsets.UTF_8)
        try {
            require(envelopeBytes.size <= MAX_PLAINTEXT + 16_384) { "Backup file is too large" }
        } finally {
            envelopeBytes.fill(0)
        }
        val json = JSONObject(envelope)
        require(json.optString("schema") == SCHEMA) { "Unsupported or unencrypted backup format" }
        require(json.optString("kdf") == "PBKDF2-HMAC-SHA256" && json.optString("cipher") == "AES-256-GCM") {
            "Unsupported backup encryption"
        }
        val iterations = json.optInt("iterations", -1)
        require(iterations in 150_000..500_000) { "Backup KDF settings are invalid" }
        var salt: ByteArray? = null
        var iv: ByteArray? = null
        var payload: ByteArray? = null
        try {
            val saltBytes = Base64.getDecoder().decode(json.getString("salt"))
            salt = saltBytes
            val ivBytes = Base64.getDecoder().decode(json.getString("iv"))
            iv = ivBytes
            val payloadBytes = Base64.getDecoder().decode(json.getString("payload"))
            payload = payloadBytes
            require(saltBytes.size == 16 && ivBytes.size == 12 &&
                payloadBytes.size in 17..(MAX_PLAINTEXT + 16)) { "Backup envelope is malformed" }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, derive(passphrase, saltBytes, iterations), GCMParameterSpec(128, ivBytes))
            val clear = try {
                cipher.doFinal(payloadBytes)
            } catch (_: AEADBadTagException) {
                throw IllegalArgumentException("Wrong passphrase or backup integrity check failed")
            }
            try {
                String(clear, StandardCharsets.UTF_8)
            } finally {
                clear.fill(0)
            }
        } finally {
            salt?.fill(0)
            iv?.fill(0)
            payload?.fill(0)
        }
    } finally {
        passphrase.fill('\u0000')
    }

    private fun derive(passphrase: CharArray, salt: ByteArray, iterations: Int = ITERATIONS): SecretKeySpec {
        val spec = PBEKeySpec(passphrase, salt, iterations, 256)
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
