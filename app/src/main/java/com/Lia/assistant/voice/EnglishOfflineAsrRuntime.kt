package com.Lia.assistant.voice

import android.content.Context
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * English offline ASR based on the official sherpa-onnx NeMo Parakeet TDT-CTC 110M int8 pack.
 * Archive SHA-256 is pinned; only the two required payload files are extracted.
 */
object EnglishOfflineAsrRuntime {
    private const val ARCHIVE_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-parakeet_tdt_ctc_110m-en-36000-int8.tar.bz2"
    private const val ARCHIVE_SHA256 = "17f945007b52ccd8b7200ffc7c5652e9e8e961dfdf479cefcabd06cf5703630b"
    private const val MAX_ARCHIVE_BYTES = 110L * 1024L * 1024L
    private const val MAX_MODEL_BYTES = 140L * 1024L * 1024L
    private const val MAX_TOKENS_BYTES = 1L * 1024L * 1024L
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.MINUTES).followRedirects(true).build()
    private var recognizer: OfflineRecognizer? = null

    // Auto language detection validates model availability for every utterance.
    // Cache a successful full SHA-256 verification while the exact on-disk
    // fingerprints remain unchanged; file replacement or metadata changes force
    // a fresh digest before the model can be used again.
    private data class VerifiedSnapshot(
        val path: String,
        val modelLength: Long,
        val modelModified: Long,
        val tokensLength: Long,
        val tokensModified: Long,
        val manifestLength: Long,
        val manifestModified: Long
    )
    @Volatile private var verifiedSnapshot: VerifiedSnapshot? = null

    private fun snapshot(model: File, tokens: File, manifest: File): VerifiedSnapshot? {
        if (!model.isFile || !tokens.isFile || !manifest.isFile) return null
        return VerifiedSnapshot(
            model.canonicalPath,
            model.length(), model.lastModified(),
            tokens.length(), tokens.lastModified(),
            manifest.length(), manifest.lastModified()
        )
    }

    internal fun safeEntryName(name: String): String? {
        if (name.startsWith("/") || name.contains('\\') || name.split('/').any { it == ".." }) return null
        val leaf = name.substringAfterLast('/')
        return leaf.takeIf { it == "model.int8.onnx" || it == "tokens.txt" }
    }

    fun modelDirectory(context: Context): File =
        File(context.filesDir, "offline-asr/english-parakeet-110m")

    internal fun parseVerifiedManifest(lines: List<String>): Map<String, String>? {
        val entries = lines.map { line ->
            val parts = line.split("=", limit = 2)
            if (parts.size != 2) return null
            parts[0] to parts[1]
        }
        val manifest = entries.toMap()
        if (entries.size != 2 || manifest.keys != setOf("model.int8.onnx", "tokens.txt")) return null
        if (manifest.values.any { !it.matches(Regex("[a-f0-9]{64}")) }) return null
        return manifest
    }

    @Synchronized
    fun isInstalled(context: Context): Boolean {
        val dir = modelDirectory(context)
        val model = File(dir, "model.int8.onnx")
        val tokens = File(dir, "tokens.txt")
        val manifestFile = File(dir, ".verified_sha256")
        if (!model.isFile || model.length() !in 1..MAX_MODEL_BYTES ||
            !tokens.isFile || tokens.length() !in 1..MAX_TOKENS_BYTES
        ) {
            verifiedSnapshot = null
            return false
        }

        val current = runCatching { snapshot(model, tokens, manifestFile) }.getOrNull()
            ?: run { verifiedSnapshot = null; return false }
        if (verifiedSnapshot == current) return true

        // The pinned archive is authenticated before extraction. Persist hashes of
        // the extracted payloads so a fresh process detects truncated or modified
        // files. Within this process, repeat checks are cheap unless any file's
        // canonical path, length or modification time changes.
        val manifest = runCatching {
            parseVerifiedManifest(manifestFile.readLines())
        }.getOrNull() ?: run { verifiedSnapshot = null; return false }
        val valid = runCatching {
            sha256(model) == manifest["model.int8.onnx"] &&
                sha256(tokens) == manifest["tokens.txt"]
        }.getOrDefault(false)
        verifiedSnapshot = if (valid) current else null
        return valid
    }

    /** Blocking download/extraction. Call on Dispatchers.IO. */
    @Synchronized
    fun download(context: Context, progress: (String) -> Unit = {}) =
        install(context, false, progress)

    @Synchronized
    fun installBundled(context: Context) {
        if (!isInstalled(context)) install(context, true) {}
    }

    private fun install(context: Context, bundled: Boolean, progress: (String) -> Unit) {
        verifiedSnapshot = null
        val dir = modelDirectory(context)
        check(dir.exists() || dir.mkdirs()) { "English ASR model folder could not be created." }
        val archive = File(dir.parentFile, "english-parakeet.tar.bz2.part")
        val staging = File(dir.parentFile, "english-parakeet.installing")
        val backup = File(dir.parentFile, "english-parakeet.previous")

        // Recover an interrupted replacement before starting another one. Never delete
        // the only previous model copy just because a backup directory already exists.
        if (backup.exists()) {
            if (!dir.exists()) {
                check(backup.renameTo(dir)) { "Could not restore the previous English ASR model." }
            } else if (isInstalled(context)) {
                check(backup.deleteRecursively()) { "Verified English ASR model is ready, but stale backup cleanup failed." }
            } else {
                check(dir.deleteRecursively()) { "Could not remove an incomplete English ASR replacement; previous model remains preserved." }
                check(backup.renameTo(dir)) { "Could not restore the previous English ASR model." }
            }
        }
        check(!staging.exists() || staging.deleteRecursively()) { "Cannot clear interrupted English ASR staging folder." }
        try {
            if (bundled) {
                context.assets.open("bundled-en-asr/parakeet.tar.bz2").use { input ->
                    FileOutputStream(archive).use { output ->
                        val buffer = ByteArray(128 * 1024)
                        var total = 0L
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            total += n
                            check(total <= MAX_ARCHIVE_BYTES) { "Bundled English ASR archive exceeds limit." }
                            output.write(buffer, 0, n)
                        }
                        check(total > 0L) { "Bundled English ASR archive is empty." }
                        output.fd.sync()
                    }
                }
            } else {
            val request = Request.Builder().url(ARCHIVE_URL).header("User-Agent", "ShraddhaAI-English-ASR").build()
            http.newCall(request).execute().use { response ->
                check(response.isSuccessful) { "English ASR download failed (HTTP ${response.code})." }
                val body = requireNotNull(response.body)
                val declaredLength = body.contentLength()
                check(declaredLength == -1L || declaredLength in 1L..MAX_ARCHIVE_BYTES) { "English ASR archive size is invalid." }
                FileOutputStream(archive).use { output ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(128 * 1024)
                        var total = 0L
                        try {
                            while (true) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                total += n
                                check(total <= MAX_ARCHIVE_BYTES) { "English ASR archive exceeded size limit." }
                                output.write(buffer, 0, n)
                                if (declaredLength > 0L) progress("English ASR download: ${(total * 100 / declaredLength)}%")
                            }
                            check(total > 0L && (declaredLength < 0L || total == declaredLength)) { "English ASR archive was truncated." }
                            output.fd.sync()
                        } finally { buffer.fill(0) }
                    }
                }
            }
            }
            check(sha256(archive) == ARCHIVE_SHA256) { "English ASR archive SHA-256 verification failed." }
            check(staging.mkdirs()) { "Cannot create English ASR extraction folder." }
            val extracted = mutableSetOf<String>()
            TarArchiveInputStream(BZip2CompressorInputStream(archive.inputStream().buffered())).use { tar ->
                while (true) {
                    val entry = tar.nextTarEntry ?: break
                    if (entry.isDirectory) continue
                    val leaf = safeEntryName(entry.name) ?: continue
                    check(leaf !in extracted) { "English ASR archive contains duplicate model files." }
                    val limit = if (leaf == "model.int8.onnx") MAX_MODEL_BYTES else MAX_TOKENS_BYTES
                    check(entry.size in 1..limit) { "English ASR archive contains an invalid $leaf size." }
                    FileOutputStream(File(staging, leaf)).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        try {
                            while (true) {
                                val n = tar.read(buffer)
                                if (n < 0) break
                                total += n
                                check(total <= limit) { "English ASR $leaf exceeded size limit." }
                                output.write(buffer, 0, n)
                            }
                        } finally { buffer.fill(0) }
                        check(total == entry.size) { "English ASR $leaf extraction was incomplete." }
                        output.fd.sync()
                    }
                    extracted += leaf
                }
            }
            check(extracted == setOf("model.int8.onnx", "tokens.txt")) { "English ASR archive is missing required files." }
            val manifest = buildString {
                append("model.int8.onnx=").append(sha256(File(staging, "model.int8.onnx"))).append('\n')
                append("tokens.txt=").append(sha256(File(staging, "tokens.txt"))).append('\n')
            }
            File(staging, ".verified_sha256").writeText(manifest, Charsets.US_ASCII)
            if (dir.exists()) check(dir.renameTo(backup)) { "Cannot preserve previous English ASR model." }
            if (!staging.renameTo(dir)) {
                if (backup.exists()) backup.renameTo(dir)
                error("Cannot activate English ASR model.")
            }
            check(isInstalled(context)) { "Installed English ASR files failed the post-install validation." }
            check(!backup.exists() || backup.deleteRecursively()) {
                "English ASR is installed, but the previous model backup could not be safely cleaned up."
            }
            recognizer?.release()
            recognizer = null
            progress("English offline ASR installed and archive integrity verified.")
        } finally {
            archive.delete()
            staging.deleteRecursively()
            if (!dir.exists() && backup.exists()) backup.renameTo(dir)
        }
    }

    @Synchronized
    fun transcribe(context: Context, pcm16kMono: FloatArray): String {
        validateOfflineIndicPcm(pcm16kMono)
        check(isInstalled(context)) { "Download the English offline ASR model first." }
        val dir = modelDirectory(context)
        val current = recognizer ?: OfflineRecognizer(
            config = OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = 16_000, featureDim = 80),
                modelConfig = OfflineModelConfig(
                    nemo = OfflineNemoEncDecCtcModelConfig(model = File(dir, "model.int8.onnx").absolutePath),
                    tokens = File(dir, "tokens.txt").absolutePath,
                    numThreads = 2,
                    provider = "cpu"
                ),
                decodingMethod = "greedy_search"
            )
        ).also { recognizer = it }
        val stream = current.createStream()
        return try {
            stream.acceptWaveform(pcm16kMono, sampleRate = 16_000)
            current.decode(stream)
            current.getResult(stream).text.trim().also {
                check(it.isNotEmpty() && it.length <= 20_000) { "English offline ASR returned no usable transcript." }
            }
        } finally { runCatching { stream.release() } }
    }

    @Synchronized
    fun close() {
        recognizer?.release()
        recognizer = null
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(128 * 1024)
            try { while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) } }
            finally { buffer.fill(0) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
