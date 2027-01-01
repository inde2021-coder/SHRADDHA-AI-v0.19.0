package com.Lia.assistant.voice.mithi

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Pinned Oomni Mithi Tiny ONNX pack; upstream model is Apache-2.0. */
object MithiTinyAssetManager {
    data class Part(val name: String, val size: Int, val expanded: Int, val sha256: String, val url: String)
    const val MODEL_ID = "mithi_tiny"
    private const val MODEL_REV = "7015ece3e202cac76dfb12e1c73bf8225570666a"

    val parts = listOf(
        Part("config.json",3775,3775,"289b6b49595d7620f3666b2b827fd627997ac4c0349cd32c6c2741bafee40b38","https://huggingface.co/Oomni/mithi-tiny/resolve/$MODEL_REV/config.json"),
        Part("decoder.onnx.gz",6915215,11111589,"79c4778baf7ba5fe7eb6e866302b7bd8ee40293e64d2816fa10ff107b3ae8d12","https://huggingface.co/Oomni/mithi-tiny/resolve/$MODEL_REV/onnx/decoder.onnx.gz"),
        Part("depth.bin.gz",615166,661124,"1b0ed26b1077b841014246949f5aeae2b26cb72facf6a67f563585ca4e64b84b","https://huggingface.co/Oomni/mithi-tiny/resolve/$MODEL_REV/onnx/depth.bin.gz"),
        Part("depth.json",8596,8596,"b3bdd65a8544a6abb143df1013857df71dcaa89c0767620c591dbd8c6d22f337","https://huggingface.co/Oomni/mithi-tiny/resolve/$MODEL_REV/onnx/depth.json"),
        Part("mithi.json",5118,5118,"7d488d209a04528f19cd3e3d1dc410dcee12b87e8b9f37195415213c55836a59","https://huggingface.co/Oomni/mithi-tiny/resolve/$MODEL_REV/onnx/mithi.json"),
        Part("reader.onnx.gz",934318,1029260,"bc7ecf52d343fb3a1fcc484c0124fd8de9cc4d49e44becf3c8d54c5b61680a17","https://huggingface.co/Oomni/mithi-tiny/resolve/$MODEL_REV/onnx/reader.onnx.gz"),
        Part("voices.json",5373,5373,"5c7e1b11c6df8a28ef07040177d9213c16a2a46e2e5f4783c2175e54e7fc7090","https://huggingface.co/Oomni/mithi-tiny/resolve/$MODEL_REV/onnx/voices.json"),
        Part("word_encoder.onnx.gz",494120,940844,"04ef0bb28cf4b7167e6df0d52285636ce296df4934de245b86c69bf3beb7cd64","https://huggingface.co/Oomni/mithi-tiny/resolve/$MODEL_REV/onnx/word_encoder.onnx.gz"),
        Part("writer_kv.onnx.gz",1168452,1289148,"df96fd864b7fb721538f5caf4d01c783e6d8e67e0ac2f120b0fc4af496b86229","https://huggingface.co/Oomni/mithi-tiny/resolve/$MODEL_REV/onnx/writer_kv.onnx.gz"),
        Part("writer_mem.onnx.gz",147445,159494,"2e69eb098a6de135f2351459189183961f55d9b2e7fc6994a32972561bfc9767","https://huggingface.co/Oomni/mithi-tiny/resolve/$MODEL_REV/onnx/writer_mem.onnx.gz")
    )

    private fun modelInstalled(context: Context): Boolean {
        val dir = File(context.filesDir, MODEL_ID)
        return parts.all { PinnedDownload.verify(File(dir,it.name),it.size.toLong(),it.sha256) }
    }

    fun isInstalled(context: Context): Boolean =
        modelInstalled(context) && MithiTinyPhonemizer.areDictionariesInstalled(context)

    /**
     * Installs the checksum-pinned voice pack already packaged in the APK.
     * No network request is made from the speech path.
     */
    fun installBundled(context: Context): Result<Unit> = runCatching {
        val modelDir = File(context.filesDir, MODEL_ID)
        check(modelDir.mkdirs() || modelDir.isDirectory) { "Cannot create bundled Charvi model folder." }
        for (part in parts) {
            val target = File(modelDir, part.name)
            if (!PinnedDownload.verify(target, part.size.toLong(), part.sha256)) {
                val temp = File(modelDir, part.name + ".bundled")
                temp.delete()
                context.assets.open("mithi_tiny/" + part.name).use { input ->
                    temp.outputStream().buffered().use { output -> input.copyTo(output) }
                }
                check(PinnedDownload.verify(temp, part.size.toLong(), part.sha256)) {
                    "Bundled Charvi model checksum mismatch: ${part.name}"
                }
                if (target.exists()) check(target.delete()) { "Cannot replace invalid Charvi model part." }
                check(temp.renameTo(target)) { "Cannot activate bundled Charvi model part." }
            }
        }
        MithiTinyPhonemizer.installBundledDictionaries(context)
        check(isInstalled(context)) { "Bundled Charvi pack verification failed." }
    }

