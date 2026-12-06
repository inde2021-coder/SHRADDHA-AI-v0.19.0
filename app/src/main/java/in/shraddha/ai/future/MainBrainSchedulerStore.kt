package `in`.shraddha.ai.future

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypted durable metadata for Main Brain's dependency scheduler.
 * A RUNNING item is restored as FAILED: an interrupted side effect is never replayed blindly.
 * PENDING items are safe to resume because no executor has claimed them yet.
 */
class MainBrainSchedulerStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    fun save(snapshots: List<SharedTaskScheduler.Snapshot>) {
        val array = JSONArray()
        snapshots.forEach { item ->
            val dependencies = JSONArray().apply { item.task.dependsOn.sorted().forEach { put(it) } }
            array.put(JSONObject()
                .put("id", item.task.id)
                .put("title", item.task.title)
                .put("dependsOn", dependencies)
                .put("priority", item.task.priority)
                .put("payload", item.task.payload)
                .put("state", item.state.name)
                .put("submittedOrder", item.submittedOrder)
                        .put("executionAttempts", item.executionAttempts)
                .put("error", item.error ?: JSONObject.NULL))
        }
        val clear = array.toString().toByteArray(StandardCharsets.UTF_8)
        try {
            val encrypted = encrypt(clear)
            try {
                check(prefs.edit().putString(KEY_SNAPSHOT, Base64.encodeToString(encrypted, Base64.NO_WRAP)).commit()) {
                    "Could not persist Main Brain scheduler state"
                }
            } finally {
                encrypted.fill(0)
            }
        } finally {
            clear.fill(0)
        }
    }

    @Synchronized
    fun load(): List<SharedTaskScheduler.Snapshot> {
        val encoded = prefs.getString(KEY_SNAPSHOT, null) ?: return emptyList()
        val bytes = Base64.decode(encoded, Base64.NO_WRAP)
        return try {
            val clear = decrypt(bytes)
            try {
                val array = JSONArray(String(clear, StandardCharsets.UTF_8))
                (0 until array.length()).map { index ->
                    val item = array.getJSONObject(index)
                    val dependencies = item.getJSONArray("dependsOn")
                    val task = SharedTaskScheduler.Task(
                        id = item.getString("id"),
                        title = item.getString("title"),
                        dependsOn = (0 until dependencies.length()).map { dependencies.getString(it) }.toSet(),
                        priority = item.getInt("priority"),
                        payload = item.optString("payload")
                    )
                    val savedState = SharedTaskScheduler.State.valueOf(item.getString("state"))
                    val safeState = if (savedState == SharedTaskScheduler.State.RUNNING) SharedTaskScheduler.State.FAILED else savedState
                    SharedTaskScheduler.Snapshot(
                        task = task,
                        state = safeState,
                        submittedOrder = item.getLong("submittedOrder"),
                        error = if (savedState == SharedTaskScheduler.State.RUNNING)
                            "Process stopped during execution; action was not replayed. Review and enqueue again."
                        else item.optString("error").takeIf { it.isNotBlank() && it != "null" },
                        executionAttempts = item.optInt("executionAttempts", 0)
                    )
                }
            } finally {
                clear.fill(0)
            }
        } finally {
            bytes.fill(0)
        }
    }

    /** Portable export of offline task metadata; device encryption keys are never exported. */
    @Synchronized
    fun exportForBackup(): Result<JSONArray> = runCatching {
        val backup = JSONArray().apply {
            load().forEach { item ->
                put(JSONObject()
                    .put("id", item.task.id)
                    .put("title", item.task.title)
                    .put("dependsOn", JSONArray().apply { item.task.dependsOn.sorted().forEach { put(it) } })
                    .put("priority", item.task.priority)
                    .put("payload", item.task.payload)
                    .put("state", item.state.name)
                    .put("submittedOrder", item.submittedOrder)
                    .put("executionAttempts", item.executionAttempts)
                    .put("error", item.error ?: JSONObject.NULL))
            }
        }
        validateBackup(backup).getOrThrow()
        backup
    }

    /** Same-device rollback snapshot preserves pending and terminal states; an interrupted RUNNING task remains FAILED. */
    @Synchronized
    fun snapshotForRollback(): Result<JSONArray> = runCatching {
        val snapshot = JSONArray().apply {
            load().forEach { item ->
                put(JSONObject()
                    .put("id", item.task.id)
                    .put("title", item.task.title)
                    .put("dependsOn", JSONArray().apply { item.task.dependsOn.sorted().forEach { put(it) } })
                    .put("priority", item.task.priority)
                    .put("payload", item.task.payload)
                    .put("state", item.state.name)
                    .put("submittedOrder", item.submittedOrder)
                    .put("executionAttempts", item.executionAttempts)
                    .put("error", item.error ?: JSONObject.NULL))
            }
        }
        validateRollbackSnapshot(snapshot).getOrThrow()
        snapshot
    }

    @Synchronized
    fun validateRollbackSnapshot(value: JSONArray): Result<List<SharedTaskScheduler.Snapshot>> =
        validateSnapshots(value, cancelUnfinished = false)

    @Synchronized
    fun validateBackup(value: JSONArray): Result<List<SharedTaskScheduler.Snapshot>> =
        validateSnapshots(value, cancelUnfinished = true)

    private fun validateSnapshots(
        value: JSONArray,
        cancelUnfinished: Boolean
    ): Result<List<SharedTaskScheduler.Snapshot>> = runCatching {
        require(value.length() <= 200) { "Offline task backup exceeds the task limit." }
        val snapshots = (0 until value.length()).map { index ->
            val item = value.getJSONObject(index)
            val dependencies = item.getJSONArray("dependsOn")
            require(dependencies.length() <= 50) { "Offline task has too many dependencies." }
            val dependencyIds = (0 until dependencies.length()).map { dependencies.getString(it) }
            require(dependencyIds.distinct().size == dependencyIds.size) { "Offline task has duplicate dependencies." }
            val savedState = SharedTaskScheduler.State.valueOf(item.getString("state"))
            val mustNotResume = cancelUnfinished && savedState in setOf(
                SharedTaskScheduler.State.PENDING,
                SharedTaskScheduler.State.RUNNING,
                SharedTaskScheduler.State.FAILED
            )
            SharedTaskScheduler.Snapshot(
                task = SharedTaskScheduler.Task(
                    id = item.getString("id"),
                    title = item.getString("title"),
                    dependsOn = dependencyIds.toSet(),
                    priority = item.getInt("priority"),
                    payload = item.optString("payload")
                ),
                state = if (mustNotResume) SharedTaskScheduler.State.CANCELLED else savedState,
                submittedOrder = item.getLong("submittedOrder"),
                error = if (mustNotResume) {
                    "Restored from backup; task was not resumed or replayed. Review and enqueue again if still needed."
                } else item.optString("error").takeIf { it.isNotBlank() && it != "null" },
                executionAttempts = item.optInt("executionAttempts", 0)
            )
        }
        val validator = SharedTaskScheduler()
        if (snapshots.isNotEmpty()) validator.restore(snapshots)
        validator.snapshot()
    }

    @Synchronized
    fun restoreSnapshotForRollback(value: JSONArray): Result<Unit> = runCatching {
        val validator = SharedTaskScheduler()
        validator.restore(validateRollbackSnapshot(value).getOrThrow())
        save(validator.snapshot())
    }

    @Synchronized
    fun restoreFromBackup(value: JSONArray): Result<Unit> = runCatching {
        val validator = SharedTaskScheduler()
        validator.restore(validateBackup(value).getOrThrow())
        save(validator.snapshot())
    }

    private fun encrypt(clear: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(clear)
        return try {
            byteArrayOf(iv.size.toByte()) + iv + encrypted
        } finally {
            iv.fill(0)
            encrypted.fill(0)
        }
    }

    private fun decrypt(payload: ByteArray): ByteArray {
        require(payload.size > 13) { "Stored scheduler snapshot is truncated" }
        val ivSize = payload[0].toInt() and 0xff
        require(ivSize in 12..16 && payload.size > 1 + ivSize) { "Stored scheduler IV is invalid" }
        val iv = payload.copyOfRange(1, 1 + ivSize)
        val encrypted = payload.copyOfRange(1 + ivSize, payload.size)
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
            val existingKey = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
                ?: error("Main Brain scheduler encryption key is missing; refusing to replace it while encrypted tasks still exist.")
            cipher.init(Cipher.DECRYPT_MODE, existingKey, GCMParameterSpec(128, iv))
            cipher.doFinal(encrypted)
        } finally {
            iv.fill(0)
            encrypted.fill(0)
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        require(!prefs.contains(KEY_SNAPSHOT)) {
            "Main Brain scheduler encryption key is missing; refusing to replace it while encrypted tasks exist."
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private companion object {
        const val PREFS = "shraddha_main_brain_scheduler"
        const val KEY_SNAPSHOT = "encrypted_snapshot_v1"
        const val KEY_ALIAS = "shraddha_main_brain_scheduler_aes"
        const val ANDROID_KEY_STORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
