package com.Lia.assistant

import android.app.Application
import `in`.shraddha.ai.link.DeviceLinkManager
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Process-wide bootstrap for Shraddha AI.
 * The historical class/package name remains for manifest compatibility.
 */
class LiaApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        DeviceLinkManager.initialize(this)
        // Reconcile interrupted universal-command steps before any background task or
        // adapter can accept new work. A failed recovery keeps the journal startup gate closed.
        val commandJournalRecovered = `in`.shraddha.ai.operator.CommandExecutionJournalStartup.recover(this)
        if (!commandJournalRecovered) {
            android.util.Log.e("ShraddhaCommandRecovery", "Command journal recovery failed; unresolved actions remain blocked.")
        }
        installCrashHandler()
        // Recover encrypted, retry-safe offline council tasks on every process start,
        // not only when the user opens the Work Agent screen.
        Thread({
            val checks = runCatching {
                `in`.shraddha.ai.future.AndroidHealthSupervisor.run(applicationContext, commandJournalRecovered)
            }.getOrElse { error ->
                android.util.Log.e("ShraddhaHealth", "Android startup health supervision failed; no automatic repair was attempted.", error)
                emptyList()
            }
            checks.forEach { check ->
                if (check.healthy) {
                    android.util.Log.i("ShraddhaHealth", "${check.name}: ${check.detail}")
                } else {
                    android.util.Log.e("ShraddhaHealth", "${check.name}: ${check.detail}")
                }
            }
        }, "shraddha-android-health-supervisor").apply { isDaemon = true }.start()
    }

    private fun installCrashHandler() {
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val sdf = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
                val timestamp = sdf.format(Date())
                val crashDirectory = getExternalFilesDir(null) ?: filesDir
                val crashFile = File(crashDirectory, "crash_$timestamp.txt")
                crashFile.writeText(buildString {
                    appendLine("=== Shraddha AI Crash Report ===")
                    appendLine("Thread: ${thread.name}")
                    appendLine("Exception: ${throwable::class.qualifiedName}")
                    appendLine("Message: ${throwable.message}")
                    appendLine("Stacktrace:")
                    appendLine(throwable.stackTraceToString())
                    throwable.cause?.let {
                        appendLine("Caused by: ${it::class.qualifiedName}: ${it.message}")
                        appendLine(it.stackTraceToString())
                    }
                })
            } catch (_: Exception) {}
            defaultHandler?.uncaughtException(thread, throwable)
        }
    }
}
