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
import java.io.BufferedInputStream
import java.io.FileInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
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
    data class Status(
        val ready: Boolean,
        val detail: String,
        val source: String? = null,
        val version: String? = null,
        val license: String? = null,
        val attribution: String? = null
    )

    @Volatile private var activeTrack: AudioTrack? = null
    @Volatile private var activeCompletion: CountDownLatch? = null
    private val playbackLock = Any()
    private val speaking = AtomicBoolean(false)
    private val playbackEpoch = AtomicLong(0)

    private fun directory(context: Context, language: Language) =
        File(context.applicationContext.filesDir, "shraddha_voice/${language.folder}")

    /**
     * Resolve an interrupted voice-pack swap using the digest committed in preferences.
     * Never discard either copy merely because a destination directory happens to exist.
     */
    private fun recoverVoiceBackup(context: Context, language: Language, destination: File, backup: File) {
        if (!backup.exists()) return
        val expectedDigest = context.applicationContext
            .getSharedPreferences("shraddha_local_voice_pack", Context.MODE_PRIVATE)
            .getString("${language.folder}_pack_sha256", null)
            ?.takeIf { VoicePackIntegrity.isSha256(it) }
            ?: error("An interrupted voice-pack replacement was found, but its committed fingerprint is unavailable. Both copies were preserved.")
        val destinationMatches = destination.isDirectory &&
            runCatching { packSha256(destination).equals(expectedDigest, ignoreCase = true) }.getOrDefault(false)
        val backupMatches = backup.isDirectory &&
            runCatching { packSha256(backup).equals(expectedDigest, ignoreCase = true) }.getOrDefault(false)
        when {
            destinationMatches -> check(backup.deleteRecursively()) {
                "The active verified voice pack is safe, but its stale backup could not be cleared."
            }
            backupMatches -> {
                if (destination.exists()) check(destination.deleteRecursively()) {
                    "Could not replace the uncommitted voice pack; the previous verified backup remains preserved."
                }
                check(backup.renameTo(destination)) {
                    "The previous verified voice pack could not be restored; its backup remains preserved."
                }
            }
            else -> error("Neither voice-pack copy matches the last committed fingerprint. Both copies were preserved for recovery.")
        }
    }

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
        val actualDigest = runCatching { packSha256(dir) }.getOrElse {
            return Status(false, "Local voice pack integrity could not be checked: ${it.localizedMessage ?: "file read failed"}")
        }
        if (!actualDigest.equals(importedDigest, ignoreCase = true)) {
            return Status(false, "Local voice pack fingerprint mismatch. Re-import the voice pack before playback.")
        }
        val manifest = runCatching { JSONObject(packManifest.readText(Charsets.UTF_8)) }.getOrNull()
        return Status(
            true,
            "Local ${language.name.lowercase()} voice pack is installed and its complete fingerprint is verified. Publisher identity is not independently authenticated.",
            source = manifest?.optString("source_url")?.takeIf { it.startsWith("https://") },
            version = manifest?.optString("model_version")?.takeIf { it.isNotBlank() },
            license = manifest?.optString("license")?.takeIf { it.isNotBlank() },
            attribution = manifest?.optString("attribution")?.takeIf { it.isNotBlank() }
        )
    }

    /** Removes one imported language pack and its committed local fingerprint. */
    @Synchronized
    fun remove(context: Context, language: Language): Result<Status> = runCatching {
        stop()
        val app = context.applicationContext
        val target = directory(app, language)
        val backup = File(target.parentFile, target.name + ".backup")
        val staging = File(target.parentFile, target.name + ".importing")
        val downloading = File(target.parentFile, target.name + ".downloading")
        if (target.exists()) check(target.deleteRecursively()) {
            "Could not remove the selected local voice pack."
        }
        if (backup.exists()) check(backup.deleteRecursively()) {
            "Voice pack removed, but its recovery backup could not be cleared."
        }
        staging.deleteRecursively()
        downloading.deleteRecursively()
        val prefs = app.getSharedPreferences("shraddha_local_voice_pack", Context.MODE_PRIVATE)
        check(prefs.edit().remove(language.folder + "_pack_sha256").commit()) {
            "Voice pack files were removed, but its stored fingerprint could not be cleared."
        }
        Status(false, "Local " + language.name.lowercase() + " voice pack was removed from this device.")
    }
    /**
     * Imports a user-selected Piper model folder into app-private storage.
     * Expected root entries: model.onnx, model.onnx.json, tokens.txt, espeak-ng-data/, voice-pack.json and LICENSE.
     * This checks file structure and records a digest; it does not verify publisher identity or licensing.
     */
    @Synchronized
    fun installFromTree(context: Context, treeUri: Uri, language: Language): Result<Status> = runCatching {
        val root = requireNotNull(DocumentFile.fromTreeUri(context, treeUri)) {
            "Selected voice folder could not be opened."
        }
        require(root.isDirectory) { "Select the folder containing the voice model files." }
        val staging = File(context.applicationContext.filesDir, "shraddha_voice/${language.folder}.importing")
        val destination = directory(context, language)
        val backup = File(destination.parentFile, destination.name + ".backup")
        recoverVoiceBackup(context, language, destination, backup)
        staging.deleteRecursively()
        check(staging.mkdirs()) { "Could not create private voice model storage." }
        try {
            val copiedEntries = intArrayOf(0)
            val copiedBytes = longArrayOf(0L)
            listOf("model.onnx", "model.onnx.json", "tokens.txt", "espeak-ng-data", "voice-pack.json", "LICENSE").forEach { name ->
                val source = root.findFile(name) ?: error("Voice pack is missing $name.")
                copyDocument(context, source, File(staging, name), when (name) {
                    "espeak-ng-data" -> 100L * 1024L * 1024L
                    "LICENSE" -> 1L * 1024L * 1024L
                    "voice-pack.json" -> 64L * 1024L
                    else -> 350L * 1024L * 1024L
                }, entryCounter = copiedEntries, byteCounter = copiedBytes)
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
            check(manifest.optString("voice_name").lowercase() in setOf("shraddha", "priyamvada") &&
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
            val declaredDigests = buildMap {
                val keys = declaredFiles.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    put(key, declaredFiles.optString(key))
                }
            }
            VoicePackIntegrity.verify(staging, declaredDigests).getOrThrow()
            check(staging.walkTopDown().filter { it.isFile }.sumOf { it.length() } <= 475L * 1024L * 1024L) {
                "Complete voice pack exceeded the 475 MB total storage limit."
            }
            val digest = packSha256(staging)
            destination.parentFile?.let { check(it.exists() || it.mkdirs()) }
            if (backup.exists()) check(backup.deleteRecursively()) { "Could not clear old voice backup." }
            if (destination.exists()) check(destination.renameTo(backup)) { "Could not preserve previous voice pack." }
            if (!staging.renameTo(destination)) {
                if (backup.exists()) check(backup.renameTo(destination)) {
                    "The previous voice pack could not be restored; its backup remains preserved."
                }
                error("Could not activate the imported voice pack.")
            }
            try {
                check(context.getSharedPreferences("shraddha_local_voice_pack", Context.MODE_PRIVATE)
                    .edit().putString("${language.folder}_pack_sha256", digest).commit()) {
                    "Could not save local voice pack fingerprint."
                }
            } catch (failure: Throwable) {
                destination.deleteRecursively()
                if (backup.exists() && !backup.renameTo(destination)) {
                    throw IllegalStateException(
                        "The new voice fingerprint could not be saved and the previous pack remains in its backup.",
                        failure
                    )
                }
                throw failure
            }
            backup.deleteRecursively()
            status(context, language)
        } catch (failure: Throwable) {
            staging.deleteRecursively()
            throw failure
        }
    }

    /**
     * Downloads the pinned sherpa-onnx Priyamvada Hindi Piper model, verifies the publisher's
     * SHA-256 for the archive, safely extracts the expected payload and installs it privately.
     * The upstream dataset is marked CC BY-NC-SA 4.0; the ONNX weight license is not independently
     * verified, so installation is gated behind an explicit private/non-commercial-use attestation.
     */
    @Synchronized
    fun downloadAndInstallPriyamvadaHindi(
        context: Context,
        authorizedPrivateNonCommercialUse: Boolean,
        onProgress: (String) -> Unit = {}
    ): Result<Status> = runCatching {
        require(authorizedPrivateNonCommercialUse) {
            "पहले model की licensing शर्तें पढ़कर private, non-commercial use की पुष्टि करें।"
        }
        val app = context.applicationContext
        val workRoot = File(app.cacheDir, "shraddha-priyamvada-download")
        val archive = File(workRoot, "voice.tar.bz2")
        val extracted = File(workRoot, "extracted")
        val staging = File(app.filesDir, "shraddha_voice/hi.downloading")
        val destination = directory(app, Language.HINDI)
        val backup = File(destination.parentFile, destination.name + ".backup")
        recoverVoiceBackup(app, Language.HINDI, destination, backup)
        workRoot.deleteRecursively()
        staging.deleteRecursively()
        check(workRoot.mkdirs() && extracted.mkdirs()) { "Hindi voice download temporary storage could not be created." }
        try {
            var current = URL(HINDI_VOICE_ARCHIVE_URL)
            var redirects = 0
            var connection: HttpURLConnection? = null
            try {
                while (true) {
                    require(current.protocol.equals("https", true) &&
                        current.host.lowercase() in HINDI_VOICE_ALLOWED_HOSTS) {
                        "Hindi voice download redirect was outside the trusted HTTPS hosts."
                    }
                    connection = (current.openConnection() as HttpURLConnection).apply {
                        instanceFollowRedirects = false
                        connectTimeout = 20_000
                        readTimeout = 30_000
                        requestMethod = "GET"
                        setRequestProperty("User-Agent", "ShraddhaAI-OfflineVoice/1")
                        setRequestProperty("Accept", "application/octet-stream")
                    }
                    val response = connection.responseCode
                    if (response in setOf(301, 302, 303, 307, 308)) {
                        require(++redirects <= 5) { "Hindi voice download exceeded the redirect limit." }
                        val location = connection.getHeaderField("Location")
                            ?: error("Hindi voice download redirect did not include a destination.")
                        current = URL(current, location)
                        connection.disconnect()
                        connection = null
                        continue
                    }
                    require(response == HttpURLConnection.HTTP_OK) {
                        "Hindi voice publisher returned HTTP " + response + "."
                    }
                    val expectedLength = connection.getHeaderField("Content-Length")?.toLongOrNull() ?: -1L
                    require(expectedLength in -1L..MAX_HINDI_ARCHIVE_BYTES) {
                        "Hindi voice archive exceeds the 90 MB download limit."
                    }
                    val digest = MessageDigest.getInstance("SHA-256")
                    var received = 0L
                    var lastProgressBytes = 0L
                    connection.inputStream.use { input ->
                        FileOutputStream(archive).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            try {
                                while (true) {
                                    if (Thread.currentThread().isInterrupted) throw InterruptedException("Hindi voice download cancelled.")
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    received += count.toLong()
                                    require(received <= MAX_HINDI_ARCHIVE_BYTES) {
                                        "Hindi voice archive exceeded the 90 MB download limit."
                                    }
                                    output.write(buffer, 0, count)
                                    digest.update(buffer, 0, count)
                                    if (received - lastProgressBytes >= 1024L * 1024L) {
                                        lastProgressBytes = received
                                        onProgress("Hindi voice archive डाउनलोड हो रहा है: " + received / (1024 * 1024) + " MB")
                                    }
                                }
                            } finally {
                                buffer.fill(0)
                            }
                        }
                    }
                    require(expectedLength < 0L || received == expectedLength) {
                        "Hindi voice archive size did not match the publisher response."
                    }
                    val actualDigest = digest.digest().joinToString("") { "%02x".format(it) }
                    require(actualDigest.equals(HINDI_VOICE_ARCHIVE_SHA256, true)) {
                        "Hindi voice archive SHA-256 verification failed; model was not installed."
                    }
                    break
                }
            } finally {
                connection?.disconnect()
            }

            onProgress("Verified archive. सुरक्षित रूप से extract किया जा रहा है…")
            var extractedBytes = 0L
            var entryCount = 0
            TarArchiveInputStream(BZip2CompressorInputStream(BufferedInputStream(FileInputStream(archive)), true)).use { tar ->
                while (true) {
                    val entry = tar.nextTarEntry ?: break
                    entryCount++
                    require(entryCount <= 5_500) { "Hindi voice archive contains too many entries." }
                    require(!entry.isSymbolicLink && !entry.isLink) { "Hindi voice archive contains a link entry." }
                    val rawRelative = entry.name.replace('\\', '/')
                    val segments = rawRelative.split('/')
                    require(rawRelative.isNotBlank() && !rawRelative.startsWith("/") &&
                        segments.none { it == ".." || it.isBlank() }) {
                        "Hindi voice archive contains an unsafe file path."
                    }
                    val relative = segments.filter { it != "." }.joinToString("/")
                    require(relative.isNotBlank()) { "Hindi voice archive contains an empty file path." }
                    val target = File(extracted, relative)
                    require(target.canonicalPath.startsWith(extracted.canonicalPath + File.separator)) {
                        "Hindi voice archive attempted to write outside its extraction folder."
                    }
                    if (entry.isDirectory) {
                        check(target.exists() || target.mkdirs()) { "Could not create a Hindi voice data folder." }
                    } else {
                        require(entry.isFile) { "Hindi voice archive contains an unsupported entry." }
                        require(entry.size in 1L..MAX_HINDI_EXTRACTED_BYTES) {
                            "Hindi voice archive contains an empty or oversized file."
                        }
                        check(target.parentFile?.exists() == true || target.parentFile?.mkdirs() == true) {
                            "Could not create a Hindi voice extraction folder."
                        }
                        var entryBytes = 0L
                        FileOutputStream(target).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            try {
                                while (true) {
                                    val count = tar.read(buffer)
                                    if (count < 0) break
                                    entryBytes += count.toLong()
                                    extractedBytes += count.toLong()
                                    require(entryBytes <= MAX_HINDI_EXTRACTED_BYTES &&
                                        extractedBytes <= MAX_HINDI_EXTRACTED_BYTES) {
                                        "Hindi voice extraction exceeded the 475 MB safety limit."
                                    }
                                    output.write(buffer, 0, count)
                                }
                            } finally {
                                buffer.fill(0)
                            }
                        }
                        require(entryBytes == entry.size) { "Hindi voice archive contains a truncated file." }
                    }
                }
            }

            val model = extracted.walkTopDown().firstOrNull {
                it.isFile && it.name == "hi_IN-priyamvada-medium.onnx"
            } ?: error("Verified Hindi voice archive did not contain the expected Priyamvada model.")
            val modelDir = model.parentFile ?: error("Hindi voice model folder is missing.")
            val metadata = File(modelDir, "hi_IN-priyamvada-medium.onnx.json")
            val tokens = File(modelDir, "tokens.txt")
            val espeak = File(modelDir, "espeak-ng-data")
            require(metadata.isFile && tokens.isFile && espeak.isDirectory &&
                espeak.listFiles()?.isNotEmpty() == true) {
                "Hindi voice archive is incomplete: model metadata, tokens or eSpeak data is missing."
            }
            require(model.length() in 1L..350L * 1024L * 1024L &&
                tokens.length() in 1L..20L * 1024L * 1024L) {
                "Hindi voice model or tokenizer is outside the supported size."
            }

            check(staging.mkdirs()) { "Could not create private Hindi voice installation folder." }
            model.copyTo(File(staging, "model.onnx"), overwrite = true)
            metadata.copyTo(File(staging, "model.onnx.json"), overwrite = true)
            tokens.copyTo(File(staging, "tokens.txt"), overwrite = true)
            espeak.copyRecursively(File(staging, "espeak-ng-data"), overwrite = true)
            File(staging, "LICENSE").writeText(
                "Priyamvada Hindi Piper voice model provenance. Source: " + HINDI_VOICE_MODEL_CARD_URL +
                    "\nThe upstream model card identifies the training dataset license as CC BY-NC-SA 4.0. " +
                    "This does not independently establish the trained ONNX weights license, speaker consent, " +
                    "or generated-audio terms. Private non-commercial evaluation only; do not redistribute " +
                    "or use commercially unless all applicable rights are independently confirmed.\n",
                Charsets.UTF_8
            )
            val declaredFiles = JSONObject()
            staging.walkTopDown().filter { it.isFile }.sortedBy {
                it.relativeTo(staging).invariantSeparatorsPath
            }.forEach { file ->
                declaredFiles.put(
                    file.relativeTo(staging).invariantSeparatorsPath,
                    VoicePackIntegrity.sha256(file)
                )
            }
            VoicePackIntegrity.verify(staging, declaredFiles.keys().asSequence().associateWith {
                declaredFiles.getString(it)
            }).getOrThrow()
            val manifest = JSONObject()
                .put("voice_name", "Priyamvada")
                .put("language", "hi")
                .put("authorized_use", true)
                .put("license", "CC-BY-NC-SA-4.0 dataset provenance; ONNX weight license not independently verified; private non-commercial evaluation only")
                .put("source", HINDI_VOICE_ARCHIVE_URL)
                .put("files", declaredFiles)
            File(staging, "voice-pack.json").writeText(manifest.toString(), Charsets.UTF_8)
            val packDigest = packSha256(staging)
            check(destination.parentFile?.exists() == true || destination.parentFile?.mkdirs() == true) {
                "Could not create private Hindi voice storage."
            }
            if (backup.exists()) check(backup.deleteRecursively()) { "Could not clear the previous Hindi voice backup." }
            if (destination.exists()) check(destination.renameTo(backup)) { "Could not preserve the previous Hindi voice pack." }
            if (!staging.renameTo(destination)) {
                if (backup.exists()) check(backup.renameTo(destination)) {
                    "The previous Hindi voice pack could not be restored; its backup remains preserved."
                }
                error("Could not activate the downloaded Hindi voice pack.")
            }
            try {
                check(app.getSharedPreferences("shraddha_local_voice_pack", Context.MODE_PRIVATE)
                    .edit().putString("hi_pack_sha256", packDigest).commit()) {
                    "Could not save the Hindi voice pack fingerprint."
                }
            } catch (failure: Throwable) {
                destination.deleteRecursively()
                if (backup.exists() && !backup.renameTo(destination)) {
                    throw IllegalStateException(
                        "The new Hindi voice fingerprint could not be saved and the previous pack remains in its backup.",
                        failure
                    )
                }
                throw failure
            }
            backup.deleteRecursively()
            onProgress("Priyamvada Hindi offline voice installed and verified.")
            status(app, Language.HINDI)
        } catch (failure: Throwable) {
            staging.deleteRecursively()
            throw failure
        } finally {
            workRoot.deleteRecursively()
        }
    }

    private fun copyDocument(
        context: Context,
        source: DocumentFile,
        target: File,
        maxBytes: Long,
        depth: Int = 0,
        entryCounter: IntArray,
        byteCounter: LongArray
    ) {
        entryCounter[0] += 1
        require(entryCounter[0] <= MAX_VOICE_PACK_ENTRIES) {
            "Voice pack contains too many files or directories."
        }
        require(depth <= 8) { "Voice pack folder nesting is too deep." }
        if (source.isDirectory) {
            check(target.exists() || target.mkdirs()) { "Could not create voice data folder." }
            val children = source.listFiles()
            check(children.size <= 2000) { "Voice pack folder contains too many entries." }
            children.forEach { child ->
                val name = child.name
                require(!name.isNullOrBlank() && name != "." && name != ".." &&
                    !name.contains('/') && name.none { it.isISOControl() }) {
                    "Voice pack contains an invalid file name."
                }
                copyDocument(context, child, File(target, name), maxBytes, depth + 1, entryCounter, byteCounter)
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
                    try {
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            byteCounter[0] += count.toLong()
                            check(total <= maxBytes) { "Voice pack file exceeded its size limit." }
                            check(byteCounter[0] <= MAX_VOICE_PACK_TOTAL_BYTES) {
                                "Complete voice pack exceeded the 475 MB total storage limit."
                            }
                            output.write(buffer, 0, count)
                        }
                        check(total > 0L) { "Voice pack file is empty: ${source.name}" }
                    } finally {
                        buffer.fill(0)
                    }
                }
            }
        }
    }

    private fun packSha256(directory: File): String {
        require(directory.isDirectory && !java.nio.file.Files.isSymbolicLink(directory.toPath())) {
            "Voice pack root is not a regular private directory."
        }
        val rootPath = directory.canonicalFile.toPath()
        val pending = java.util.ArrayDeque<Pair<File, Int>>()
        val files = ArrayList<File>()
        pending.addLast(directory to 0)
        var visited = 0
        var totalBytes = 0L
        while (pending.isNotEmpty()) {
            val (entry, depth) = pending.removeLast()
            require(++visited <= MAX_VOICE_PACK_ENTRIES && depth <= 8) {
                "Voice pack contains too many entries or nested folders."
            }
            require(!java.nio.file.Files.isSymbolicLink(entry.toPath())) {
                "Voice pack cannot contain symbolic links."
            }
            val canonical = entry.canonicalFile.toPath()
            require(canonical.startsWith(rootPath) && canonical != rootPath) {
                "Voice pack entry escaped its private storage directory."
            }
            if (entry.isDirectory) {
                val children = entry.listFiles()
                    ?: error("Voice pack folder could not be listed safely.")
                require(children.size <= 2_000) { "Voice pack folder contains too many entries." }
                children.forEach { child ->
                    require(child.name.isNotBlank() && child.name != "." && child.name != ".." &&
                        child.name.none { it.isISOControl() || Character.getType(it.code) == Character.FORMAT.toInt() } &&
                        '/' !in child.name && '\\' !in child.name
                    ) { "Voice pack contains an invalid file name." }
                    pending.addLast(child to depth + 1)
                }
            } else {
                require(entry.isFile) { "Voice pack contains an unsupported filesystem entry." }
                val size = entry.length()
                require(size in 1..MAX_VOICE_PACK_TOTAL_BYTES - totalBytes) {
                    "Voice pack exceeds its verified total storage limit."
                }
                totalBytes += size
                files += entry
            }
        }

        val digest = MessageDigest.getInstance("SHA-256")
        files.sortedBy { it.relativeTo(directory).invariantSeparatorsPath }.forEach { file ->
            val relativePath = file.relativeTo(directory).invariantSeparatorsPath
            val nameBytes = relativePath.toByteArray(Charsets.UTF_8)
            try {
                digest.update(nameBytes)
            } finally {
                nameBytes.fill(0)
            }
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                var fileBytes = 0L
                try {
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        fileBytes += count.toLong()
                        require(fileBytes <= file.length() && fileBytes <= MAX_VOICE_PACK_TOTAL_BYTES) {
                            "Voice pack changed while its fingerprint was being calculated."
                        }
                        digest.update(buffer, 0, count)
                    }
                    require(fileBytes == file.length()) {
                        "Voice pack changed while its fingerprint was being calculated."
                    }
                } finally {
                    buffer.fill(0)
                }
            }
        }
        val result = digest.digest()
        return try {
            result.joinToString("") { "%02x".format(it) }
        } finally {
            result.fill(0)
        }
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
            // status() has just verified the complete installed pack fingerprint on this IO thread.
            // Respect the voice author's Piper synthesis profile instead of forcing
            // one generic prosody/noise configuration onto every imported language voice.
            val profile = PiperVoiceProfile.fromJson(
                File(dir, "model.onnx.json").readText(Charsets.UTF_8)
            )
            val config = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    vits = OfflineTtsVitsModelConfig(
                        model = File(dir, "model.onnx").absolutePath,
                        tokens = File(dir, "tokens.txt").absolutePath,
                        dataDir = File(dir, "espeak-ng-data").absolutePath,
                        noiseScale = profile.noiseScale,
                        noiseScaleW = profile.noiseScaleW,
                        lengthScale = profile.lengthScale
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

    private const val HINDI_VOICE_ARCHIVE_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-hi_IN-priyamvada-medium.tar.bz2"
    private const val HINDI_VOICE_ARCHIVE_SHA256 =
        "399d91cc97eb288725633261f26b715f9a971e3bf7ec4fa1d7910cd0080d37eb"
    private const val HINDI_VOICE_MODEL_CARD_URL =
        "https://huggingface.co/rhasspy/piper-voices/tree/main/hi/hi_IN/priyamvada/medium"
    private val HINDI_VOICE_ALLOWED_HOSTS =
        setOf("github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")
    private const val MAX_VOICE_PACK_ENTRIES = 5_500
    private const val MAX_VOICE_PACK_TOTAL_BYTES = 475L * 1024L * 1024L
    private const val MAX_HINDI_ARCHIVE_BYTES = 90L * 1024L * 1024L
    private const val MAX_HINDI_EXTRACTED_BYTES = 475L * 1024L * 1024L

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
