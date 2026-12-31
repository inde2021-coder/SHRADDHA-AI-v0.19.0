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

val bundledMarathiAsr = tasks.register("prepareBundledMarathiAsr") {
    val cache = layout.buildDirectory.dir("verified-mr-asr")
    outputs.dir(cache)
    doLast {
        val dir = cache.get().asFile
        dir.mkdirs()
        val base = "https://github.com/saeedtechshop/transly-speech-packs/releases/download/indic-v1"
        mapOf(
            "model.int8.onnx" to ("indicconformer-mr-int8-matmul.onnx" to "2f175ac95ba94df5e70fb24a59619c4f0c892f62ac6dca353268f3d596a89289"),
            "tokens.txt" to ("indicconformer-mr-tokens.txt" to "1fa2b1c57360011169a4c47d987b41662ab1187c11fcbfa2af2bd827560b2f65")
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
                    check(digest(temp) == spec.second) { "Marathi ASR checksum mismatch: $name" }
                    check(temp.renameTo(target)) { "Could not publish verified Marathi ASR: $name" }
                } finally { temp.delete() }
            }
        }
    }
}
prepareMainAssets.configure {
    dependsOn(bundledMarathiAsr)
    from(layout.buildDirectory.dir("verified-mr-asr")) { into("bundled-mr-asr") }
}
val bundledSanskritAsr = tasks.register("prepareBundledSanskritAsr") {
    val cache = layout.buildDirectory.dir("verified-sa-asr")
    outputs.dir(cache)
    doLast {
        val dir = cache.get().asFile
        dir.mkdirs()
        val base = "https://huggingface.co/parismitaglobalsolutions/indicconformer-sherpa-onnx/resolve/46e904e48b5fc622eaf99588f827744cc0ba8d76"
        mapOf(
            "model.int8.onnx" to ("sa/model.int8.onnx" to "08a878cdc31ef93c2a05545dbd0c44c5a95b3884d0754104beed984262a5b981"),
            "tokens.txt" to ("https://huggingface.co/parismitaglobalsolutions/indicconformer-sherpa-onnx/resolve/1a1e39e88931f4d6f19642085dcad5c47353d965/tokens.txt" to "ee60967630213f31951817ac8b402b92ec18cce80718a24a49b388e56672dfb2")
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
                    check(digest(temp) == spec.second) { "Sanskrit ASR checksum mismatch: $name" }
                    check(temp.renameTo(target)) { "Could not publish verified Sanskrit ASR: $name" }
                } finally { temp.delete() }
            }
        }
    }
}
prepareMainAssets.configure {
    dependsOn(bundledSanskritAsr)
    from(layout.buildDirectory.dir("verified-sa-asr")) { into("bundled-sa-asr") }
}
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
