package `in`.shraddha.ai.future

import android.content.Context
import android.provider.Settings
import androidx.work.WorkManager
import `in`.shraddha.ai.brain.EncryptedFeatureStore
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/** Read-only health snapshot except for a temporary encrypted-store round-trip probe. */
object AndroidHealthSupervisor {
    data class Check(val name: String, val healthy: Boolean, val detail: String, val checkedAt: Long)
    private val latest = AtomicReference<List<Check>>(emptyList())

    fun snapshot(): List<Check> = latest.get().toList()

    @Synchronized
    fun run(context: Context, commandJournalRecovered: Boolean): List<Check> {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        val results = mutableListOf<Check>()

        results += Check(
            "command_journal_recovery", commandJournalRecovered,
            if (commandJournalRecovered) "Interrupted command journal recovery completed."
            else "Command journal recovery failed; unresolved actions remain blocked.", now
        )

        val files = app.filesDir
        results += Check(
            "private_storage",
            files.isDirectory && files.canRead() && files.canWrite(),
            if (files.isDirectory && files.canRead() && files.canWrite()) "Private app storage is available."
            else "Private app storage is unavailable or not writable.", now
        )

        val accessibilityEnabled = runCatching {
            val enabled = Settings.Secure.getString(
                app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ).orEmpty()
            enabled.split(':').any { component ->
                component.equals(
                    app.packageName + "/in.shraddha.ai.accessibility.ShraddhaAccessibilityService",
                    ignoreCase = true
                )
            }
        }.getOrDefault(false)
        results += Check(
            "accessibility_service", accessibilityEnabled,
            if (accessibilityEnabled) "Shraddha Accessibility service is enabled."
            else "Accessibility service is disabled; screen-control features will request it when needed.", now
        )

        val encryptedStoreHealthy = runCatching {
            val store = EncryptedFeatureStore(app)
            val key = "health_probe_" + UUID.randomUUID().toString().replace("-", "")
            val marker = UUID.randomUUID().toString()
            var writeConfirmed = false
            try {
                store.put(key, marker).getOrThrow()
                writeConfirmed = true
                check(store.get(key).getOrThrow() == marker) { "Encrypted feature-store round-trip did not match." }
            } finally {
                // Always attempt cleanup, including when put() reports an error after a
                // partial write. Only require a successful delete when the write completed.
                val removed = runCatching { store.remove(key) }.getOrDefault(false)
                if (writeConfirmed) {
                    check(removed) { "Temporary encrypted health probe could not be removed." }
                }
            }
            true
        }.getOrElse { false }
        results += Check(
            "encrypted_feature_store", encryptedStoreHealthy,
            if (encryptedStoreHealthy) "Android Keystore AES-GCM write/read/delete succeeded."
            else "Encrypted feature-store health check failed; existing encrypted data was not reset.", now
        )

        val schedulerHealthy = runCatching {
            val scheduler = MainBrainSchedulerRuntime.get(app)
            scheduler.snapshot()
            true
        }.getOrDefault(false)
        results += Check(
            "main_brain_scheduler", schedulerHealthy,
            if (schedulerHealthy) "Encrypted Main Brain scheduler is available."
            else "Main Brain scheduler could not be restored; task execution must remain blocked.", now
        )

        val workManagerHealthy = runCatching {
            WorkManager.getInstance(app)
            true
        }.getOrDefault(false)
        results += Check(
            "work_manager", workManagerHealthy,
            if (workManagerHealthy) "WorkManager is available."
            else "WorkManager is not available; background task scheduling is unavailable.", now
        )

        latest.set(results.toList())
        return results
    }
}
