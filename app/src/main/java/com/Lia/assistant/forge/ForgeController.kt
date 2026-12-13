package com.Lia.assistant.forge

import android.content.Context
import `in`.shraddha.ai.future.MainBrainProviderGateway
import `in`.shraddha.ai.future.OnlineAiConsent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

internal fun isSafeForgePrompt(value: String): Boolean =
    value.length <= 6_000 && value.none { character ->
        val type = Character.getType(character.code)
        (type == Character.CONTROL.toInt() &&
            character !in charArrayOf('\\n', '\\r', '\\t')) ||
            (type == Character.FORMAT.toInt() && character.code !in setOf(0x200C, 0x200D))
    }

object ForgeController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var buildJob: Job? = null

    private val _state = MutableStateFlow(ForgeUiState())
    val state: StateFlow<ForgeUiState> = _state.asStateFlow()

    @Volatile
    var pendingOpen: Boolean = false
        private set

    private val htmlLock = Any()
    private var currentAccumulatedHtml = StringBuilder()
    private var currentAccumulatedHtmlUtf8Bytes = 0L
    private const val MAX_EDIT_HTML_BYTES = 2L * 1024L * 1024L
    private const val MAX_EDIT_HTML_CHARS = 2_000_000

    private fun utf8Size(value: String): Long {
        val bytes = value.toByteArray(Charsets.UTF_8)
        return try { bytes.size.toLong() } finally { bytes.fill(0) }
    }

    private fun hasGeminiRoute(context: Context): Boolean {
        if (!OnlineAiConsent.isAllowed(context)) return false
        return runCatching {
            MainBrainProviderGateway.configuredProviders(context.applicationContext, "GEMINI")
                .contains("GEMINI")
        }.getOrDefault(false)
    }

    fun requestOpen() {
        pendingOpen = true
    }

    fun consumePendingOpen(): Boolean {
        val was = pendingOpen
        pendingOpen = false
        return was
    }

    fun partialHtml(): String = synchronized(htmlLock) { currentAccumulatedHtml.toString() }

    @Synchronized
    fun start(context: Context, prompt: String): ForgeStartResult {
        val trimmed = prompt.trim()
        if (trimmed.isEmpty()) {
            return ForgeStartResult.Started("Please tell me what kind of website you want to build.")
        }
        if (trimmed.length > 6_000) {
            return ForgeStartResult.Started("Website brief is too long. Keep it within 6,000 characters.")
        }
        if (!isSafeForgePrompt(trimmed)) {
            return ForgeStartResult.Started("Website brief contains hidden formatting or control characters. Remove them and try again.")
        }

        if (!hasGeminiRoute(context)) {
            return ForgeStartResult.MissingKey()
        }

        if (_state.value.phase == ForgePhase.BUILDING) {
            return ForgeStartResult.Busy()
        }

        val buildId = UUID.randomUUID().toString()
        synchronized(htmlLock) {
            currentAccumulatedHtml = StringBuilder()
            currentAccumulatedHtmlUtf8Bytes = 0L
        }
        pendingOpen = true

        _state.value = ForgeUiState(
            phase = ForgePhase.BUILDING,
            prompt = trimmed,
            isEdit = false,
            stage = ForgeStage.INITIALIZING,
            progress = 0.05f,
            buildId = buildId,
            log = listOf("Initializing Forge Reactor...")
        )

        buildJob?.cancel()
        buildJob = scope.launch {
            try {
                val started = `in`.shraddha.ai.future.MainBrain.forgeWebsite(
                    context = context,
                    prompt = trimmed,
                    isEdit = false,
                    initialHtml = null,
                    buildId = buildId
                )
                if (!started) updateBuildState(buildId) {
                    it.copy(phase = ForgePhase.FAILED, error = "Main Brain scheduler is busy. Try again after the current task finishes.")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                updateBuildState(buildId) {
                    it.copy(phase = ForgePhase.FAILED, error = `in`.shraddha.ai.future.safeBackgroundAgentError(error))
                }
            }
        }

        return ForgeStartResult.Started("Starting the Forge for '$trimmed'.")
    }

    @Synchronized
    fun edit(context: Context, change: String): ForgeStartResult {
        val trimmed = change.trim()
        if (trimmed.isBlank()) return ForgeStartResult.Started("Describe the change you want to make.")
        if (trimmed.length > 6_000) return ForgeStartResult.Started("Change request is too long. Keep it within 6,000 characters.")
        if (!isSafeForgePrompt(trimmed)) {
            return ForgeStartResult.Started("Change request contains hidden formatting or control characters. Remove them and try again.")
        }
        val currentFile = _state.value.file
        if (currentFile == null || !currentFile.isFile || currentFile.length() !in 1L..MAX_EDIT_HTML_BYTES) {
            return ForgeStartResult.NothingToEdit()
        }
        val websitesDirectory = File(context.filesDir, "Websites").canonicalFile
        val canonicalFile = runCatching { currentFile.canonicalFile }.getOrNull()
            ?: return ForgeStartResult.NothingToEdit()
        if (canonicalFile.parentFile != websitesDirectory) return ForgeStartResult.NothingToEdit()

        if (!hasGeminiRoute(context)) {
            return ForgeStartResult.MissingKey()
        }

        if (_state.value.phase == ForgePhase.BUILDING) {
            return ForgeStartResult.Busy()
        }

        val buildId = UUID.randomUUID().toString()
        pendingOpen = true
        _state.value = _state.value.copy(
            phase = ForgePhase.BUILDING,
            prompt = trimmed,
            isEdit = true,
            stage = ForgeStage.INITIALIZING,
            progress = 0.05f,
            buildId = buildId,
            error = null
        )

        buildJob?.cancel()
        buildJob = scope.launch {
            try {
                // Existing HTML can be up to 2 MB; read it on Forge's IO scope,
                // never synchronously on the Compose main thread.
                val existingHtml = canonicalFile.readText(Charsets.UTF_8)
                require(existingHtml.isNotBlank() && existingHtml.length <= MAX_EDIT_HTML_CHARS) {
                    "Saved website is empty or exceeds the 2 MB edit limit."
                }
                if (_state.value.buildId != buildId || _state.value.phase != ForgePhase.BUILDING) return@launch
                if (!resetPartialHtml(buildId, existingHtml)) return@launch
                val started = `in`.shraddha.ai.future.MainBrain.forgeWebsite(
                    context = context,
                    prompt = trimmed,
                    isEdit = true,
                    initialHtml = existingHtml,
                    buildId = buildId
                )
                if (!started) {
                    updateBuildState(buildId) { it.copy(phase = ForgePhase.FAILED, error = "Main Brain scheduler is busy. Try again after the current task finishes.") }
                }
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                updateBuildState(buildId) {
                    it.copy(phase = ForgePhase.FAILED, error = `in`.shraddha.ai.future.safeBackgroundAgentError(error))
                }
            }
        }

        return ForgeStartResult.Started("Refining your website with '$trimmed'...")
    }

    @Synchronized
    fun retry(context: Context): ForgeStartResult {
        val previous = _state.value
        val lastPrompt = previous.prompt
        return if (lastPrompt.isNotEmpty()) {
            if (previous.isEdit && previous.file?.isFile == true) edit(context, lastPrompt)
            else start(context, lastPrompt)
        } else {
            ForgeStartResult.Started("Please provide a prompt to start building.")
        }
    }

    /** Reset only the preview owned by the currently active build generation. */
    fun resetPartialHtml(buildId: String, initialHtml: String?): Boolean {
        val initial = initialHtml.orEmpty()
        val initialBytes = utf8Size(initial)
        if (initial.length > MAX_EDIT_HTML_CHARS || initialBytes > MAX_EDIT_HTML_BYTES) return false
        synchronized(htmlLock) {
            if (!isCurrentBuild(buildId)) return false
            currentAccumulatedHtml = StringBuilder(initial)
            currentAccumulatedHtmlUtf8Bytes = initialBytes
            return true
        }
    }

    /** Legacy reset for an explicitly current UI action. */
    fun resetPartialHtml(initialHtml: String?) {
        val initial = initialHtml.orEmpty()
        val initialBytes = utf8Size(initial)
        require(initial.length <= MAX_EDIT_HTML_CHARS && initialBytes <= MAX_EDIT_HTML_BYTES) {
            "Initial website exceeds the 2 MB preview limit."
        }
        synchronized(htmlLock) {
            currentAccumulatedHtml = StringBuilder(initial)
            currentAccumulatedHtmlUtf8Bytes = initialBytes
        }
    }

    @Synchronized
    fun cancel() {
        buildJob?.cancel()
        buildJob = null
        _state.value = _state.value.copy(
            phase = ForgePhase.CANCELLED,
            log = _state.value.log + "Build cancelled by user."
        )
    }

    @Synchronized
    fun reset() {
        buildJob?.cancel()
        buildJob = null
        synchronized(htmlLock) {
            currentAccumulatedHtml = StringBuilder()
            currentAccumulatedHtmlUtf8Bytes = 0L
        }
        _state.value = ForgeUiState()
    }

    @Synchronized
    fun openSaved(file: File) {
        // Only private Websites files may be opened; canonical-path validation blocks
        // path traversal and symlink escapes before the file is read.
        val websitesDirectory = runCatching { File(file.parentFile?.parentFile, "Websites").canonicalFile }.getOrNull()
            ?: return
        val canonicalFile = runCatching { file.canonicalFile }.getOrNull() ?: return
        if (canonicalFile.parentFile != websitesDirectory ||
            !canonicalFile.isFile || canonicalFile.length() !in 1L..MAX_EDIT_HTML_BYTES
        ) return
        val content = runCatching { canonicalFile.readText(Charsets.UTF_8) }.getOrNull() ?: return
        if (content.isBlank() || content.length > MAX_EDIT_HTML_CHARS) return
        val contentBytes = utf8Size(content)
        if (contentBytes > MAX_EDIT_HTML_BYTES) return
        synchronized(htmlLock) {
            currentAccumulatedHtml = StringBuilder(content)
            currentAccumulatedHtmlUtf8Bytes = contentBytes
        }
        pendingOpen = true
        _state.value = ForgeUiState(
            phase = ForgePhase.DONE,
            prompt = file.nameWithoutExtension,
            isEdit = false,
            stage = ForgeStage.FINALIZING,
            progress = 1.0f,
            file = canonicalFile,
            metrics = ForgeMetrics(chars = content.length)
        )
    }

    fun isCurrentBuild(buildId: String): Boolean =
        _state.value.buildId == buildId && _state.value.phase == ForgePhase.BUILDING

    @Synchronized
    fun updateBuildState(buildId: String, transform: (ForgeUiState) -> ForgeUiState): Boolean {
        val current = _state.value
        if (current.buildId != buildId || current.phase != ForgePhase.BUILDING) return false
        _state.value = transform(current)
        return true
    }

    fun appendChunk(chunk: String) {
        val chunkBytes = utf8Size(chunk)
        synchronized(htmlLock) {
            if (currentAccumulatedHtml.length.toLong() + chunk.length <= MAX_EDIT_HTML_CHARS &&
                currentAccumulatedHtmlUtf8Bytes + chunkBytes <= MAX_EDIT_HTML_BYTES
            ) {
                currentAccumulatedHtml.append(chunk)
                currentAccumulatedHtmlUtf8Bytes += chunkBytes
            }
        }
    }

    fun appendChunk(buildId: String, chunk: String): Boolean {
        if (!isCurrentBuild(buildId)) return false
        val chunkBytes = utf8Size(chunk)
        synchronized(htmlLock) {
            if (!isCurrentBuild(buildId)) return false
            if (currentAccumulatedHtml.length.toLong() + chunk.length > MAX_EDIT_HTML_CHARS ||
                currentAccumulatedHtmlUtf8Bytes + chunkBytes > MAX_EDIT_HTML_BYTES
            ) return false
            currentAccumulatedHtml.append(chunk)
            currentAccumulatedHtmlUtf8Bytes += chunkBytes
            return true
        }
    }

    fun updateState(transform: (ForgeUiState) -> ForgeUiState) {
        _state.value = transform(_state.value)
    }
}
