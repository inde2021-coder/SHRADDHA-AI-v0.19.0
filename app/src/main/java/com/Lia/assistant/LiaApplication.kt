package com.Lia.assistant

import android.app.Application
import android.app.Activity
import android.os.Bundle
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
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                runCatching {
                    val now = System.currentTimeMillis()
                    val store = `in`.shraddha.ai.future.WellbeingCheckInStore(applicationContext)
                    store.recordActivity(now)
                    if (store.isActivitySyncEnabled()) DeviceLinkManager.broadcastPresenceActivity(now)
                }
            }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        installCrashHandler()
        // Provision bundled speech assets off the main thread.
        Thread({
            val app = applicationContext
            val hindi = com.Lia.assistant.voice.IndicConformerRuntime.Language.HINDI
            val english = com.Lia.assistant.voice.IndicConformerRuntime.Language.ENGLISH
            listOf(hindi, english).forEach { language ->
                runCatching {
                    if (language == english) com.Lia.assistant.voice.EnglishOfflineAsrRuntime.installBundled(app)
                    else com.Lia.assistant.voice.IndicConformerRuntime.installBundled(app, language)
                }.onFailure { android.util.Log.e("ShraddhaVoiceSetup", "Bundled ASR failed for $language; retry next launch.", it) }
            }
        }, "shraddha-bundled-asr").apply { isDaemon = true }.start()
        // Repair only the app-owned private files directory before attempting journal recovery.
        // No Android permissions, OS settings, user files or third-party app data are changed.
        AndroidStartupHealthSupervisor.repairOwnedStorage(this)
        // Reconcile interrupted universal-command steps before any device link or background
        // adapter can accept work. An uncertain journal keeps all external adapters gated.
        val commandJournalRecovered = `in`.shraddha.ai.operator.CommandExecutionJournalStartup.recover(this)
        val startupHealth = AndroidStartupHealthSupervisor.inspect(this, commandJournalRecovered)
        startupHealth.forEach { check ->
            val message = "Startup health ${check.component}: ${if (check.healthy) "healthy" else "unhealthy"} — ${check.detail}"
            if (check.healthy) android.util.Log.i("ShraddhaStartupHealth", message)
            else android.util.Log.e("ShraddhaStartupHealth", message)
        }
        if (!AndroidStartupHealthSupervisor.canStartExternalAdapters(startupHealth)) {
            android.util.Log.e("ShraddhaStartupHealth", "External adapters and background task recovery withheld until startup health is restored.")
            return
        }
        DeviceLinkManager.initialize(this)
        // Recover encrypted, retry-safe offline council tasks on every healthy process start,
        // not only when the user opens the Work Agent screen.
        Thread({
            runCatching { `in`.shraddha.ai.future.MainBrainSchedulerRuntime.get(applicationContext) }
                .onFailure { android.util.Log.e("ShraddhaTaskRecovery", "Offline task recovery could not start; queued work remains encrypted and is not reported complete.", it) }
        }, "shraddha-offline-task-recovery").apply { isDaemon = true }.start()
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
