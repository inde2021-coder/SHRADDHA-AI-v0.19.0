package com.Lia.assistant

import android.content.Context

data class StartupHealthResult(
    val component: String,
    val healthy: Boolean,
    val detail: String
)

/**
 * Bounded Android startup checks. Repair is limited to the app-owned private files directory;
 * permissions, OS settings, user data and third-party apps are never changed.
 */
object AndroidStartupHealthSupervisor {
    fun repairOwnedStorage(context: Context): Boolean = runCatching {
        val owned = context.applicationContext.filesDir
        if (!owned.exists()) owned.mkdirs()
        owned.isDirectory && owned.canWrite()
    }.getOrDefault(false)

    fun inspect(context: Context, commandJournalReady: Boolean): List<StartupHealthResult> {
        val appFiles = runCatching { context.applicationContext.filesDir }.getOrNull()
        val privateStorageReady = appFiles != null && appFiles.isDirectory && appFiles.canWrite()
        val crashStorage = runCatching { context.applicationContext.getExternalFilesDir(null) }.getOrNull()
            ?: appFiles
        val crashStorageReady = crashStorage != null && crashStorage.isDirectory && crashStorage.canWrite()
        return listOf(
            StartupHealthResult(
                "app-private-storage", privateStorageReady,
                if (privateStorageReady) "owned app files directory writable" else "owned app files directory unavailable"
            ),
            StartupHealthResult(
                "command-journal", commandJournalReady,
                if (commandJournalReady) "no unresolved external action; adapters may start"
                else "journal recovery failed or an external action is unresolved; manual review is required and external adapters remain gated"
            ),
            StartupHealthResult(
                "crash-report-storage", crashStorageReady,
                if (crashStorageReady) "crash report destination writable" else "crash report destination unavailable"
            )
        )
    }

    fun canStartExternalAdapters(results: List<StartupHealthResult>): Boolean =
        results.isNotEmpty() && results.all { it.healthy }
}
