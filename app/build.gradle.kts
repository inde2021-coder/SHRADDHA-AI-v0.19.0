import java.util.Properties
import java.io.File
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipFile
import org.gradle.api.tasks.Sync

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val firebaseLocalProperties = Properties().apply {
    val configFile = rootProject.file("local.properties")
    if (configFile.exists()) configFile.inputStream().use { load(it) }
}
fun firebaseConfigValue(name: String): String =
    (System.getenv(name) ?: firebaseLocalProperties.getProperty(name) ?: "")
        .replace("\\", "\\\\").replace("\"", "\\\"")

val releaseKeystorePath = System.getenv("ANDROID_KEYSTORE_PATH")
val releaseStorePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
val releaseKeyAlias = System.getenv("ANDROID_KEY_ALIAS")
val releaseKeyPassword = System.getenv("ANDROID_KEY_PASSWORD")
val hasReleaseSigning = listOf(releaseKeystorePath, releaseStorePassword, releaseKeyAlias, releaseKeyPassword)
    .all { !it.isNullOrBlank() }

android {
    namespace = "in.shraddha.ai"
    compileSdk = 35
    defaultConfig {
        applicationId = "in.shraddha.ai"
        minSdk = 26
        targetSdk = 35
        testInstrumentationRunner = "in.shraddha.ai.test.SandboxOnlyAndroidJUnitRunner"
        versionCode = 22
        versionName = "0.19.2"
        buildConfigField("String", "FIREBASE_API_KEY", "\"${firebaseConfigValue("FIREBASE_API_KEY").ifBlank { "AIzaSyA84S0TYemtRmhz81XmepCCsxkALjFM-rw" }}\"")
        // Public trust configuration only; private release keys remain outside the repository.
        buildConfigField("String", "RELEASE_ROOT_KEY_ID", "\"${firebaseConfigValue("SHRADDHA_RELEASE_ROOT_KEY_ID")}\"")
        buildConfigField("String", "RELEASE_ROOT_PUBLIC_KEY_B64", "\"${firebaseConfigValue("SHRADDHA_RELEASE_ROOT_PUBLIC_KEY_B64")}\"")
        buildConfigField("String", "RELEASE_SIGNING_KEY_ID", "\"${firebaseConfigValue("SHRADDHA_RELEASE_SIGNING_KEY_ID")}\"")
        buildConfigField("String", "RELEASE_SIGNING_PUBLIC_KEY_B64", "\"${firebaseConfigValue("SHRADDHA_RELEASE_SIGNING_PUBLIC_KEY_B64")}\"")
        buildConfigField("String", "RELEASE_SIGNING_KEY_ROTATION_SIGNATURE_B64", "\"${firebaseConfigValue("SHRADDHA_RELEASE_SIGNING_KEY_ROTATION_SIGNATURE_B64")}\"")
        buildConfigField("String", "RELEASE_MANIFEST_URL", "\"${firebaseConfigValue("SHRADDHA_RELEASE_MANIFEST_URL")}\"")
        buildConfigField("String", "FIREBASE_APP_ID", "\"${firebaseConfigValue("FIREBASE_APP_ID").ifBlank { "1:478972450737:android:84ee734a71e245cb3ccf90" }}\"")
        buildConfigField("String", "FIREBASE_PROJECT_ID", "\"${firebaseConfigValue("FIREBASE_PROJECT_ID").ifBlank { "shraddha-ai-1d3bf" }}\"")
        buildConfigField("String", "FIREBASE_SENDER_ID", "\"${firebaseConfigValue("FIREBASE_SENDER_ID").ifBlank { "478972450737" }}\"")
        buildConfigField("String", "FIREBASE_STORAGE_BUCKET", "\"${firebaseConfigValue("FIREBASE_STORAGE_BUCKET").ifBlank { "shraddha-ai-1d3bf.firebasestorage.app" }}\"")
        buildConfigField("String", "FIREBASE_DATABASE_URL", "\"${firebaseConfigValue("FIREBASE_DATABASE_URL").ifBlank { "https://shraddha-ai-1d3bf-default-rtdb.firebaseio.com" }}\"")
        // Optional device-specific APK: pass -PshraddhaAbi=arm64-v8a for modern Android phones.
        val requestedAbis = providers.gradleProperty("shraddhaAbi").orNull
            ?.split(",")?.map { it.trim() }?.filter { it.isNotBlank() }.orEmpty()
        if (requestedAbis.isNotEmpty()) ndk { abiFilters += requestedAbis }
    }
    // Keep APK packaging deterministic. Play App Bundles generate device-specific
    // ABI/configuration splits automatically; a manual ABI split here duplicates
    // resource outputs in buildReleasePreBundle on the current AGP toolchain.
    
    // Compress native shared libraries in sideload APKs to reduce download size.
    // Android extracts these libraries at install time; AAB delivery remains device-targeted.
    packaging {
        jniLibs {
            useLegacyPackaging = true
            // Sherpa-ONNX and ONNX Runtime both publish this native library.
            // Keep one copy in the APK; runtime smoke tests validate the selected ABI.
            pickFirsts += "**/libonnxruntime.so"
        }
    }

    // Release signing is configured only when CI signing secrets are present.
    signingConfigs {
        create("release") {
            if (hasReleaseSigning) {
                storeFile = File(requireNotNull(releaseKeystorePath))
                // Match the actual JKS/PKCS12 container detected by the release workflow.
                storeType = System.getenv("ANDROID_KEYSTORE_TYPE")?.takeIf { it.isNotBlank() }
                storePassword = requireNotNull(releaseStorePassword)
                keyAlias = requireNotNull(releaseKeyAlias)
                keyPassword = requireNotNull(releaseKeyPassword)
            }
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    // Exclude stale models generated by older builds on existing developer machines.

    buildFeatures { buildConfig = true; compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// Build a filtered, deterministic asset source directory. AGP 9 removed the
// PatternFilterable exclude DSL from AndroidSourceDirectorySet, so filtering is
// performed by Gradle Sync while preserving the original APK-relative paths.
val filteredMainAssets = layout.buildDirectory.dir("generated/filteredMainAssets")
val prepareMainAssets = tasks.register<Sync>("prepareMainAssets") {
    from("src/main/assets") {
        exclude("biometric-models/*.onnx", "biometric-models/*.part")
    }
    from("../docs/curriculum")
    into(filteredMainAssets)
}

/**
 * Download the exact, license-noticed Charvi model and English G2P dictionaries
 * at build time, verify their pinned digests, and package them as APK assets.
 * Runtime installation copies these assets to app-private storage; speech never
 * needs a network connection to acquire the voice pack.
 */
val bundledCharviAssets = tasks.register("bundledCharviAssets") {
    val out = layout.buildDirectory.dir("verified-charvi-assets")
    outputs.dir(out)
    doLast {
        val root = out.get().asFile
        val model = File(root, "mithi_tiny")
        val g2p = File(model, "g2p")
        check(g2p.mkdirs() || g2p.isDirectory)
        data class Asset(val path: String, val url: String, val size: Long, val hash: String, val gitBlob: Boolean = false)
        val revision = "7015ece3e202cac76dfb12e1c73bf8225570666a"
        val modelAssets = listOf(
            Asset("config.json","https://huggingface.co/Oomni/mithi-tiny/resolve/$revision/config.json",3775,"289b6b49595d7620f3666b2b827fd627997ac4c0349cd32c6c2741bafee40b38"),
            Asset("decoder.onnx.gz","https://huggingface.co/Oomni/mithi-tiny/resolve/$revision/onnx/decoder.onnx.gz",6915215,"79c4778baf7ba5fe7eb6e866302b7bd8ee40293e64d2816fa10ff107b3ae8d12"),
            Asset("depth.bin.gz","https://huggingface.co/Oomni/mithi-tiny/resolve/$revision/onnx/depth.bin.gz",615166,"1b0ed26b1077b841014246949f5aeae2b26cb72facf6a67f563585ca4e64b84b"),
            Asset("depth.json","https://huggingface.co/Oomni/mithi-tiny/resolve/$revision/onnx/depth.json",8596,"b3bdd65a8544a6abb143df1013857df71dcaa89c0767620c591dbd8c6d22f337"),
            Asset("mithi.json","https://huggingface.co/Oomni/mithi-tiny/resolve/$revision/onnx/mithi.json",5118,"7d488d209a04528f19cd3e3d1dc410dcee12b87e8b9f37195415213c55836a59"),
            Asset("reader.onnx.gz","https://huggingface.co/Oomni/mithi-tiny/resolve/$revision/onnx/reader.onnx.gz",934318,"bc7ecf52d343fb3a1fcc484c0124fd8de9cc4d49e44becf3c8d54c5b61680a17"),
            Asset("voices.json","https://huggingface.co/Oomni/mithi-tiny/resolve/$revision/onnx/voices.json",5373,"5c7e1b11c6df8a28ef07040177d9213c16a2a46e2e5f4783c2175e54e7fc7090"),
            Asset("word_encoder.onnx.gz","https://huggingface.co/Oomni/mithi-tiny/resolve/$revision/onnx/word_encoder.onnx.gz",494120,"04ef0bb28cf4b7167e6df0d52285636ce296df4934de245b86c69bf3beb7cd64"),
            Asset("writer_kv.onnx.gz","https://huggingface.co/Oomni/mithi-tiny/resolve/$revision/onnx/writer_kv.onnx.gz",1168452,"df96fd864b7fb721538f5caf4d01c783e6d8e67e0ac2f120b0fc4af496b86229"),
            Asset("writer_mem.onnx.gz","https://huggingface.co/Oomni/mithi-tiny/resolve/$revision/onnx/writer_mem.onnx.gz",147445,"2e69eb098a6de135f2351459189183961f55d9b2e7fc6994a32972561bfc9767")
        )
        val dictionaries = listOf(
            Asset("us_gold.json","https://raw.githubusercontent.com/siva-sub/NekoSpeak/758a327e60f99e5849eeaf5910432c73e964a1fc/app/src/main/assets/misaki/data/us_gold.json",3000469,"8ef4bdc43cf8e29a8d259e674f3c3d60e1b0376b",true),
            Asset("us_silver.json","https://raw.githubusercontent.com/siva-sub/NekoSpeak/758a327e60f99e5849eeaf5910432c73e964a1fc/app/src/main/assets/misaki/data/us_silver.json",3099517,"121ba0c4a4ed40d284a58f9fd1fcaa2003613df0",true)
        )
        fun digest(file: File, size: Long, gitBlob: Boolean): String {
            val md = MessageDigest.getInstance(if (gitBlob) "SHA-1" else "SHA-256")
            if (gitBlob) md.update("blob $size\\u0000".toByteArray(Charsets.UTF_8))
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(65536)
                while (true) { val n = input.read(buffer); if (n < 0) break; md.update(buffer, 0, n) }
            }
            return md.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        }
        (modelAssets + dictionaries).forEach { asset ->
            val target = if (asset in dictionaries) File(g2p, asset.path) else File(model, asset.path)
            if (!target.isFile || target.length() != asset.size || digest(target, asset.size, asset.gitBlob) != asset.hash) {
                target.parentFile.mkdirs()
                val temp = File(target.parentFile, target.name + ".part")
                try {
                    URL(asset.url).openConnection().apply { connectTimeout = 30000; readTimeout = 180000 }
                        .getInputStream().use { input -> temp.outputStream().use { output -> input.copyTo(output) } }
                    check(temp.length() == asset.size && digest(temp, asset.size, asset.gitBlob) == asset.hash) {
                        "Charvi asset verification failed: ${asset.path}"
                    }
                    if (target.exists()) check(target.delete())
                    check(temp.renameTo(target))
                } finally { temp.delete() }
            }
        }
    }
}

/*
 * Charvi's model and English G2P dictionaries are bundled in the APK so the
 * first offline speech request never needs a network download. Every artifact
 * is pinned to an immutable upstream revision and verified before packaging.
 */
val bundledCharviAssets = tasks.register("bundledCharviAssets") {
    val out = layout.buildDirectory.dir("verified-charvi-assets")
    outputs.dir(out)
    doLast {
        val root = out.get().asFile
        fun sha256(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(65536)
                while (true) { val n = input.read(buffer); if (n < 0) break; md.update(buffer, 0, n) }
            }
            return md.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        }
        fun gitBlobSha1(file: File): String {
            val md = MessageDigest.getInstance("SHA-1")
            md.update("blob ${file.length()}\u0000".toByteArray(Charsets.UTF_8))
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(65536)
                while (true) { val n = input.read(buffer); if (n < 0) break; md.update(buffer, 0, n) }
            }
            return md.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        }
        fun fetch(path: String, url: String, expectedSize: Long, expectedHash: String, gitBlob: Boolean = false) {
            val target = File(root, path)
            val valid = target.isFile && target.length() == expectedSize &&
                (if (gitBlob) gitBlobSha1(target) else sha256(target)) == expectedHash
            if (valid) return
            target.parentFile.mkdirs()
            val temp = File(target.parentFile, target.name + ".part")
            try {
                URL(url).openConnection().apply { connectTimeout = 30000; readTimeout = 180000 }
                    .getInputStream().use { input -> temp.outputStream().use { output -> input.copyTo(output) } }
                check(temp.length() == expectedSize) { "Charvi asset size mismatch: $path" }
                check((if (gitBlob) gitBlobSha1(temp) else sha256(temp)) == expectedHash) {
                    "Charvi asset checksum mismatch: $path"
                }
                java.nio.file.Files.move(temp.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            } finally { temp.delete() }
        }
        val modelRev = "7015ece3e202cac76dfb12e1c73bf8225570666a"
        val modelBase = "https://huggingface.co/Oomni/mithi-tiny/resolve/$modelRev"
        val model = listOf(
            Triple("config.json", 3775L, "289b6b49595d7620f3666b2b827fd627997ac4c0349cd32c6c2741bafee40b38"),
            Triple("decoder.onnx.gz", 6915215L, "79c4778baf7ba5fe7eb6e866302b7bd8ee40293e64d2816fa10ff107b3ae8d12"),
            Triple("depth.bin.gz", 615166L, "1b0ed26b1077b841014246949f5aeae2b26cb72facf6a67f563585ca4e64b84b"),
            Triple("depth.json", 8596L, "b3bdd65a8544a6abb143df1013857df71dcaa89c0767620c591dbd8c6d22f337"),
            Triple("mithi.json", 5118L, "7d488d209a04528f19cd3e3d1dc410dcee12b87e8b9f37195415213c55836a59"),
            Triple("reader.onnx.gz", 934318L, "bc7ecf52d343fb3a1fcc484c0124fd8de9cc4d49e44becf3c8d54c5b61680a17"),
            Triple("voices.json", 5373L, "5c7e1b11c6df8a28ef07040177d9213c16a2a46e2e5f4783c2175e54e7fc7090"),
            Triple("word_encoder.onnx.gz", 494120L, "04ef0bb28cf4b7167e6df0d52285636ce296df4934de245b86c69bf3beb7cd64"),
            Triple("writer_kv.onnx.gz", 1168452L, "df96fd864b7fb721538f5caf4d01c783e6d8e67e0ac2f120b0fc4af496b86229"),
            Triple("writer_mem.onnx.gz", 147445L, "2e69eb098a6de135f2351459189183961f55d9b2e7fc6994a32972561bfc9767")
        )
        model.forEach { (name, size, hash) ->
            val relative = if (name == "config.json") name else "onnx/$name"
            fetch("mithi_tiny/$name", "$modelBase/$relative", size, hash)
        }
        val dictRev = "758a327e60f99e5849eeaf5910432c73e964a1fc"
        val dictBase = "https://raw.githubusercontent.com/siva-sub/NekoSpeak/$dictRev/app/src/main/assets/misaki/data"
        fetch("mithi_tiny/g2p/us_gold.json", "$dictBase/us_gold.json", 3000469L, "8ef4bdc43cf8e29a8d259e674f3c3d60e1b0376b", true)
        fetch("mithi_tiny/g2p/us_silver.json", "$dictBase/us_silver.json", 3099517L, "121ba0c4a4ed40d284a58f9fd1fcaa2003613df0", true)
    }
}
prepareMainAssets.configure {
    dependsOn(bundledCharviAssets)
    from(layout.buildDirectory.dir("verified-charvi-assets"))
}
android.sourceSets.getByName("main").assets.setSrcDirs(listOf(filteredMainAssets))

// Bundle only the pinned Hindi ASR assets; never publish an APK with a bad digest.
val bundledHindiAsr = tasks.register("prepareBundledHindiAsr") {
    val cache = layout.buildDirectory.dir("verified-hindi-asr")
    outputs.dir(cache)
    doLast {
        val dir = cache.get().asFile
        dir.mkdirs()
        val base = "https://huggingface.co/parismitaglobalsolutions/indicconformer-sherpa-onnx/resolve/1a1e39e88931f4d6f19642085dcad5c47353d965"
        mapOf(
            "model.int8.onnx" to ("hi/model.int8.onnx" to "915c71e04dd7e5378a4057fdebb252b3a587188e4e99db6d7ce0909ad5ad05fa"),
            "tokens.txt" to ("tokens.txt" to "ee60967630213f31951817ac8b402b92ec18cce80718a24a49b388e56672dfb2")
        ).forEach { (name, spec) ->
            val target = File(dir, name)
            fun digest(file: File): String {
                val md = MessageDigest.getInstance("SHA-256")
                file.inputStream().buffered().use { input ->
                    val buf = ByteArray(65536)
                    while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
                }
                return md.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
            }
            if (!target.isFile || digest(target) != spec.second) {
                val temp = File(dir, "$name.part")
                try {
                    URL("$base/${spec.first}").openConnection().apply { connectTimeout=30000; readTimeout=180000 }
                        .getInputStream().use { input -> temp.outputStream().use { input.copyTo(it) } }
                    check(digest(temp) == spec.second) { "Hindi ASR checksum mismatch: $name" }
                    check(temp.renameTo(target)) { "Could not publish verified Hindi ASR: $name" }
                } finally { temp.delete() }
            }
        }
    }
}
prepareMainAssets.configure {
    dependsOn(bundledHindiAsr)
    from(layout.buildDirectory.dir("verified-hindi-asr")) { into("bundled-hindi-asr") }
}


tasks.named("preBuild").configure { dependsOn(prepareMainAssets) }

// Sherpa-ONNX v2.0.1 is built against the upstream ONNX Runtime 1.28.2
// Android bundle. That exact bundle is published as a GitHub release ZIP,
// not as a Maven Central artifact, so verify and expose it as a local AAR.
val onnxRuntimeVersion = "1.28.2"
val onnxRuntimeAar = layout.buildDirectory.file("generated/onnxruntime/onnxruntime-android-$onnxRuntimeVersion.aar")
val onnxRuntimeSha256 = "01518867f78241138b6aa25925802e843a4fa9085af8d303d49e35bbb52aff4d"
val prepareOnnxRuntimeAar = tasks.register("prepareOnnxRuntimeAar") {
    outputs.file(onnxRuntimeAar)
    doLast {
        val target = onnxRuntimeAar.get().asFile
        target.parentFile.mkdirs()
        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }
        if (!target.isFile || sha256(target) != onnxRuntimeSha256) {
            val download = File(target.parentFile, "${target.name}.download")
            URL("https://github.com/csukuangfj/onnxruntime-libs/releases/download/v$onnxRuntimeVersion/onnxruntime-android-$onnxRuntimeVersion.zip")
                .openConnection()
                .apply {
                    connectTimeout = 30_000
                    readTimeout = 120_000
                }
                .getInputStream()
                .use { input -> download.outputStream().use { output -> input.copyTo(output) } }
            check(sha256(download) == onnxRuntimeSha256) {
                "ONNX Runtime $onnxRuntimeVersion download failed SHA-256 verification."
            }
            ZipFile(download).use { archive ->
                listOf(
                    "classes.jar",
                    "AndroidManifest.xml",
                    "jni/arm64-v8a/libonnxruntime.so",
                    "jni/arm64-v8a/libonnxruntime4j_jni.so",
                    "jni/armeabi-v7a/libonnxruntime.so",
                    "jni/armeabi-v7a/libonnxruntime4j_jni.so",
                    "jni/x86/libonnxruntime.so",
                    "jni/x86/libonnxruntime4j_jni.so",
                    "jni/x86_64/libonnxruntime.so",
                    "jni/x86_64/libonnxruntime4j_jni.so"
                ).forEach { entry ->
                    check(archive.getEntry(entry) != null) { "ONNX Runtime bundle is missing $entry." }
                }
            }
            check(download.renameTo(target)) { "Unable to prepare verified ONNX Runtime AAR." }
        }
    }
}

// sherpa-onnx Android AAR bundles the Kotlin API itself. Exclude its JVM jar
// across every configuration so no transitive path reintroduces duplicate classes.
// Verified English Parakeet archive bundled with the APK.
val bundledEnglishAsr = tasks.register("bundledEnglishAsr") {
    val out = layout.buildDirectory.file("verified-english-asr/parakeet.tar.bz2")
    outputs.file(out)
    doLast {
        val target = out.get().asFile
        val expected = "17f945007b52ccd8b7200ffc7c5652e9e8e961dfdf479cefcabd06cf5703630b"
        fun digest(file: java.io.File): String {
            val md = java.security.MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(131072)
                while (true) { val n = input.read(buffer); if (n < 0) break; md.update(buffer, 0, n) }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
        if (!target.isFile || digest(target) != expected) {
            target.parentFile.mkdirs()
            val tmp = java.io.File(target.parentFile, target.name + ".part")
            try {
                java.net.URL("https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-parakeet_tdt_ctc_110m-en-36000-int8.tar.bz2").openConnection().apply {
                    connectTimeout = 30000; readTimeout = 120000
                }.getInputStream().use { input -> tmp.outputStream().use { output -> input.copyTo(output) } }
                check(digest(tmp) == expected) { "English ASR archive checksum mismatch" }
                java.nio.file.Files.move(tmp.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            } finally { tmp.delete() }
        }
    }
}
prepareMainAssets.configure {
    dependsOn(bundledEnglishAsr)
    from(layout.buildDirectory.dir("verified-english-asr")) { into("bundled-en-asr") }
}

prepareMainAssets.configure {
    dependsOn(bundledCharviAssets)
    from(layout.buildDirectory.dir("verified-charvi-assets"))
}

configurations.configureEach {
    exclude(group = "com.github.k2-fsa.sherpa-onnx", module = "sherpa-onnx-jvm")
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("io.coil-kt:coil-gif:2.7.0")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    // Google Identity Services authorization for user-consented YouTube upload scope.
    implementation("com.google.android.gms:play-services-auth:22.0.0")
    // Google Home Mobile SDK: native Matter QR/manual-code commissioning.
    implementation("com.google.android.gms:play-services-home:16.0.0")
    // Official Android Matter commissioning flow.
    implementation("androidx.biometric:biometric:1.1.0")
    // Camera and on-device face analysis used by the consent-gated People Memory capture flow.
    val cameraXVersion = "1.4.1"
    implementation("com.google.guava:guava:33.3.1-android")
    implementation("androidx.camera:camera-core:$cameraXVersion")
    implementation("androidx.camera:camera-camera2:$cameraXVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraXVersion")
    implementation("androidx.camera:camera-view:$cameraXVersion")
    // ARCore world tracking and optional depth mapping (supported devices only).
    implementation("com.google.ar:core:1.49.0")
    // TLS MQTT client for explicitly configured local smart-home brokers.
    implementation("org.eclipse.paho:org.eclipse.paho.client.mqttv3:1.2.5")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("com.google.mlkit:face-detection:16.1.7")
    implementation("com.google.android.gms:play-services-tasks:18.2.0")
    // Prefixed WebRTC API avoids collisions with other bundled org.webrtc namespaces.
    implementation("io.github.webrtc-sdk:android-prefixed:150.7871.10")
    // Java API and native runtime for consent-gated local biometric ONNX models.
    // Sherpa-ONNX v2.0.1 is built against ONNX Runtime 1.28.2; keep the Java JNI bridge aligned with that bundled native ABI.
    implementation(files(onnxRuntimeAar).builtBy(prepareOnnxRuntimeAar))
    // Runtime only; selected models are downloaded on demand and SHA-256 verified.
    // Native Android/JNI runtime for verified app-private IndicConformer models.
    implementation("com.github.k2-fsa:sherpa-onnx:v2.0.1") {
        // The Android AAR already contains the JNI-backed Kotlin API; avoid its duplicate JVM jar.
        exclude(group = "com.github.k2-fsa.sherpa-onnx", module = "sherpa-onnx-jvm")
    }
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.0")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // BZip2 + TAR extraction for the pinned, integrity-checked Hindi offline voice pack.
    implementation("org.apache.commons:commons-compress:1.27.1")
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.mlkit:text-recognition-devanagari:16.0.1")
    implementation("com.google.mlkit:object-detection:17.0.2")
    implementation("com.google.mlkit:translate:17.0.3")
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.19.1")
    implementation(platform("com.google.firebase:firebase-bom:33.7.0"))
    implementation("com.google.firebase:firebase-auth")
    implementation("com.google.firebase:firebase-firestore")
    implementation("com.google.firebase:firebase-database")
    implementation("com.google.firebase:firebase-storage")
    implementation("com.google.firebase:firebase-messaging")
    implementation("com.google.firebase:firebase-appcheck-playintegrity")
    debugImplementation("com.google.firebase:firebase-appcheck-debug")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.9.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation(platform("androidx.compose:compose-bom:2024.10.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation(platform("androidx.compose:compose-bom:2024.10.01"))
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
