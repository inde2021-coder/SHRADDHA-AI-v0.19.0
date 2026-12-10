package `in`.shraddha.ai.future

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.Files
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.security.MessageDigest
import java.util.Locale

/**
 * Android-side signed release staging and rollback metadata.
 *
 * The public key must be embedded in a trusted signed application/release channel.
 * This class never installs an APK or bypasses Android's PackageInstaller consent UI.
 * A caller may offer a verified staged APK to the OS only through its normal,
 * user-confirmed installation flow.
 */
class AndroidSignedReleaseManager(
    context: Context,
    private val pinnedKeys: Map<String, ByteArray>,
    private val productId: String = "in.shraddha.ai",
    private val liveTrustStore: ReleaseKeyPinStore? = null
) {
    data class Manifest(
        val version: String,
        val artifactName: String,
        val sha256: String,
        val signingKeyId: String,
        val signatureBase64: String
    )

    data class ActivationState(val active: String?, val previous: String?, val history: List<String>)

    /** Preferred constructor: loads trust anchors from the Android Keystore-encrypted pin store. */
    constructor(
        context: Context,
        trustStore: ReleaseKeyPinStore,
        productId: String = "in.shraddha.ai"
    ) : this(context, trustStore.releaseSigningKeys(), productId, trustStore)

    private val appContext = context.applicationContext
    private val root = File(appContext.filesDir, "verified-releases")
    private val stateFile = File(root, "activation.json")
    private val maxArtifactBytes = 200L * 1024L * 1024L

    init {
        require(pinnedKeys.isNotEmpty()) { "At least one release signing key must be pinned in the trusted app." }
        pinnedKeys.forEach { (id, encoded) ->
            require(id.matches(Regex("[A-Za-z0-9._-]{1,64}"))) { "Invalid release key ID." }
            require(encoded.isNotEmpty() && encoded.size <= 4096) { "Invalid pinned release public key." }
            // Parse at construction so malformed pins fail closed before any artifact is accepted.
            KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(encoded))
        }
        if (root.exists() && root.canonicalFile.parentFile != context.applicationContext.filesDir.canonicalFile) {
            throw SecurityException("Release directory resolves outside app-private storage.")
        }
        if (!root.exists() && !root.mkdirs()) throw IllegalStateException("Cannot create private release directory.")
        if (!root.isDirectory || Files.isSymbolicLink(root.toPath())) throw SecurityException("Unsafe release directory.")
    }

    fun verifyAndStage(manifest: Manifest, artifact: File): File {
        val version = validateVersion(manifest.version)
        require(manifest.artifactName.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}"))) {
            "Unsafe release artifact name."
        }
        require(!manifest.artifactName.contains("..")) { "Unsafe release artifact name." }
        require(manifest.sha256.matches(Regex("[A-Fa-f0-9]{64}"))) { "Invalid release SHA-256." }
        if (Files.isSymbolicLink(artifact.toPath())) {
            throw SecurityException("Release artifact must not be a symbolic link.")
        }
        require(artifact.isFile && artifact.length() in 1..maxArtifactBytes) {
            "Release artifact must be a bounded regular file."
        }
        // Refresh the encrypted trust store for every verification. A manager that
        // was created before an emergency revocation must not keep stale authority.
        // Never wipe the caller-owned pinned key bytes when no live store is present.
        // The live store already returns defensive copies; both paths are now locally owned.
        val activeKeys = liveTrustStore?.releaseSigningKeys() ?: pinnedKeys.mapValues { it.value.copyOf() }
        val keyBytes = activeKeys[manifest.signingKeyId] ?: run {
            activeKeys.values.forEach { it.fill(0) }
            throw SecurityException("Release signing key is not currently trusted (possibly revoked).")
        }
        val canonical = listOf(productId, version, manifest.artifactName, manifest.sha256.lowercase(Locale.ROOT),
            manifest.signingKeyId).joinToString("\n").toByteArray(Charsets.UTF_8)
        val signatureBytes = try {
            Base64.decode(manifest.signatureBase64, Base64.DEFAULT)
        } catch (error: Exception) {
            canonical.fill(0)
            activeKeys.values.forEach { it.fill(0) }
            throw SecurityException("Release signature encoding is invalid.", error)
        }
        try {
            val publicKey = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(keyBytes))
            val verifier = Signature.getInstance("SHA256withRSA")
            verifier.initVerify(publicKey)
            verifier.update(canonical)
            if (!verifier.verify(signatureBytes)) {
                throw SecurityException("Release manifest signature is invalid.")
            }
        } finally {
            canonical.fill(0)
            signatureBytes.fill(0)
            activeKeys.values.forEach { it.fill(0) }
        }

        val digest = sha256(artifact)
        if (!digest.equals(manifest.sha256, ignoreCase = true)) {
            throw SecurityException("Release artifact digest does not match its signed manifest.")
        }
        val slot = File(root, version)
        if (slot.exists() || Files.isSymbolicLink(slot.toPath())) throw SecurityException("Release version slots are immutable.")
        val staging = File(root, ".stage-${System.nanoTime()}")
        if (!staging.mkdir()) throw IllegalStateException("Cannot create release staging slot.")
        try {
            val stagedArtifact = File(staging, manifest.artifactName)
            FileInputStream(artifact).use { input ->
                FileOutputStream(stagedArtifact).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var copied = 0L
                    try {
                        while (true) {
                            if (Thread.currentThread().isInterrupted) {
                                throw java.io.InterruptedIOException("Release staging was cancelled.")
                            }
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (count > maxArtifactBytes - copied) {
                                throw SecurityException("Release artifact exceeded size limit.")
                            }
                            copied += count
                            output.write(buffer, 0, count)
                        }
                        output.fd.sync()
                    } finally {
                        buffer.fill(0)
                    }
                }
            }
            if (sha256(stagedArtifact) != digest) throw SecurityException("Staged release failed digest verification.")
            FileOutputStream(File(staging, "manifest.json")).use { output ->
                output.write(JSONObject()
                    .put("product", productId)
                    .put("version", version)
                    .put("artifact", manifest.artifactName)
                    .put("sha256", digest)
                    .put("signingKeyId", manifest.signingKeyId)
                    .toString().toByteArray(Charsets.UTF_8))
                output.fd.sync()
            }
            if (!staging.renameTo(slot)) throw IllegalStateException("Could not commit immutable release slot.")
            return File(slot, manifest.artifactName)
        } finally {
            if (staging.exists()) staging.deleteRecursively()
        }
    }

    /** Changes active metadata only; installing the APK remains an Android OS-confirmed action. */
    @Synchronized
    fun activate(version: String, approvalConfirmed: Boolean): ActivationState {
        if (!approvalConfirmed) throw SecurityException("Explicit activation approval is required.")
        val safeVersion = validateVersion(version)
        verifySlot(safeVersion)
        val old = readState()
        val updated = ActivationState(
            active = safeVersion,
            previous = old.active,
            history = (old.history + listOfNotNull(old.active)).takeLast(100)
        )
        writeState(updated)
        return updated
    }

    @Synchronized
    fun rollback(approvalConfirmed: Boolean): ActivationState {
        if (!approvalConfirmed) throw SecurityException("Explicit rollback approval is required.")
        val old = readState()
        val previous = old.previous ?: throw IllegalStateException("No previous verified release is available.")
        verifySlot(previous)
        val updated = ActivationState(previous, old.active, (old.history + listOfNotNull(old.active)).takeLast(100))
        writeState(updated)
        return updated
    }

    /** Returns only a slot that has passed the stored manifest identity and digest checks. */
    @Synchronized
    fun verifiedActiveArtifact(): File {
        val active = readState().active ?: throw IllegalStateException("No active verified release is selected.")
        return verifySlot(active)
    }

    /**
     * Hands the verified active APK to Android PackageInstaller only after an explicit
     * in-app approval. The OS still displays and controls the installation confirmation.
     */
    @Synchronized
    fun requestInstallActive(approvalConfirmed: Boolean): AndroidPackageInstallCoordinator.Result {
        if (!approvalConfirmed) {
            return AndroidPackageInstallCoordinator.Result.Rejected("Explicit user approval is required.")
        }
        return AndroidPackageInstallCoordinator.requestUpdate(
            context = appContext,
            verifiedApk = verifiedActiveArtifact(),
            expectedSha256 = verifiedActiveSha256(),
            userConfirmed = true
        )
    }

    /** Revalidates the active slot and returns the trusted digest used at install handoff. */
    @Synchronized
    private fun verifiedActiveSha256(): String = sha256(verifiedActiveArtifact())

    @Synchronized
    fun status(): ActivationState = readState()

    private fun verifySlot(version: String): File {
        val slot = File(root, validateVersion(version))
        if (!slot.isDirectory || Files.isSymbolicLink(slot.toPath()) || slot.canonicalFile.parentFile != root.canonicalFile) {
            throw SecurityException("Release slot is missing or unsafe.")
        }
        val metadataFile = File(slot, "manifest.json")
        if (!metadataFile.isFile || Files.isSymbolicLink(metadataFile.toPath())) throw SecurityException("Release metadata is missing.")
        val metadata = JSONObject(metadataFile.readText(Charsets.UTF_8))
        require(metadata.optString("product") == productId && metadata.optString("version") == version) {
            "Release slot identity mismatch."
        }
        val artifactName = metadata.getString("artifact")
        require(artifactName.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")) && !artifactName.contains("..")) {
            "Release slot artifact path is unsafe."
        }
        val artifact = File(slot, artifactName)
        if (!artifact.isFile || Files.isSymbolicLink(artifact.toPath()) || artifact.canonicalFile.parentFile != slot.canonicalFile) {
            throw SecurityException("Release artifact is missing or unsafe.")
        }
        if (artifact.length() !in 1..maxArtifactBytes || sha256(artifact) != metadata.getString("sha256")) {
            throw SecurityException("Release artifact integrity check failed.")
        }
        return artifact
    }

    private fun readState(): ActivationState {
        if (!stateFile.exists()) return ActivationState(null, null, emptyList())
        if (!stateFile.isFile || Files.isSymbolicLink(stateFile.toPath())) throw SecurityException("Release state file is unsafe.")
        val json = JSONObject(stateFile.readText(Charsets.UTF_8))
        val active = json.optString("active").takeIf { it.isNotBlank() && it != "null" }?.let(::validateVersion)
        val previous = json.optString("previous").takeIf { it.isNotBlank() && it != "null" }?.let(::validateVersion)
        val array = json.optJSONArray("history") ?: org.json.JSONArray()
        require(array.length() <= 100) { "Release history is too large." }
        val history = (0 until array.length()).map { validateVersion(array.getString(it)) }
        return ActivationState(active, previous, history)
    }

    private fun writeState(state: ActivationState) {
        val temporary = File(root, ".activation-${System.nanoTime()}.tmp")
        try {
            FileOutputStream(temporary).use { output ->
                output.write(JSONObject()
                    .put("active", state.active)
                    .put("previous", state.previous)
                    .put("history", org.json.JSONArray(state.history))
                    .toString().toByteArray(Charsets.UTF_8))
                output.fd.sync()
            }
            if (stateFile.exists() && Files.isSymbolicLink(stateFile.toPath())) throw SecurityException("Release state is a symbolic link.")
            if (!temporary.renameTo(stateFile)) throw IllegalStateException("Could not atomically persist release state.")
        } finally {
            if (temporary.exists()) temporary.delete()
        }
    }

    private fun validateVersion(value: String): String {
        require(value.matches(Regex("[A-Za-z0-9][A-Za-z0-9._+-]{0,63}")) && !value.contains("..")) {
            "Invalid release version identifier."
        }
        return value
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(64 * 1024)
            try {
                while (true) {
                    if (Thread.currentThread().isInterrupted) {
                        throw java.io.InterruptedIOException("Release digest verification was cancelled.")
                    }
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            } finally {
                buffer.fill(0)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        /** Builds the release manager only when a trusted public root was provisioned. */
        fun fromBuildConfig(context: Context): AndroidSignedReleaseManager? {
            val trustStore = ReleaseKeyPinStore.fromBuildConfig(context) ?: return null
            val releaseKeys = trustStore.releaseSigningKeys()
            if (releaseKeys.isEmpty()) return null
            return AndroidSignedReleaseManager(context, releaseKeys, "in.shraddha.ai", trustStore)
        }
    }
}
