package com.Lia.assistant.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.io.FileOutputStream
import java.security.MessageDigest
import org.json.JSONObject
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Optional on-device Piper/VITS voice output. Model weights are user supplied and never
 * downloaded implicitly. This runtime has no network client and never falls back to Android TTS.
 */
object OfflineShraddhaVoiceRuntime {
    enum class Language(val folder: String) { HINDI("hi"), MARATHI("mr"), SANSKRIT("sa"), ENGLISH("en") }
    data class Status(val ready: Boolean, val detail: String)

    @Volatile private var activeTrack: AudioTrack? = null
    @Volatile private var activeCompletion: CountDownLatch? = null
    private val playbackLock = Any()
    private val speaking = AtomicBoolean(false)
    private val playbackEpoch = AtomicLong(0)

    private fun directory(context: Context, language: Language) =
        File(context.applicationContext.filesDir, "shraddha_voice/${language.folder}")

    fun status(context: Context, language: Language): Status {
        val dir = directory(context, language)
        val model = File(dir, "model.onnx")
        val tokens = File(dir, "tokens.txt")
        val espeak = File(dir, "espeak-ng-data")
        val metadata = File(dir, "model.onnx.json")
        val packManifest = File(dir, "voice-pack.json")
        val license = File(dir, "LICENSE")
        if (!model.isFile || model.length() !in 1..350L * 1024L * 1024L) {
            return Status(false, "Local ${language.name.lowercase()} Shraddha voice model is not installed.")
        }
        if (!tokens.isFile || tokens.length() !in 1..20L * 1024L * 1024L ||
            !espeak.isDirectory || !metadata.isFile || !packManifest.isFile || !license.isFile) {
            return Status(false, "Voice pack is incomplete. Required: model.onnx, model.onnx.json, tokens.txt, espeak-ng-data/, voice-pack.json and LICENSE.")
        }
        val importedDigest = context.getSharedPreferences("shraddha_local_voice_pack", Context.MODE_PRIVATE)
            .getString("${language.folder}_pack_sha256", null)
        if (importedDigest.isNullOrBlank()) {
            return Status(false, "Local voice pack fingerprint is missing. Import the voice pack again.")
        }
        return Status(true, "Local ${language.name.lowercase()} voice pack is installed. Its complete pack fingerprint is checked before synthesis; voice identity/license still depends on the supplied model.")
    }

