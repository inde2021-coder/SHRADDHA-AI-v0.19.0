package `in`.shraddha.ai.brain

import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Cross-device portable backup for explicitly exported local memory records.
 * Uses a user-held passphrase (never Android Keystore) so another device can restore it.
 * The caller must obtain the passphrase through a masked local UI and clear its char array.
 */
object PortableMemoryArchive {
    private val MAGIC = "SHRADDHA-MEMORY-ANDROID-V1".toByteArray(Charsets.US_ASCII)
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val KEY_BITS = 256
    private const val ITERATIONS = 310_000
    private const val MAX_ARCHIVE_BYTES = 4 * 1024 * 1024
    private const val MAX_RECORDS = 100
    private const val MAX_TOTAL_CHARS = 250_000

    fun encrypt(records: List<UnifiedMemoryRepository.MemoryRecord>, passphrase: CharArray): ByteArray {
        require(passphrase.size >= 12) { "Backup passphrase must contain at least 12 characters." }
        MemorySyncPolicy.validateBackupRecords(records)
        val json = JSONObject().put("version", 1).put("records", JSONArray().apply {
            records.sortedBy { it.key }.forEach { record ->
                put(JSONObject().put("key", record.key).put("value", record.value))
            }
        }).toString().toByteArray(Charsets.UTF_8)
        var salt: ByteArray? = null
        var iv: ByteArray? = null
        var key: ByteArray? = null
        var encrypted: ByteArray? = null
        return try {
            require(json.size <= MAX_ARCHIVE_BYTES - 128) { "Memory backup is too large." }
            val generatedSalt = ByteArray(SALT_BYTES).apply { SecureRandom().nextBytes(this) }
            salt = generatedSalt
            val generatedIv = ByteArray(IV_BYTES).apply { SecureRandom().nextBytes(this) }
            iv = generatedIv
            val derivedKey = derive(passphrase, generatedSalt)
            key = derivedKey
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(derivedKey, "AES"), GCMParameterSpec(128, generatedIv))
            cipher.updateAAD(MAGIC)
            val encryptedBytes = cipher.doFinal(json)
            encrypted = encryptedBytes
            val archiveSize = MAGIC.size + generatedSalt.size + generatedIv.size + encryptedBytes.size
            require(archiveSize <= MAX_ARCHIVE_BYTES) { "Memory backup is too large." }
            ByteArray(archiveSize).also { archive ->
                var offset = 0
                MAGIC.copyInto(archive, offset); offset += MAGIC.size
                generatedSalt.copyInto(archive, offset); offset += generatedSalt.size
                generatedIv.copyInto(archive, offset); offset += generatedIv.size
                encryptedBytes.copyInto(archive, offset)
            }
        } finally {
            encrypted?.fill(0)
            key?.fill(0)
            salt?.fill(0)
            iv?.fill(0)
            json.fill(0)
        }
    }

    fun decrypt(archive: ByteArray, passphrase: CharArray): List<UnifiedMemoryRepository.MemoryRecord> {
        require(passphrase.size >= 12) { "Backup passphrase must contain at least 12 characters." }
        require(archive.size in (MAGIC.size + SALT_BYTES + IV_BYTES + 16)..MAX_ARCHIVE_BYTES) {
            "Memory archive size is invalid."
        }
        val header = archive.copyOfRange(0, MAGIC.size)
        require(header.contentEquals(MAGIC)) { "Unsupported memory archive format." }
        val saltStart = MAGIC.size
        val ivStart = saltStart + SALT_BYTES
        val payloadStart = ivStart + IV_BYTES
        val salt = archive.copyOfRange(saltStart, ivStart)
        val iv = archive.copyOfRange(ivStart, payloadStart)
        val encrypted = archive.copyOfRange(payloadStart, archive.size)
        var key: ByteArray? = null
        val clear = try {
            val derivedKey = derive(passphrase, salt)
            key = derivedKey
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(derivedKey, "AES"), GCMParameterSpec(128, iv))
            cipher.updateAAD(MAGIC)
            cipher.doFinal(encrypted)
        } catch (error: Exception) {
            throw IllegalArgumentException("Memory archive authentication failed; passphrase or archive is incorrect.", error)
        } finally {
            key?.fill(0)
            salt.fill(0)
            iv.fill(0)
            encrypted.fill(0)
        }
        return try {
            require(clear.size <= MAX_ARCHIVE_BYTES) { "Decrypted memory data is too large." }
            val root = JSONObject(clear.toString(Charsets.UTF_8))
            require(root.optInt("version", -1) == 1) { "Unsupported memory archive version." }
            val array = root.optJSONArray("records") ?: error("Memory archive records are missing.")
            require(array.length() <= MAX_RECORDS) { "Memory archive contains too many records." }
            var total = 0
            val records = (0 until array.length()).map { index ->
                val item = array.optJSONObject(index) ?: error("Memory archive record is invalid.")
                val record = UnifiedMemoryRepository.MemoryRecord(
                    item.getString("key"), item.getString("value")
                )
                total += record.key.length + record.value.length
                require(total <= MAX_TOTAL_CHARS) { "Memory archive exceeds the record size budget." }
                record
            }
            MemorySyncPolicy.validateBackupRecords(records)
            records
        } finally {
            clear.fill(0)
            header.fill(0)
        }
    }

    private fun derive(passphrase: CharArray, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(passphrase, salt, ITERATIONS, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
