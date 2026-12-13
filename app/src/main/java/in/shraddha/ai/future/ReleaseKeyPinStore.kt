package `in`.shraddha.ai.future

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.security.KeyFactory
import java.security.KeyStore
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties

/**
 * Encrypted, monotonic release-key pin store.
 *
 * The first root key must be supplied by trusted application code/release packaging.
 * This class intentionally cannot invent, download, or trust a first key from the network.
 * Subsequent rotations must be authorized by a currently pinned RSA key.
 */
class ReleaseKeyPinStore(
    context: Context,
    private val embeddedRootKeyId: String,
    embeddedRootPublicKey: ByteArray
) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val rootKey = embeddedRootPublicKey.copyOf()
    private val appContext = context.applicationContext

    data class RotationEnvelope(
        val newKeyId: String,
        val newPublicKeyBase64: String,
        val signedByKeyId: String,
        val signatureBase64: String
    )

    /** Root-authorized emergency revocation; sequence numbers prevent replay. */
    data class RevocationEnvelope(
        val sequence: Long,
        val revokedKeyIds: List<String>,
        val signatureBase64: String
    )

    init {
        require(embeddedRootKeyId.matches(KEY_ID)) { "Invalid embedded root key ID." }
        require(rootKey.isNotEmpty() && rootKey.size <= MAX_KEY_BYTES) { "Invalid embedded root public key." }
        validatedRsaPublicKey(rootKey)
        val existing = readPins()
        try {
            if (existing.isEmpty()) {
                writePins(mapOf(embeddedRootKeyId to rootKey))
            } else {
                val storedRoot = existing[embeddedRootKeyId]
                    ?: throw SecurityException("Embedded root key is absent from the persisted trust store.")
                if (!MessageDigestCompat.constantTimeEquals(storedRoot, rootKey)) {
                    throw SecurityException("Persisted root key does not match the trusted application root.")
                }
            }
        } finally {
            existing.values.forEach { it.fill(0) }
        }
    }

    @Synchronized
    fun trustedKeys(): Map<String, ByteArray> {
        val revoked = readRevocations().first
        val pins = readPins()
        return try {
            pins.filterKeys { it !in revoked }.mapValues { (_, bytes) -> bytes.copyOf() }
        } finally {
            pins.values.forEach { it.fill(0) }
        }
    }

    /** Manifest signing excludes the offline root; it is reserved for trust administration. */
    @Synchronized
    fun releaseSigningKeys(): Map<String, ByteArray> {
        val revoked = readRevocations().first
        val pins = readPins()
        return try {
            pins.filterKeys { it != embeddedRootKeyId && it !in revoked }
                .mapValues { (_, bytes) -> bytes.copyOf() }
        } finally {
            pins.values.forEach { it.fill(0) }
        }
    }

    /**
     * Applies a root-signed, monotonic emergency revocation list.
     * A compromised release key cannot revoke peers or restore itself; only the
     * embedded offline root authorizes this operation. Root replacement/revocation
     * requires a separately trusted application update.
     */
    @Synchronized
    fun revoke(envelope: RevocationEnvelope): Set<String> {
        require(envelope.sequence > 0L) { "Revocation sequence must be positive." }
        require(envelope.signatureBase64.length in 1..1024) { "Revocation signature encoding exceeds the size limit." }
        require(envelope.revokedKeyIds.isNotEmpty() && envelope.revokedKeyIds.size <= MAX_KEYS) {
            "Revocation list size is invalid."
        }
        require(envelope.revokedKeyIds.distinct().size == envelope.revokedKeyIds.size) {
            "Revocation list contains duplicate key IDs."
        }
        require(envelope.revokedKeyIds.all { it.matches(KEY_ID) }) {
            "Invalid key ID in revocation list."
        }
        val (alreadyRevoked, currentSequence) = readRevocations()
        if (envelope.sequence <= currentSequence) {
            throw SecurityException("Revocation sequence is stale or has already been applied.")
        }
        val pins = readPins()
        val referencesUnknownKey = try {
            envelope.revokedKeyIds.any { it !in pins }
        } finally {
            pins.values.forEach { it.fill(0) }
        }
        if (referencesUnknownKey) {
            throw SecurityException("Revocation list references a key that is not pinned.")
        }
        val canonicalIds = envelope.revokedKeyIds.sorted()
        val canonical = "SHRADDHA-RELEASE-KEY-REVOCATION\n${envelope.sequence}\n${canonicalIds.joinToString(",")}"
            .toByteArray(Charsets.UTF_8)
        var signatureBytes: ByteArray? = null
        try {
            signatureBytes = try {
                Base64.decode(envelope.signatureBase64, Base64.DEFAULT)
            } catch (error: Exception) {
                throw SecurityException("Revocation signature encoding is invalid.", error)
            }
            val verifier = Signature.getInstance("SHA256withRSA")
            verifier.initVerify(KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(rootKey)))
            verifier.update(canonical)
            if (!verifier.verify(signatureBytes)) {
                throw SecurityException("Emergency revocation signature is invalid.")
            }
        } finally {
            canonical.fill(0)
            signatureBytes?.fill(0)
        }
        // Verify the root signature before rejecting an attempt to revoke the embedded
        // root. This keeps forged envelopes classified as authentication failures while a
        // correctly root-signed but forbidden root revocation remains a policy rejection.
        if (embeddedRootKeyId in canonicalIds) {
            throw IllegalArgumentException("The embedded root cannot be revoked remotely.")
        }
        val updated = alreadyRevoked + canonicalIds
        writeRevocations(updated, envelope.sequence)
        return updated
    }

    @Synchronized
    fun rotate(envelope: RotationEnvelope): Set<String> {
        require(envelope.newKeyId.matches(KEY_ID)) { "Invalid rotated key ID." }
        require(envelope.signedByKeyId.matches(KEY_ID)) { "Invalid signing key ID." }
        require(envelope.newKeyId != embeddedRootKeyId) { "The root key cannot be replaced by a rotation envelope." }
        require(envelope.newPublicKeyBase64.length in 1..8192 &&
            envelope.signatureBase64.length in 1..1024) {
            "Release key rotation payload exceeds the size limit."
        }
        val current = readPins()
        if (current.containsKey(envelope.newKeyId)) {
            throw SecurityException("Release key IDs are immutable and cannot be reused.")
        }
        if (current.size >= MAX_KEYS) throw SecurityException("Release trust store is full.")
        val newKeyBytes = try {
            Base64.decode(envelope.newPublicKeyBase64, Base64.NO_WRAP)
        } catch (error: Exception) {
            throw SecurityException("Rotated public key encoding is invalid.", error)
        }
        var signerBytesForCleanup: ByteArray? = null
        var canonicalForCleanup: ByteArray? = null
        var signatureForCleanup: ByteArray? = null
        try {
            require(newKeyBytes.isNotEmpty() && newKeyBytes.size <= MAX_KEY_BYTES) {
                "Rotated public key exceeds the size limit."
            }
            validatedRsaPublicKey(newKeyBytes)
            val revoked = readRevocations().first
            if (envelope.signedByKeyId in revoked) {
                throw SecurityException("A revoked release key cannot authorize another key rotation.")
            }
            val signerBytes = current[envelope.signedByKeyId]
                ?: throw SecurityException("Rotation signer is not currently trusted.")
            signerBytesForCleanup = signerBytes
            val canonical = "SHRADDHA-RELEASE-KEY-ROTATION\n${envelope.newKeyId}\n${envelope.newPublicKeyBase64}"
                .toByteArray(Charsets.UTF_8)
            canonicalForCleanup = canonical
            val signatureBytes = try {
                Base64.decode(envelope.signatureBase64, Base64.DEFAULT)
            } catch (error: Exception) {
                throw SecurityException("Rotation signature encoding is invalid.", error)
            }
            signatureForCleanup = signatureBytes
            val verifier = Signature.getInstance("SHA256withRSA")
            verifier.initVerify(KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(signerBytes)))
            verifier.update(canonical)
            if (!verifier.verify(signatureBytes)) {
                throw SecurityException("Release key rotation signature is invalid.")
            }
            val updated = current + (envelope.newKeyId to newKeyBytes)
            writePins(updated)
            return updated.keys - revoked
        } finally {
            newKeyBytes.fill(0)
            signerBytesForCleanup?.fill(0)
            canonicalForCleanup?.fill(0)
            signatureForCleanup?.fill(0)
            current.values.forEach { it.fill(0) }
        }
    }

    private fun readRevocations(): Pair<Set<String>, Long> {
        val encoded = prefs.getString(REVOCATION_DATA, null) ?: return emptySet<String>() to 0L
        val encodedIv = prefs.getString(REVOCATION_IV, null) ?: ""
        if (encodedIv.length > 64 || encoded.length > MAX_BASE64_CIPHERTEXT_CHARS) {
            throw SecurityException("Release revocation state exceeds its encoded size limit.")
        }
        val iv = try { Base64.decode(encodedIv, Base64.NO_WRAP) }
            catch (error: Exception) { throw SecurityException("Release revocation IV is corrupt.", error) }
        val ciphertext = try { Base64.decode(encoded, Base64.NO_WRAP) }
            catch (error: Exception) { iv.fill(0); throw SecurityException("Release revocation data is corrupt.", error) }
        if (iv.size != GCM_IV_BYTES || ciphertext.size !in 1..MAX_CIPHERTEXT_BYTES) {
            iv.fill(0)
            ciphertext.fill(0)
            throw SecurityException("Release revocation state size is invalid.")
        }
        val plain = try {
            decrypt(key(), iv, ciphertext, REVOCATION_AAD)
        } catch (error: Exception) {
            iv.fill(0)
            ciphertext.fill(0)
            throw SecurityException("Release revocation state authentication failed.", error)
        }
        return try {
            val json = JSONObject(String(plain, Charsets.UTF_8))
            val sequence = json.getLong("sequence")
            require(sequence >= 0L)
            val array = json.getJSONArray("revoked")
            require(array.length() <= MAX_KEYS)
            val ids = (0 until array.length()).map { array.getString(it) }
            require(ids.distinct().size == ids.size && ids.all { it.matches(KEY_ID) && it != embeddedRootKeyId })
            ids.toSet() to sequence
        } catch (error: Exception) {
            throw SecurityException("Release revocation state could not be validated.", error)
        } finally {
            plain.fill(0)
            ciphertext.fill(0)
            iv.fill(0)
        }
    }

    private fun writeRevocations(revoked: Set<String>, sequence: Long) {
        require(revoked.size <= MAX_KEYS && sequence >= 0L)
        val plain = JSONObject()
            .put("sequence", sequence)
            .put("revoked", org.json.JSONArray().apply { revoked.sorted().forEach { put(it) } })
            .toString().toByteArray(Charsets.UTF_8)
        var iv: ByteArray? = null
        var ciphertext: ByteArray? = null
        try {
            val encrypted = encrypt(key(), plain, REVOCATION_AAD)
            iv = encrypted.first
            ciphertext = encrypted.second
            check(prefs.edit()
                .putString(REVOCATION_IV, Base64.encodeToString(encrypted.first, Base64.NO_WRAP))
                .putString(REVOCATION_DATA, Base64.encodeToString(encrypted.second, Base64.NO_WRAP))
                .commit()) { "Could not persist emergency release revocations." }
        } finally {
            plain.fill(0)
            iv?.fill(0)
            ciphertext?.fill(0)
        }
    }

    private fun readPins(): Map<String, ByteArray> {
        val encoded = prefs.getString(PIN_DATA, null) ?: return emptyMap()
        val encodedIv = prefs.getString(PIN_IV, null) ?: ""
        if (encodedIv.length > 64 || encoded.length > MAX_BASE64_CIPHERTEXT_CHARS) {
            throw SecurityException("Release trust store exceeds its encoded size limit.")
        }
        val iv = try { Base64.decode(encodedIv, Base64.NO_WRAP) }
            catch (error: Exception) { throw SecurityException("Release trust store IV is corrupt.", error) }
        val ciphertext = try { Base64.decode(encoded, Base64.NO_WRAP) }
            catch (error: Exception) { iv.fill(0); throw SecurityException("Release trust store data is corrupt.", error) }
        if (iv.size != GCM_IV_BYTES || ciphertext.size !in 1..MAX_CIPHERTEXT_BYTES) {
            iv.fill(0)
            ciphertext.fill(0)
            throw SecurityException("Release trust store size is invalid.")
        }
        val plain = try {
            decrypt(key(), iv, ciphertext)
        } catch (error: Exception) {
            iv.fill(0)
            ciphertext.fill(0)
            throw SecurityException("Release trust store authentication failed.", error)
        }
        val decodedKeys = mutableListOf<ByteArray>()
        return try {
            val json = JSONObject(String(plain, Charsets.UTF_8))
            require(json.length() in 1..MAX_KEYS) { "Release trust store key count is invalid." }
            buildMap {
                val iterator = json.keys()
                while (iterator.hasNext()) {
                    val id = iterator.next()
                    require(id.matches(KEY_ID)) { "Release trust store contains an invalid key ID." }
                    val bytes = Base64.decode(json.getString(id), Base64.NO_WRAP)
                    decodedKeys += bytes
                    require(bytes.isNotEmpty() && bytes.size <= MAX_KEY_BYTES) { "Stored public key size is invalid." }
                    KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(bytes))
                    put(id, bytes)
                }
            }
        } catch (error: Exception) {
            decodedKeys.forEach { it.fill(0) }
            throw SecurityException("Release trust store could not be validated.", error)
        } finally {
            plain.fill(0)
            ciphertext.fill(0)
            iv.fill(0)
        }
    }

    private fun writePins(pins: Map<String, ByteArray>) {
        require(pins.size in 1..MAX_KEYS)
        val json = JSONObject()
        pins.toSortedMap().forEach { (id, bytes) ->
            require(id.matches(KEY_ID) && bytes.size in 1..MAX_KEY_BYTES)
            json.put(id, Base64.encodeToString(bytes, Base64.NO_WRAP))
        }
        val plain = json.toString().toByteArray(Charsets.UTF_8)
        var iv: ByteArray? = null
        var ciphertext: ByteArray? = null
        try {
            val encrypted = encrypt(key(), plain)
            iv = encrypted.first
            ciphertext = encrypted.second
            check(prefs.edit()
                .putString(PIN_IV, Base64.encodeToString(encrypted.first, Base64.NO_WRAP))
                .putString(PIN_DATA, Base64.encodeToString(encrypted.second, Base64.NO_WRAP))
                .commit()) { "Could not persist release trust anchors." }
        } finally {
            plain.fill(0)
            iv?.fill(0)
            ciphertext?.fill(0)
        }
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            ).setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    /**
     * Android Keystore enforces randomized encryption for this key. Let the provider
     * generate the GCM IV, then persist that exact IV beside the ciphertext for decryption.
     */
    private fun encrypt(
        key: SecretKey,
        plain: ByteArray,
        aad: ByteArray = AAD
    ): Pair<ByteArray, ByteArray> {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(aad)
        val ciphertext = cipher.doFinal(plain)
        val generatedIv = cipher.iv?.copyOf()
            ?: throw SecurityException("Android Keystore did not provide a GCM IV.")
        if (generatedIv.size != GCM_IV_BYTES) {
            generatedIv.fill(0)
            ciphertext.fill(0)
            throw SecurityException("Android Keystore returned an invalid GCM IV.")
        }
        return generatedIv to ciphertext
    }

    private fun decrypt(
        key: SecretKey,
        iv: ByteArray,
        ciphertext: ByteArray,
        aad: ByteArray = AAD
    ): ByteArray = Cipher.getInstance("AES/GCM/NoPadding").run {
        init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        updateAAD(aad)
        doFinal(ciphertext)
    }

    private object MessageDigestCompat {
        fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean =
            java.security.MessageDigest.isEqual(a, b)
    }

    companion object {
        /** Returns null when the trusted release root has not been provisioned by the build pipeline. */
        fun fromBuildConfig(context: Context): ReleaseKeyPinStore? {
            val keyId = `in`.shraddha.ai.BuildConfig.RELEASE_ROOT_KEY_ID.trim()
            val encoded = `in`.shraddha.ai.BuildConfig.RELEASE_ROOT_PUBLIC_KEY_B64.trim()
            val releaseKeyId = `in`.shraddha.ai.BuildConfig.RELEASE_SIGNING_KEY_ID.trim()
            val releasePublicKeyB64 = `in`.shraddha.ai.BuildConfig.RELEASE_SIGNING_PUBLIC_KEY_B64.trim()
            val rotationSignatureB64 = `in`.shraddha.ai.BuildConfig.RELEASE_SIGNING_KEY_ROTATION_SIGNATURE_B64.trim()
            val hasAnyReleasePin = releaseKeyId.isNotBlank() ||
                releasePublicKeyB64.isNotBlank() || rotationSignatureB64.isNotBlank()
            if (keyId.isBlank() && encoded.isBlank() && !hasAnyReleasePin) return null
            require(keyId.isNotBlank() && encoded.isNotBlank()) {
                "Release root key ID and public key must be provisioned together."
            }
            val publicKey = try {
                require(encoded.length <= 8192) { "Embedded release root key exceeds the size limit." }
                Base64.decode(encoded, Base64.DEFAULT)
            } catch (error: Exception) {
                throw SecurityException("Embedded release root public key is not valid Base64.", error)
            }
            val store = try {
                ReleaseKeyPinStore(context, keyId, publicKey)
            } finally {
                publicKey.fill(0)
            }

            if (hasAnyReleasePin) {
                require(releaseKeyId.isNotBlank() && releasePublicKeyB64.isNotBlank() &&
                    rotationSignatureB64.isNotBlank()) {
                    "Release signing key ID, public key, and root-signed rotation signature must be provisioned together."
                }
                require(releaseKeyId.matches(KEY_ID)) { "Provisioned release signing key ID is invalid." }
                require(releasePublicKeyB64.length in 1..8192 && rotationSignatureB64.length in 1..1024) {
                    "Provisioned release key material exceeds the size limit."
                }
                val releasePublicKey = try {
                    Base64.decode(releasePublicKeyB64, Base64.DEFAULT)
                } catch (error: Exception) {
                    throw SecurityException("Provisioned release signing public key is not valid Base64.", error)
                }
                var existingPins: Map<String, ByteArray> = emptyMap()
                try {
                    require(releasePublicKey.size in 1..MAX_KEY_BYTES) { "Provisioned release signing public key size is invalid." }
                    validatedRsaPublicKey(releasePublicKey)
                    existingPins = store.trustedKeys()
                    val alreadyPinned = existingPins[releaseKeyId]
                    if (alreadyPinned != null) {
                        if (!MessageDigestCompat.constantTimeEquals(alreadyPinned, releasePublicKey)) {
                            throw SecurityException("Provisioned release key ID is already pinned to different key bytes.")
                        }
                    } else {
                        store.rotate(
                            RotationEnvelope(
                                newKeyId = releaseKeyId,
                                newPublicKeyBase64 = releasePublicKeyB64,
                                signedByKeyId = keyId,
                                signatureBase64 = rotationSignatureB64
                            )
                        )
                    }
                } finally {
                    releasePublicKey.fill(0)
                    existingPins.values.forEach { it.fill(0) }
                }
            }
            return store
        }

        private fun validatedRsaPublicKey(encoded: ByteArray): RSAPublicKey {
            val key = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(encoded)) as? RSAPublicKey
                ?: throw SecurityException("Release trust keys must be RSA public keys.")
            if (key.modulus.bitLength() < 2048) {
                throw SecurityException("Release trust RSA keys must be at least 2048 bits.")
            }
            return key
        }

        private const val PREFS = "release_key_pins"
        private const val PIN_DATA = "encrypted_pins"
        private const val PIN_IV = "encrypted_pins_iv"
        private const val REVOCATION_DATA = "encrypted_revocations"
        private const val REVOCATION_IV = "encrypted_revocations_iv"
        private const val KEY_ALIAS = "shraddha_release_pin_store_aes_v1"
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BITS = 128
        private const val MAX_KEY_BYTES = 4096
        private const val MAX_KEYS = 8
        private const val MAX_CIPHERTEXT_BYTES = 48 * 1024
        private const val MAX_BASE64_CIPHERTEXT_CHARS = ((MAX_CIPHERTEXT_BYTES + 2) / 3) * 4
        private val AAD = "shraddha-release-pins-v1".toByteArray(Charsets.UTF_8)
        private val REVOCATION_AAD = "shraddha-release-revocations-v1".toByteArray(Charsets.UTF_8)
        private val KEY_ID = Regex("[A-Za-z0-9._-]{1,64}")
    }
}
