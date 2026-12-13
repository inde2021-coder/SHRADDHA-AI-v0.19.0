package com.Lia.assistant.forge


import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.Lia.assistant.MainActivity
import `in`.shraddha.ai.R
import `in`.shraddha.ai.future.MainBrainProviderGateway
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.io.File

object WebsiteForgeClient {

    private const val MAX_GENERATED_HTML_CHARS = 2_000_000
    private const val MAX_GENERATED_HTML_BYTES = 2L * 1024L * 1024L
    private const val NOTIFICATION_CHANNEL_ID = "forge_channel"
    private const val NOTIFICATION_ID = 2002

    suspend fun forgeWebsite(
        context: Context,
        prompt: String,
        isEdit: Boolean,
        initialHtml: String?,
        buildId: String
    ) {
        val systemPrompt = if (isEdit && initialHtml != null) {
            ForgeSystemPrompt.forEdit(initialHtml, prompt)
        } else {
            ForgeSystemPrompt.forNewSite(prompt)
        }

        var attempt = 0
        var success = false
        var currentPromptToSend = systemPrompt

        while (attempt < 2 && !success) {
            currentCoroutineContext().ensureActive()
            if (!ForgeController.isCurrentBuild(buildId)) throw CancellationException("Forge build was superseded.")
            attempt++
            if (!ForgeController.resetPartialHtml(buildId, if (isEdit) initialHtml else null)) {
                throw CancellationException("Forge build was superseded before its next attempt.")
            }
            try {
                val ok = executeStream(
                    context = context,
                    systemPrompt = currentPromptToSend,
                    buildId = buildId
                )
                currentCoroutineContext().ensureActive()
                if (!ForgeController.isCurrentBuild(buildId)) throw CancellationException("Forge build was superseded.")

                if (ok) {
                    success = true
                } else if (attempt < 2) {
                    delay(4000)
                    currentPromptToSend = "$systemPrompt\n\nNote: Write completely original markup, copy and code; finish the whole page completely from <!DOCTYPE html> to </html>."
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                if (attempt >= 2) {
                    ForgeController.updateBuildState(buildId) {
                        it.copy(
                            phase = ForgePhase.FAILED,
                            error = "Forge build failed: ${`in`.shraddha.ai.future.safeBackgroundAgentError(e)}"
                        )
                    }
                } else {
                    delay(4000)
                }
            }
        }
        if (!success && ForgeController.state.value.phase != ForgePhase.FAILED) {
            ForgeController.updateBuildState(buildId) {
                it.copy(
                    phase = ForgePhase.FAILED,
                    error = "Website Forge could not complete after its retry. Please try again."
                )
            }
        }
    }

    private suspend fun executeStream(
        context: Context,
        systemPrompt: String,
        buildId: String
    ): Boolean {
        val startTime = System.currentTimeMillis()
        var lastStateEmission = 0L
        val accumulatedText = StringBuilder()
        val staleBuild = java.util.concurrent.atomic.AtomicBoolean(false)
        var finalFinishReason: String? = null

        val stream = MainBrainProviderGateway.streamGemini(context, systemPrompt) { chunk ->
            if (!ForgeController.isCurrentBuild(buildId)) {
                staleBuild.set(true)
                return@streamGemini
            }
            require(accumulatedText.length.toLong() + chunk.length <= MAX_GENERATED_HTML_CHARS) {
                "Generated website exceeded the 2 MB project limit; output was stopped before exhausting device memory."
            }
            accumulatedText.append(chunk)
            if (!ForgeController.appendChunk(buildId, chunk)) {
                if (ForgeController.isCurrentBuild(buildId)) {
                    ForgeController.updateBuildState(buildId) {
                        it.copy(
                            phase = ForgePhase.FAILED,
                            error = "Generated website exceeded the 2 MB UTF-8 preview limit."
                        )
                    }
                }
                staleBuild.set(true)
                return@streamGemini
            }
            val now = System.currentTimeMillis()
            if (now - lastStateEmission > 120) {
                lastStateEmission = now
                val currentText = accumulatedText.toString()
                val currentStage = ForgeStageDetector.detect(currentText)
                val sections = ForgeStageDetector.extractSectionNames(currentText)
                val elapsed = ((now - startTime) / 1000).toInt()
                val tokensPerSec = if (elapsed > 0) (currentText.length / 4f) / elapsed else 0f
                ForgeController.updateBuildState(buildId) {
                    it.copy(
                        stage = currentStage,
                        progress = currentStage.progressWeight,
                        metrics = ForgeMetrics(
                            chars = currentText.length,
                            sections = sections.size,
                            elapsedSec = elapsed,
                            tokensPerSec = tokensPerSec
                        ),
                        sections = sections
                    )
                }
            }
        }
        currentCoroutineContext().ensureActive()
        if (staleBuild.get() || !ForgeController.isCurrentBuild(buildId)) {
            throw CancellationException("Forge build was cancelled or superseded.")
        }
        if (stream.httpCode == 503) return false
        if (stream.httpCode !in 200..299) {
            ForgeController.updateBuildState(buildId) {
                it.copy(phase = ForgePhase.FAILED, error = "Gemini service returned HTTP ${stream.httpCode}")
            }
            return true
        }
        finalFinishReason = stream.finishReason

        var fullHtml = ForgeHtml.stripFences(accumulatedText.toString())

        // Check completeness
        if (fullHtml.length < 1500 || (!fullHtml.contains("</html>", ignoreCase = true) && finalFinishReason == "RECITATION")) {
            return false // trigger retry
        }

        if (!fullHtml.contains("</html>", ignoreCase = true)) {
            if (fullHtml.length >= 14000) {
                fullHtml = ForgeHtml.repairTruncated(fullHtml)
            } else {
                ForgeController.updateBuildState(buildId) {
                    it.copy(
                        phase = ForgePhase.FAILED,
                        error = "Gemini stopped before finishing the website generation."
                    )
                }
                return true
            }
        }

        // Apply safety net, then validate the complete document before it is saved or rendered.
        fullHtml = ForgeHtml.withSafetyNet(fullHtml)
        val validation = ForgeHtml.validateDocument(fullHtml)
        if (validation.isFailure) {
            ForgeController.updateBuildState(buildId) {
                it.copy(
                    phase = ForgePhase.FAILED,
                    error = validation.exceptionOrNull()?.let { `in`.shraddha.ai.future.safeBackgroundAgentError(it) } ?: "Generated website failed document validation."
                )
            }
            return true
        }

        // A cancelled build must never save a late provider response after the user pressed Stop.
        currentCoroutineContext().ensureActive()
        // Save to a temporary file and rename only after the full output is written.
        val dir = File(context.filesDir, "Websites")
        if (!dir.exists() && !dir.mkdirs()) {
            ForgeController.updateBuildState(buildId) { it.copy(phase = ForgePhase.FAILED, error = "Could not create private Website storage.") }
            return true
        }
        val file = File(dir, "website_${System.currentTimeMillis()}_${System.nanoTime()}.html")
        val temporary = File(dir, ".${file.name}.tmp")
        val htmlBytes = fullHtml.toByteArray(Charsets.UTF_8)
        if (htmlBytes.size.toLong() !in 1L..MAX_GENERATED_HTML_BYTES) {
            htmlBytes.fill(0)
            ForgeController.updateBuildState(buildId) {
                it.copy(phase = ForgePhase.FAILED, error = "Generated website exceeds the 2 MB UTF-8 project limit.")
            }
            return true
        }
        try {
            temporary.writeBytes(htmlBytes)
            currentCoroutineContext().ensureActive()
            if (!temporary.renameTo(file)) throw IllegalStateException("Could not finalize generated website file.")
            currentCoroutineContext().ensureActive()
        } catch (cancelled: CancellationException) {
            temporary.delete()
            file.delete()
            throw cancelled
        } catch (error: Exception) {
            temporary.delete()
            file.delete()
            ForgeController.updateBuildState(buildId) {
                it.copy(phase = ForgePhase.FAILED, error = `in`.shraddha.ai.future.safeBackgroundAgentError(error))
            }
            return true
        } finally {
            htmlBytes.fill(0)
        }

        currentCoroutineContext().ensureActive()
        val totalTime = ((System.currentTimeMillis() - startTime) / 1000).toInt()
        val sections = ForgeStageDetector.extractSectionNames(fullHtml)

        val committedToCurrentBuild = ForgeController.updateBuildState(buildId) {
            it.copy(
                phase = ForgePhase.DONE,
                stage = ForgeStage.FINALIZING,
                progress = 1.0f,
                file = file,
                sections = sections,
                metrics = ForgeMetrics(
                    chars = fullHtml.length,
                    sections = sections.size,
                    elapsedSec = totalTime
                ),
                log = it.log + "Website successfully forged!"
            )
        }
        if (!committedToCurrentBuild) {
            file.delete()
            throw CancellationException("Forge build was cancelled before its result could be committed.")
        }

        sendNotificationIfBackground(context, file.name)
        return true
    }

    private fun sendNotificationIfBackground(context: Context, filename: String) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                "Website Forge",
                NotificationManager.IMPORTANCE_HIGH
            )
            manager.createNotificationChannel(channel)
        }

        val openIntent = Intent(context, MainActivity::class.java).apply {
            putExtra("EXTRA_OPEN_FORGE", true)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            200,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notif = NotificationCompat.Builder(context, NOTIFICATION_CHANNEL_ID)
            .setContentTitle("Your website is ready!")
            .setContentText("Tap to view and interact with your newly forged website.")
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        manager.notify(NOTIFICATION_ID, notif)
    }
}