    /**
     * Imports a user-selected Piper model folder into app-private storage.
     * Expected root entries: model.onnx, model.onnx.json, tokens.txt, espeak-ng-data/, voice-pack.json and LICENSE.
     * This checks file structure and records a digest; it does not verify publisher identity or licensing.
     */
    fun installFromTree(context: Context, treeUri: Uri, language: Language): Result<Status> = runCatching {
        val root = requireNotNull(DocumentFile.fromTreeUri(context, treeUri)) {
            "Selected voice folder could not be opened."
        }
        require(root.isDirectory) { "Select the folder containing the voice model files." }
        val staging = File(context.applicationContext.filesDir, "shraddha_voice/${language.folder}.importing")
        val destination = directory(context, language)
        val backup = File(destination.parentFile, destination.name + ".backup")
        staging.deleteRecursively()
        check(staging.mkdirs()) { "Could not create private voice model storage." }
        try {
            listOf("model.onnx", "model.onnx.json", "tokens.txt", "espeak-ng-data", "voice-pack.json", "LICENSE").forEach { name ->
                val source = root.findFile(name) ?: error("Voice pack is missing $name.")
                copyDocument(context, source, File(staging, name), when (name) {
                    "espeak-ng-data" -> 100L * 1024L * 1024L
                    "LICENSE" -> 1L * 1024L * 1024L
                    "voice-pack.json" -> 64L * 1024L
                    else -> 350L * 1024L * 1024L
                })
            }
            check(File(staging, "model.onnx").length() in 1..350L * 1024L * 1024L) {
                "Voice model must be between 1 byte and 350 MB."
            }
            check(File(staging, "tokens.txt").length() in 1..20L * 1024L * 1024L) {
                "Voice tokenizer is missing or oversized."
            }
            check(File(staging, "model.onnx.json").length() in 2..2L * 1024L * 1024L) {
                "Piper model metadata is missing or oversized."
            }
            check(File(staging, "espeak-ng-data").isDirectory &&
                (File(staging, "espeak-ng-data").listFiles()?.isNotEmpty() == true)) {
                "Piper espeak-ng-data folder is empty."
            }
            check(File(staging, "LICENSE").length() in 1..1L * 1024L * 1024L) {
                "Voice pack LICENSE file is missing or empty."
            }
            val manifest = JSONObject(File(staging, "voice-pack.json").readText(Charsets.UTF_8))
            check(manifest.optString("voice_name").equals("Shraddha", true) &&
                manifest.optString("language") == language.folder &&
                manifest.optBoolean("authorized_use") &&
                manifest.optString("license").isNotBlank()) {
                "Voice pack manifest must identify Shraddha, match the selected language, name its license and confirm authorized use."
            }
            // A locally calculated fingerprint only detects later changes; it does not
            // authenticate imported weights. Require a publisher-provided SHA-256 for
            // every payload file before activating the pack.
            val declaredFiles = manifest.optJSONObject("files")
                ?: error("Voice pack manifest must include a files object with SHA-256 digests.")
            val actualFiles = staging.walkTopDown().filter { it.isFile && it.name != "voice-pack.json" }
                .associateBy { it.relativeTo(staging).invariantSeparatorsPath }
            check(actualFiles.isNotEmpty() && actualFiles.size <= 5_000 &&
                declaredFiles.length() == actualFiles.size) {
                "Voice pack manifest file list does not match the imported payload."
            }
            actualFiles.forEach { (relativePath, file) ->
                val expected = declaredFiles.optString(relativePath).lowercase()
                check(expected.matches(Regex("[a-f0-9]{64}"))) {
                    "Voice pack manifest has no valid SHA-256 for $relativePath."
                }
                check(sha256File(file).equals(expected, true)) {
                    "Voice pack SHA-256 verification failed for $relativePath."
                }
            }
            check(staging.walkTopDown().filter { it.isFile }.sumOf { it.length() } <= 475L * 1024L * 1024L) {
                "Complete voice pack exceeded the 475 MB total storage limit."
            }
            val digest = packSha256(staging)
            destination.parentFile?.let { check(it.exists() || it.mkdirs()) }
            if (backup.exists()) check(backup.deleteRecursively()) { "Could not clear old voice backup." }
            if (destination.exists()) check(destination.renameTo(backup)) { "Could not preserve previous voice pack." }
            if (!staging.renameTo(destination)) {
                if (backup.exists()) backup.renameTo(destination)
                error("Could not activate the imported voice pack.")
            }
            try {
                check(context.getSharedPreferences("shraddha_local_voice_pack", Context.MODE_PRIVATE)
                    .edit().putString("${language.folder}_pack_sha256", digest).commit()) {
                    "Could not save local voice pack fingerprint."
                }
            } catch (failure: Throwable) {
                destination.deleteRecursively()
                if (backup.exists()) backup.renameTo(destination)
                throw failure
            }
            backup.deleteRecursively()
            status(context, language)
        } catch (failure: Throwable) {
            staging.deleteRecursively()
            throw failure
        }
    }