    suspend fun install(context: Context, progress: (String) -> Unit = {}): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (!modelInstalled(context)) installModel(context,progress)
                MithiTinyPhonemizer.installDictionaries(context,progress)
                check(isInstalled(context)) { "Charvi pack verification failed after installation." }
                progress("Charvi Hindi-English voice installed and integrity-verified.")
            }
        }

    private fun installModel(context: Context, progress: (String) -> Unit) {
        val staging=File(context.filesDir,"$MODEL_ID.installing")
        val target=File(context.filesDir,MODEL_ID)
        val backup=File(context.filesDir,"$MODEL_ID.previous")
        staging.deleteRecursively()
        check(staging.mkdirs()||staging.isDirectory) { "Cannot create Charvi staging folder." }
        try {
            val total=parts.sumOf { it.size.toLong() }
            var completed=0L
            for(part in parts) {
                PinnedDownload.download(part.url,File(staging,part.name),part.size.toLong(),part.sha256) { received ->
                    val pct=((completed+received)*100L/total).coerceIn(0L,100L)
                    progress("Downloading Charvi model ${part.name} • $pct%")
                }
                completed+=part.size
            }
            val invalidPart = parts.firstOrNull { part ->
                !PinnedDownload.verify(File(staging, part.name), part.size.toLong(), part.sha256)
            }
            check(invalidPart == null) {
                "Charvi model integrity verification failed for ${invalidPart?.name}: expected ${invalidPart?.size} bytes, got ${invalidPart?.let { File(staging, it.name).length() }}."
            }
            backup.deleteRecursively()
            if(target.exists()) check(target.renameTo(backup)) { "Cannot preserve previous Charvi model." }
            if(!staging.renameTo(target)) {
                if(backup.exists()) backup.renameTo(target)
                error("Cannot activate downloaded Charvi model.")
            }
            backup.deleteRecursively()
        } catch(error:Throwable) {
            staging.deleteRecursively()
            throw error
        }
    }
}

internal object PinnedDownload {
    private val client=OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(25,TimeUnit.SECONDS).readTimeout(90,TimeUnit.SECONDS)
        .callTimeout(180,TimeUnit.SECONDS).build()

    internal fun isAllowedDownloadUrl(url: HttpUrl): Boolean {
        val host = url.host.lowercase(Locale.ROOT)
        val allowedHost = host == "huggingface.co" ||
            host == "raw.githubusercontent.com" ||
            host.endsWith(".huggingface.co") ||
            host.endsWith(".hf.co")
        return url.scheme == "https" && url.port == 443 &&
            url.username.isEmpty() && url.password.isEmpty() && allowedHost
    }

    fun verify(file:File,expectedSize:Long,expectedHash:String,gitBlobSha1:Boolean=false):Boolean {
        if(!file.isFile||file.length()!=expectedSize) return false
        return runCatching {
            val digest=MessageDigest.getInstance(if(gitBlobSha1)"SHA-1" else "SHA-256")
            if(gitBlobSha1) digest.update("blob $expectedSize\u0000".toByteArray(Charsets.UTF_8))
            file.inputStream().buffered().use { input ->
                val buffer=ByteArray(64*1024)
                while(true) { val n=input.read(buffer); if(n<0) break; digest.update(buffer,0,n) }
            }
            digest.digest().hex().equals(expectedHash,true)
        }.getOrDefault(false)
    }

    fun download(
        url:String,destination:File,expectedSize:Long,expectedHash:String,
        gitBlobSha1:Boolean=false,progress:(Long)->Unit={}
    ) {
        var currentUrl = url.toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Invalid model download URL.")
        require(isAllowedDownloadUrl(currentUrl)) { "Unapproved model download URL." }
        if(verify(destination,expectedSize,expectedHash,gitBlobSha1)) return
        destination.parentFile?.let { check(it.mkdirs()||it.isDirectory) }
        val temp=File(destination.parentFile,destination.name+".part")
        temp.delete()
        try {
            var redirects = 0
            while (true) {
                val request=Request.Builder().url(currentUrl)
                    .header("User-Agent","ShraddhaAI-Free-Local-Voice").build()
                client.newCall(request).execute().use { response ->
                    if (response.code in 300..399) {
                        check(redirects < 5) { "Too many model download redirects." }
                        val location = response.header("Location")
                            ?: error("Model download redirect has no Location.")
                        val nextUrl = currentUrl.resolve(location)
                            ?: error("Invalid model download redirect URL.")
                        check(isAllowedDownloadUrl(nextUrl)) {
                            "Model download redirected to an unapproved URL."
                        }
                        currentUrl = nextUrl
                        redirects++
                    } else {
                        check(response.isSuccessful) { "Download returned HTTP ${response.code}." }
                        val body=response.body?:error("Download response is empty.")
                        val digest=MessageDigest.getInstance(if(gitBlobSha1)"SHA-1" else "SHA-256")
                        if(gitBlobSha1) digest.update("blob $expectedSize\u0000".toByteArray(Charsets.UTF_8))
                        var total=0L
                        body.byteStream().use { input ->
                            temp.outputStream().buffered().use { output ->
                                val buffer=ByteArray(64*1024)
                                while(true) {
                                    val n=input.read(buffer); if(n<0) break
                                    total+=n
                                    check(total<=expectedSize) { "Downloaded file exceeds pinned size." }
                                    digest.update(buffer,0,n); output.write(buffer,0,n); progress(total)
                                }
                            }
                        }
                        check(total==expectedSize) { "Downloaded file size mismatch: expected $expectedSize, received $total." }
                        check(digest.digest().hex().equals(expectedHash,true)) { "Downloaded file integrity check failed." }
                        if (destination.exists()) {
                            check(destination.delete()) { "Cannot replace invalid pinned asset: ${destination.name}." }
                        }
                        check(temp.renameTo(destination)) {
                            "Cannot activate verified pinned asset: ${destination.name}."
                        }
                        return
                    }
                }
            }
        } catch(error:Throwable) {
            temp.delete(); throw error
        }
    }

    private fun ByteArray.hex():String = joinToString("") { "%02x".format(Locale.ROOT,it.toInt() and 0xff) }
}
