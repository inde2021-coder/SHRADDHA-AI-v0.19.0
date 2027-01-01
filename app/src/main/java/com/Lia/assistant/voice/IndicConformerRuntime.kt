package com.Lia.assistant.voice

import android.content.Context
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit


internal fun sha256File(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().buffered().use { input ->
        val buffer = ByteArray(1024 * 1024)
        try {
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        } finally {
            buffer.fill(0)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

internal fun isSha256Digest(value: String?): Boolean =
    value != null && value.matches(Regex("(?i)[a-f0-9]{64}"))

internal fun validateOfflineIndicPcm(pcm16kMono: FloatArray) {
    require(pcm16kMono.isNotEmpty()) { "Audio is empty." }
    require(pcm16kMono.size <= 16_000 * 60) { "Audio segment is longer than 60 seconds." }
    require(pcm16kMono.all { it.isFinite() && it in -1.0f..1.0f }) {
        "Audio contains invalid or out-of-range PCM samples."
    }
}

/**
 * Recover an interrupted replacement without deleting the previous model when the new
 * destination is incomplete or fails the currently pinned digest.
 */
internal fun recoverModelBackup(destination: File, backup: File, expectedSha256: String) {
    if (!backup.exists()) return
    require(isSha256Digest(expectedSha256)) { "A pinned SHA-256 digest is required for model recovery." }
    val destinationIsCurrent = destination.isFile &&
        runCatching { sha256File(destination).equals(expectedSha256, ignoreCase = true) }.getOrDefault(false)
    if (destinationIsCurrent) {
        check(backup.delete()) { "The current verified model is safe, but its stale backup could not be removed." }
        return
    }
    if (destination.exists()) check(destination.delete()) {
        "Could not remove an unverified replacement; the previous model backup remains preserved."
    }
    check(backup.renameTo(destination)) { "Could not restore the previous model backup." }
}

/** Optional local-only IndicConformer runtime. It never authorizes cloud fallback. */
object IndicConformerRuntime {
    enum class Language(val code: String, val label: String) {
        HINDI("hi", "Hindi"), ENGLISH("en", "English"), MARATHI("mr", "Marathi"), SANSKRIT("sa", "Sanskrit")
    }
    enum class Availability { READY, CHECKSUM_NOT_PINNED, MODEL_MISSING, TOKENS_MISSING, INVALID_MODEL }
    data class Pack(
        val language: Language, val modelUrl: String, val modelSha256: String?,
        val tokensUrl: String, val tokensSha256: String?
    ) {
        val checksumsPinned: Boolean get() = isSha256Digest(modelSha256) && isSha256Digest(tokensSha256)
    }
    data class Status(val language: Language, val availability: Availability, val detail: String)

    // Hindi/Sanskrit use the pinned IndicConformer export; Marathi uses the published
    // sherpa-onnx release manifest with exact model and language-token SHA-256 pins.
    private val packs = mapOf(
        Language.HINDI to Pack(
            Language.HINDI,
            "https://huggingface.co/parismitaglobalsolutions/indicconformer-sherpa-onnx/resolve/1a1e39e88931f4d6f19642085dcad5c47353d965/hi/model.int8.onnx",
            "915c71e04dd7e5378a4057fdebb252b3a587188e4e99db6d7ce0909ad5ad05fa",
            "https://huggingface.co/parismitaglobalsolutions/indicconformer-sherpa-onnx/resolve/1a1e39e88931f4d6f19642085dcad5c47353d965/tokens.txt",
            "ee60967630213f31951817ac8b402b92ec18cce80718a24a49b388e56672dfb2"
        ),
        Language.MARATHI to Pack(
            Language.MARATHI,
            "https://github.com/saeedtechshop/transly-speech-packs/releases/download/indic-v1/indicconformer-mr-int8-matmul.onnx",
            "2f175ac95ba94df5e70fb24a59619c4f0c892f62ac6dca353268f3d596a89289",
            "https://github.com/saeedtechshop/transly-speech-packs/releases/download/indic-v1/indicconformer-mr-tokens.txt",
            "1fa2b1c57360011169a4c47d987b41662ab1187c11fcbfa2af2bd827560b2f65"
        ),
        Language.SANSKRIT to Pack(
            Language.SANSKRIT,
            "https://huggingface.co/parismitaglobalsolutions/indicconformer-sherpa-onnx/resolve/46e904e48b5fc622eaf99588f827744cc0ba8d76/sa/model.int8.onnx",
            "08a878cdc31ef93c2a05545dbd0c44c5a95b3884d0754104beed984262a5b981",
            "https://huggingface.co/parismitaglobalsolutions/indicconformer-sherpa-onnx/resolve/1a1e39e88931f4d6f19642085dcad5c47353d965/tokens.txt",
            "ee60967630213f31951817ac8b402b92ec18cce80718a24a49b388e56672dfb2"
        )
    )
    private const val MAX_TRANSCRIPT_CHARS = 20_000
    private var activeRecognizerLanguage: Language? = null
    private var activeRecognizer: OfflineRecognizer? = null
    private val verifiedArtifactFingerprints = mutableMapOf<String, Triple<Long, Long, String>>()

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.MINUTES).followRedirects(true).build()

    fun canDownload(language: Language): Boolean = if (language == Language.ENGLISH) true else packs.getValue(language).checksumsPinned

    /** May hash large model artifacts; always call from Dispatchers.IO, never from UI composition. */
    fun status(context: Context, language: Language): Status {
        if (language == Language.ENGLISH) {
            val bundledInstall = runCatching { EnglishOfflineAsrRuntime.installBundled(context.applicationContext) }
            bundledInstall.exceptionOrNull()?.let { error ->
                return Status(language, Availability.MODEL_MISSING,
                    "APK में मौजूद English offline recognition model install नहीं हो सका: ${error.localizedMessage ?: "अज्ञात त्रुटि"}")
            }
            return if (EnglishOfflineAsrRuntime.isInstalled(context)) {
                Status(language, Availability.READY, "Offline English Parakeet model verified और तैयार है।")
            } else {
                Status(language, Availability.MODEL_MISSING, "English offline recognition model उपलब्ध नहीं है।")
            }
        }
        val pack = packs.getValue(language)
        if (!pack.checksumsPinned) return Status(language, Availability.CHECKSUM_NOT_PINNED,
            "इस भाषा के model/token files के verified SHA-256 अभी pin नहीं हैं। सुरक्षा के लिए download/load रोका गया है।")
        // Hindi ASR ships inside the APK. Provision it into app-private storage on
        // the existing IO status path so the first microphone tap never asks users
        // to open a model library or download the recognition pack.
        if (language == Language.HINDI) {
            val bundledInstall = runCatching { installBundled(context.applicationContext, language) }
            bundledInstall.exceptionOrNull()?.let { error ->
                return Status(language, Availability.MODEL_MISSING,
                    "APK में मौजूद Hindi offline recognition model install नहीं हो सका: ${error.localizedMessage ?: "अज्ञात त्रुटि"}")
            }
        }
        val dir = modelDirectory(context, language)
        val model = File(dir, "model.int8.onnx")
        val tokens = File(dir, "tokens.txt")
        if (!model.isFile) return Status(language, Availability.MODEL_MISSING, "Offline model डाउनलोड नहीं हुआ है।")
        if (!tokens.isFile) return Status(language, Availability.TOKENS_MISSING, "Tokenizer file उपलब्ध नहीं है।")
        if (!matchesPinnedDigest(model, pack.modelSha256!!) || !matchesPinnedDigest(tokens, pack.tokensSha256!!))
            return Status(language, Availability.INVALID_MODEL, "SHA-256 जाँच विफल। Model इस्तेमाल नहीं होगा।")
        return Status(language, Availability.READY, "Offline ${language.label} model verified और तैयार है।")
    }

    data class AutoTranscript(val text: String, val language: Language)

    /**
     * Hindi/English offline auto-detection. Both bundled recognizers decode the same
     * utterance; the output script is used as the language signal because sherpa's
     * current Kotlin result API does not expose a calibrated cross-model confidence.
     * This intentionally prefers an explicit script match over a guessed language.
     */
    @Synchronized
    fun transcribeAuto(context: Context, pcm16kMono: FloatArray): AutoTranscript {
        validateOfflineIndicPcm(pcm16kMono)
        val hindiStatus = status(context, Language.HINDI)
        check(hindiStatus.availability == Availability.READY) { hindiStatus.detail }
        val englishStatus = status(context, Language.ENGLISH)
        check(englishStatus.availability == Availability.READY) { englishStatus.detail }

        val hindiText = runCatching { transcribe(context, Language.HINDI, pcm16kMono) }.getOrNull().orEmpty()
        val englishText = runCatching { transcribe(context, Language.ENGLISH, pcm16kMono) }.getOrNull().orEmpty()
        val hindiScript = hindiText.count { it in '\u0900'..'\u097F' }
        val hindiLatin = hindiText.count { it in 'A'..'Z' || it in 'a'..'z' }
        val englishLatin = englishText.count { it in 'A'..'Z' || it in 'a'..'z' }
        val englishDevanagari = englishText.count { it in '\u0900'..'\u097F' }

        val hindiWords = setOf("है", "हैं", "और", "मैं", "आप", "क्या", "को", "का", "की", "से", "में", "नहीं", "करो", "बताओ", "मुझे", "यह", "वह", "हो", "था", "थी", "थे", "कृपया")
        val englishWords = setOf("the", "a", "an", "is", "are", "you", "i", "we", "please", "what", "how", "can", "could", "open", "close", "show", "play", "turn", "off", "on", "hello", "hi", "thanks", "tell", "me", "about", "do", "does", "where", "when", "why")
        val hindiLexical = hindiText.split(Regex("\\s+")).count { it.trim('।', ',', '.', '?', '!') in hindiWords }
        val englishLexical = englishText.lowercase().split(Regex("\\s+")).count { it.trim(',', '.', '?', '!', '\\'', '"') in englishWords }
        val hindiScore = if (hindiText.isBlank()) -1.0 else
            hindiScript.toDouble() / (hindiScript + hindiLatin).coerceAtLeast(1) + (hindiLexical * 0.2).coerceAtMost(0.8)
        val englishScore = if (englishText.isBlank()) -1.0 else
            englishLatin.toDouble() / (englishLatin + englishDevanagari).coerceAtLeast(1) + (englishLexical * 0.2).coerceAtMost(0.8)

        return when {
            hindiScore < 0 && englishScore < 0 ->
                throw IllegalStateException("Hindi और English दोनों offline models speech पहचान नहीं पाए।")
            englishScore > hindiScore ->
                AutoTranscript(englishText, Language.ENGLISH)
            hindiScore > englishScore ->
                AutoTranscript(hindiText, Language.HINDI)
            // If scripts are tied, keep the Hindi result only when it contains
            // actual Devanagari; otherwise prefer the English recognizer.
            hindiScript > 0 -> AutoTranscript(hindiText, Language.HINDI)
            else -> AutoTranscript(englishText, Language.ENGLISH)
        }
    }

    /** Downloads only files with source-controlled SHA-256 pins; .part is verified before rename. */
    /** Performs blocking network/file work; callers must dispatch this method to IO. */
    @Synchronized
    fun download(context: Context, language: Language, onProgress: (String) -> Unit = {}) {
        if (language == Language.ENGLISH) {
            EnglishOfflineAsrRuntime.download(context, onProgress)
            return
        }
        val pack = packs.getValue(language)
        require(pack.checksumsPinned) {
            "${language.label} model download blocked: model और tokenizer SHA-256 pin नहीं हैं।"
        }
        val dir = modelDirectory(context, language)
        check(dir.exists() || dir.mkdirs()) { "Model storage folder could not be created." }
        downloadVerified(pack.modelUrl, pack.modelSha256!!, File(dir, "model.int8.onnx"), onProgress)
        downloadVerified(pack.tokensUrl, pack.tokensSha256!!, File(dir, "tokens.txt"), onProgress)
        releaseRecognizer()
        val verified = status(context, language)
        check(verified.availability == Availability.READY) { verified.detail }
    }

    private fun downloadVerified(url: String, expectedSha: String, destination: File, onProgress: (String) -> Unit) {
        require(isSha256Digest(expectedSha)) { "A pinned SHA-256 digest is required." }
        val partial = File(destination.parentFile, destination.name + ".part")
        val backup = File(destination.parentFile, destination.name + ".bak")
        // Recover an interrupted replacement before cleaning any temporary files. If the
        // previous install moved the valid model to .bak but failed before installing the
        // new one, never delete that only remaining verified copy.
        recoverModelBackup(destination, backup, expectedSha)
        check(!partial.exists() || partial.delete()) { "Could not clear an interrupted model download." }
        try {
            val request = Request.Builder().url(url).get().header("User-Agent", "ShraddhaAI-Offline-ASR").build()
            http.newCall(request).execute().use { response ->
                check(response.isSuccessful) { "Model download failed (HTTP ${response.code})." }
                val body = requireNotNull(response.body) { "Model download returned an empty response." }
                val declaredLength = body.contentLength()
                val maxArtifactBytes = 350L * 1024L * 1024L
                val minimumFreeBytes = 100L * 1024L * 1024L
                check(declaredLength < 0L || declaredLength <= maxArtifactBytes) {
                    "Model artifact exceeded the 350 MB safety limit."
                }
                if (declaredLength >= 0L) {
                    check(destination.parentFile.usableSpace >= declaredLength + minimumFreeBytes) {
                        "Not enough free storage for the model and 100 MB safety reserve."
                    }
                }
                FileOutputStream(partial).use { output ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(256 * 1024)
                        try {
                            var total = 0L
                            var lastReportedMegabyte = -1L
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                total += read
                                check(total <= maxArtifactBytes) { "Model artifact exceeded the 350 MB safety limit." }
                                check(destination.parentFile.usableSpace >= read + minimumFreeBytes) {
                                    "Model download stopped before exhausting device storage."
                                }
                                output.write(buffer, 0, read)
                                val downloadedMegabytes = total / (1024 * 1024)
                                if (downloadedMegabytes != lastReportedMegabyte) {
                                    lastReportedMegabyte = downloadedMegabytes
                                    onProgress("Downloaded $downloadedMegabytes MB")
                                }
                            }
                            check(declaredLength < 0L || total == declaredLength) {
                                "Model download ended before the declared content length."
                            }
                            output.fd.sync()
                        } finally {
                            buffer.fill(0)
                        }
                    }
                }
            }
            if (!sha256File(partial).equals(expectedSha, true)) {
                throw SecurityException("SHA-256 mismatch. Downloaded file deleted; it will not be loaded.")
            }
            if (destination.exists()) {
                check(destination.renameTo(backup)) { "Could not preserve the previously installed model." }
            }
            if (!partial.renameTo(destination)) {
                if (backup.exists()) backup.renameTo(destination)
                throw IllegalStateException("Verified model could not be atomically installed.")
            }
            check(!backup.exists() || backup.delete()) {
                "New model is installed, but the previous model backup could not be removed."
            }
            synchronized(this) { verifiedArtifactFingerprints.remove(destination.absolutePath) }
        } finally {
            partial.delete()
            if (!destination.exists() && backup.exists()) backup.renameTo(destination)
        }
    }

    /** Offline one-utterance decode; input is mono Float32 PCM sampled at 16 kHz. */
    @Synchronized
    fun transcribe(context: Context, language: Language, pcm16kMono: FloatArray): String {
        validateOfflineIndicPcm(pcm16kMono)
        if (language == Language.ENGLISH) {
            releaseRecognizer()
            return EnglishOfflineAsrRuntime.transcribe(context, pcm16kMono)
        }
        EnglishOfflineAsrRuntime.close()
        val current = status(context, language)
        check(current.availability == Availability.READY) { current.detail }
        val dir = modelDirectory(context, language)
        val config = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = 16_000, featureDim = 80),
            modelConfig = OfflineModelConfig(
                nemo = OfflineNemoEncDecCtcModelConfig(model = File(dir, "model.int8.onnx").absolutePath),
                tokens = File(dir, "tokens.txt").absolutePath,
                numThreads = 2, provider = "cpu"
            ),
            decodingMethod = "greedy_search"
        )
        val recognizer = if (activeRecognizer == null || activeRecognizerLanguage != language) {
            releaseRecognizer()
            OfflineRecognizer(config = config).also {
                activeRecognizer = it
                activeRecognizerLanguage = language
            }
        } else activeRecognizer!!
        val stream = recognizer.createStream()
        return try {
            stream.acceptWaveform(pcm16kMono, sampleRate = 16_000)
            recognizer.decode(stream)
            val transcript = recognizer.getResult(stream).text.trim()
            check(transcript.isNotEmpty()) {
                "Offline ${language.label} speech recognition returned no words. Try a clearer recording."
            }
            check(transcript.length <= MAX_TRANSCRIPT_CHARS) {
                "Offline transcript exceeded the safety limit."
            }
            transcript
        } finally {
            runCatching { stream.release() }
        }
    }


    @Synchronized
    private fun releaseRecognizer() {
        runCatching { activeRecognizer?.release() }
        activeRecognizer = null
        activeRecognizerLanguage = null
    }

    @Synchronized
    private fun matchesPinnedDigest(file: File, expectedSha: String): Boolean {
        if (!file.isFile) return false
        val key = file.absolutePath
        val fingerprint = Triple(file.length(), file.lastModified(), expectedSha.lowercase())
        if (verifiedArtifactFingerprints[key] == fingerprint) return true
        val actual = runCatching { sha256File(file) }.getOrNull() ?: return false
        if (Triple(file.length(), file.lastModified(), expectedSha.lowercase()) != fingerprint || !actual.equals(expectedSha, true)) {
            verifiedArtifactFingerprints.remove(key)
            return false
        }
        verifiedArtifactFingerprints[key] = fingerprint
        return true
    }

    @Synchronized
    /** Blocking APK asset provisioning. Invoke on a worker thread, never from status/UI. */
    @Synchronized
    fun installBundled(context: Context, language: Language) {
        require(language == Language.HINDI) { "Only Hindi Indic ASR is bundled" }
        val pack = packs.getValue(language)
        installBundledIndic(context, modelDirectory(context, language), pack)
    }

    private fun installBundledIndic(context: Context, dir: File, pack: Pack) {
        check(dir.isDirectory || dir.mkdirs()) { "Could not prepare private Indic model storage." }
        listOf("model.int8.onnx" to pack.modelSha256!!, "tokens.txt" to pack.tokensSha256!!).forEach { (name, expected) ->
            val target = File(dir, name)
            if (!matchesPinnedDigest(target, expected)) {
                val temp = File(dir, "$name.bundled-part")
                try {
                    context.assets.open("bundled-${pack.language.code}-asr/$name").use { input ->
                        temp.outputStream().use { output -> input.copyTo(output) }
                    }
                    check(sha256File(temp).equals(expected, true)) { "Bundled Indic ASR checksum mismatch: $name" }
                    check(temp.renameTo(target)) { "Could not install bundled Indic ASR: $name" }
                } finally { temp.delete() }
            }
        }
    }

    private fun modelDirectory(context: Context, language: Language) =
        File(context.noBackupFilesDir, "speech/indicconformer/${language.code}")


}