    private fun copyDocument(
        context: Context,
        source: DocumentFile,
        target: File,
        maxBytes: Long,
        depth: Int = 0
    ) {
        require(depth <= 8) { "Voice pack folder nesting is too deep." }
        if (source.isDirectory) {
            check(target.exists() || target.mkdirs()) { "Could not create voice data folder." }
            val children = source.listFiles()
            check(children.size <= 2000) { "Voice pack folder contains too many entries." }
            children.forEach { child ->
                val name = child.name
                require(!name.isNullOrBlank() && name != "." && name != ".." && !name.contains('/')) {
                    "Voice pack contains an invalid file name."
                }
                copyDocument(context, child, File(target, name), maxBytes, depth + 1)
            }
            val totalBytes = target.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            check(totalBytes <= maxBytes) { "Voice pack folder exceeded its aggregate size limit." }
            return
        }
        require(source.isFile) { "Voice pack contains an unsupported document." }
        check(source.length() in 1..maxBytes) { "Voice pack file is empty or oversized: ${source.name}" }
        val resolver = context.applicationContext.contentResolver
        val uri = source.uri
        resolver.openInputStream(uri).use { stream ->
            requireNotNull(stream) { "Could not read voice pack file: ${source.name}" }.use { input ->
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        check(total <= maxBytes) { "Voice pack file exceeded its size limit." }
                        output.write(buffer, 0, count)
                    }
                    check(total > 0L) { "Voice pack file is empty: ${source.name}" }
                }
            }
        }
    }

    private fun sha256File(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun packSha256(directory: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        directory.walkTopDown().filter { it.isFile }.sortedBy { it.relativeTo(directory).invariantSeparatorsPath }
            .forEach { file ->
                digest.update(file.relativeTo(directory).invariantSeparatorsPath.toByteArray(Charsets.UTF_8))
                file.inputStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        digest.update(buffer, 0, count)
                    }
                }
            }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Synthesize and play locally. Call from a background dispatcher. */
    fun speak(
        context: Context,
        text: String,
        language: Language,
        shouldContinue: () -> Boolean = { true }
    ): Result<Unit> = runCatching {
        require(speaking.compareAndSet(false, true)) { "Local voice is already speaking." }
        val expectedEpoch = playbackEpoch.get()
        try {
            check(shouldContinue()) { "Local voice playback was cancelled." }
            val clean = text.trim().take(2000)
            require(clean.isNotBlank()) { "Speech text is empty." }
            val status = status(context, language)
            check(status.ready) { status.detail }
            val dir = directory(context, language)
            val expectedDigest = context.getSharedPreferences("shraddha_local_voice_pack", Context.MODE_PRIVATE)
                .getString("${language.folder}_pack_sha256", null)
            check(!expectedDigest.isNullOrBlank() && packSha256(dir).equals(expectedDigest, true)) {
                "Local voice pack fingerprint changed. Re-import the voice pack."
            }
            val config = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    vits = OfflineTtsVitsModelConfig(
                        model = File(dir, "model.onnx").absolutePath,
                        tokens = File(dir, "tokens.txt").absolutePath,
                        dataDir = File(dir, "espeak-ng-data").absolutePath,
                        noiseScale = 0.667f,
                        noiseScaleW = 0.8f,
                        lengthScale = 1.0f
                    ),
                    numThreads = 2,
                    debug = false,
                    provider = "cpu"
                )
            )
            val tts = OfflineTts(config = config)
            try {
                val generated = tts.generate(clean, sid = 0, speed = 1.0f)
                check(playbackEpoch.get() == expectedEpoch && shouldContinue()) { "Local voice playback was cancelled." }
                require(generated.sampleRate in 8000..96000 && generated.samples.isNotEmpty() &&
                    generated.samples.size <= generated.sampleRate * 90) {
                    "Local voice output is empty or exceeds the 90-second safety limit."
                }
                val pcm = ShortArray(generated.samples.size) { index ->
                    (generated.samples[index].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                }
                try {
                    playPcm(pcm, generated.sampleRate, expectedEpoch, shouldContinue)
                } finally {
                    pcm.fill(0)
                    generated.samples.fill(0f)
                }
            } finally {
                tts.release()
            }
        } finally {
            speaking.set(false)
        }
    }

    private fun playPcm(
        samples: ShortArray,
        sampleRate: Int,
        expectedEpoch: Long,
        shouldContinue: () -> Boolean
    ) {
        val minBuffer = AudioTrack.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        check(minBuffer > 0) { "This device does not support the local voice audio format." }
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build())
            .setAudioFormat(AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(sampleRate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build())
            .setBufferSizeInBytes(maxOf(minBuffer * 2, 16_384))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        check(track.state == AudioTrack.STATE_INITIALIZED) {
            track.release()
            "Local voice audio output could not be initialized."
        }
        synchronized(playbackLock) {
            check(playbackEpoch.get() == expectedEpoch && shouldContinue()) {
                track.release()
                "Local voice playback was cancelled."
            }
            activeTrack?.let { runCatching { it.pause(); it.flush(); it.stop(); it.release() } }
            activeTrack = track
        }
        try {
            val completed = CountDownLatch(1)
            activeCompletion = completed
            track.setNotificationMarkerPosition(samples.size)
            track.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
                override fun onMarkerReached(audioTrack: AudioTrack) { completed.countDown() }
                override fun onPeriodicNotification(audioTrack: AudioTrack) = Unit
            }, Handler(Looper.getMainLooper()))
            track.play()
            var offset = 0
            while (offset < samples.size) {
                check(playbackEpoch.get() == expectedEpoch && shouldContinue()) { "Local voice playback was cancelled." }
                val count = minOf(4096, samples.size - offset)
                val written = track.write(samples, offset, count, AudioTrack.WRITE_BLOCKING)
                check(written > 0) { "Local voice playback was interrupted." }
                offset += written
            }
            val maxWaitSeconds = samples.size.toLong() / sampleRate + 6L
            check(completed.await(maxWaitSeconds, TimeUnit.SECONDS) && shouldContinue()) {
                "Local voice playback did not finish before its timeout."
            }
            track.stop()
        } finally {
            synchronized(playbackLock) {
                if (activeTrack === track) activeTrack = null
                if (activeCompletion != null) activeCompletion = null
            }
            runCatching { track.release() }
        }
    }

    fun stop() {
        playbackEpoch.incrementAndGet()
        synchronized(playbackLock) {
            activeCompletion?.countDown()
            activeCompletion = null
            activeTrack?.let { track ->
                activeTrack = null
                runCatching { track.pause(); track.flush(); track.stop(); track.release() }
            }
        }
    }
}
