package `in`.shraddha.ai.vision

import `in`.shraddha.ai.link.DeviceLinkManager
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicLong

/** Live frame-to-text-translation loop. One frame at a time; stale frames are never queued. */
class LiveVisualTranslationSession(
    private val baseUrl: String,
    private val gatewayToken: String,
    private val provider: String,
    private val sourceLanguage: String,
    private val targetLanguage: String,
    private val onUpdate: (String) -> Unit,
    private val audit: (String, String) -> Unit = { _, _ -> },
    private val intervalMs: Long = 1_500L
) {
    private val gate = LiveVisualTranslationGate(intervalMs)
    private val generation = AtomicLong(0)

    fun start() {
        require(baseUrl.startsWith("https://")) { "Live translation requires an HTTPS AI backend" }
        require(isSupportedLanguage(sourceLanguage) && isSupportedLanguage(targetLanguage) && sourceLanguage != targetLanguage)
        generation.incrementAndGet()
        gate.start()
        audit("started", "provider=$provider; source=$sourceLanguage; target=$targetLanguage")
    }

    fun stop() {
        generation.incrementAndGet()
        gate.stop()
        audit("stopped", "frame_content_not_logged")
    }

    fun offerFrame(jpeg: ByteArray) {
        if (jpeg.isEmpty() || jpeg.size > MAX_FRAME_BYTES || !gate.tryBegin(SystemClock.elapsedRealtime())) return
        val requestGeneration = generation.get()
        val frame = jpeg.copyOf()
        val prompt = "Read all legible text in this live camera frame. Return a concise translation from $sourceLanguage to $targetLanguage. Preserve names, numbers, dates and units exactly. If no text is visible, say 'No readable text'. Mark uncertain words as [unclear]. Do not infer missing content."
        // The gateway or audit/UI callbacks may fail before completion; all paths must clean up.
        // Both paths must release the copied frame and the single-flight gate.
        try {
            audit("frame_requested", "bytes=${frame.size}; frame_content_not_logged")
            DeviceLinkManager.analyzeScreen(baseUrl, gatewayToken, provider, prompt, frame, "document") { result ->
                try {
                    result.onSuccess { translated ->
                        if (gate.isActive() && generation.get() == requestGeneration) onUpdate(translated)
                        audit("frame_completed", "result_not_logged")
                    }.onFailure { error ->
                        if (gate.isActive() && generation.get() == requestGeneration) {
                            onUpdate("Live translation error: ${error.message ?: "backend unavailable"}")
                        }
                        audit("frame_failed", "error_type=${error.javaClass.simpleName}")
                    }
                } finally {
                    frame.fill(0)
                    if (generation.get() == requestGeneration) gate.complete()
                }
            }
        } catch (error: Exception) {
            frame.fill(0)
            if (generation.get() == requestGeneration) {
                try {
                    if (gate.isActive()) onUpdate("Live translation error: ${error.message ?: "backend unavailable"}")
                    audit("frame_failed", "error_type=${error.javaClass.simpleName}")
                } finally {
                    gate.complete()
                }
            }
        }
    }

    companion object {
        private const val MAX_FRAME_BYTES = 2_500_000
        private val LANGUAGES = setOf("auto", "hi", "sa", "en", "mr", "es", "fr", "de")

        internal fun isSupportedLanguage(language: String): Boolean = language in LANGUAGES
    }
}

/** Deterministic throttle: no overlapping calls and no backlog of old camera frames. */
class LiveVisualTranslationGate(private val intervalMs: Long = 1_500L) {
    init { require(intervalMs in 500L..10_000L) { "Frame interval must be 500-10000ms" } }
    private var active = false
    private var inFlight = false
    private var lastStartedAt = Long.MIN_VALUE

    @Synchronized fun start() { active = true; inFlight = false; lastStartedAt = Long.MIN_VALUE }
    @Synchronized fun stop() { active = false; inFlight = false }
    @Synchronized fun isActive(): Boolean = active
    @Synchronized fun tryBegin(now: Long): Boolean {
        if (!active || inFlight || (lastStartedAt != Long.MIN_VALUE && now - lastStartedAt < intervalMs)) return false
        inFlight = true
        lastStartedAt = now
        return true
    }
    @Synchronized fun complete() { inFlight = false }
}
