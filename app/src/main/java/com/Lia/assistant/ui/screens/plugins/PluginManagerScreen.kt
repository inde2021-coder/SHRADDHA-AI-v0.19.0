package com.Lia.assistant.ui.screens.plugins

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.Lia.assistant.ui.components.NovaButton
import com.Lia.assistant.ui.components.NovaButtonType
import com.Lia.assistant.ui.components.NovaGlassCard
import com.Lia.assistant.ui.components.NovaTopBar
import com.Lia.assistant.ui.theme.LocalNovaColors
import com.Lia.assistant.ui.theme.nightSky
import `in`.shraddha.ai.plugins.DeclarativePluginRuntime
import `in`.shraddha.ai.plugins.PluginActionPolicy
import `in`.shraddha.ai.plugins.PluginGatewayClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

private data class OfficialLibrary(
    val name: String,
    val category: String,
    val platforms: String,
    val purpose: String,
    val installNote: String,
    val officialUrl: String,
    val versionInfo: String = "Publisher's current release page; SHRADDHA AI does not pin or silently update this dependency.",
    val sizeInfo: String = "Varies by OS, ABI, optional model and selected package; check the official asset before download.",
    val licenseInfo: String = "Review the exact upstream release LICENSE and any separate model/voice-data license.",
    val permissionsInfo: String = "No permission is granted by opening/downloading this page; review the runtime permissions required by the selected integration.",
    val integrityInfo: String = "Verify the publisher's SHA-256 checksum or signature when provided; no third-party binary is auto-executed.",
    val installState: String = "Not downloaded or installed by SHRADDHA AI; user-managed."
) {
    val id: String get() = name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
}


private data class BuiltInAgent(
    val name: String,
    val category: String,
    val purpose: String,
    val route: String
)

private val builtInAgents = listOf(
    BuiltInAgent("Shraddha Assistant", "Core AI", "Gemini और configured backend providers के साथ बातचीत और सामान्य काम।", "chat"),
    BuiltInAgent("Voice Agent", "Voice & Language", "Live Hindi voice conversation, offline speech recognition और installed voice packs।", "voice"),
    BuiltInAgent("Expert Studio", "Research & Experts", "विषय-विशेषज्ञ सहायता, तकनीकी विश्लेषण और multi-agent reasoning।", "expert_studio"),
    BuiltInAgent("Project Planner", "Planning & Automation", "बड़े कामों की योजना, चरण, प्रगति और project workspace।", "project_lab"),
    BuiltInAgent("Device Operator", "Device & PC", "अनुमति और पुष्टि के साथ फोन तथा paired PC workflows।", "device_center"),
    BuiltInAgent("Visual Agent", "Vision", "कैमरा/चित्र से सवाल, OCR और visual understanding।", "visual_lens"),
    BuiltInAgent("Agent Council", "Multi-agent", "कई विशेषज्ञ एजेंटों से अलग-अलग विश्लेषण और समेकित उत्तर।", "agent_council"),
    BuiltInAgent("Website & App Builder", "Creation", "वेबसाइट, ऐप और project generation workspace।", "forge")
)

private val officialLibraries = listOf(
    OfficialLibrary("Google ML Kit Text Recognition", "OCR / screen text", "Android",
        "On-device text recognition for reading documents, screenshots and visible text.",
        "Add the official Android Gradle dependency; some language packs may download separately.",
        "https://developers.google.com/ml-kit/vision/text-recognition/v2/android"),
    OfficialLibrary("OpenCV", "Computer vision", "Android / Windows / Linux",
        "Image processing, camera frames, object and visual matching foundations.",
        "Use the official Android SDK or platform package; native binaries must match the target ABI.",
        "https://opencv.org/releases/"),
    OfficialLibrary("Vosk", "Offline speech recognition", "Android / Desktop",
        "Offline speech-to-text; Hindi and multilingual model availability depends on model choice.",
        "Install the platform integration and separately select a compatible speech model.",
        "https://alphacephei.com/vosk/models"),
    OfficialLibrary("Vosk Android Integration", "Offline speech recognition", "Android",
        "Reference Android integration for the Vosk offline speech engine.",
        "Use as an integration reference; download a matching speech model separately.",
        "https://github.com/alphacep/vosk-android-demo"),
    OfficialLibrary("ONNX Runtime Mobile", "On-device model inference", "Android / iOS",
        "Run compatible ONNX machine-learning models on mobile devices.",
        "Choose Android AAR and model formats for the device ABI and memory limits.",
        "https://onnxruntime.ai/docs/get-started/with-mobile.html"),
    OfficialLibrary("Piper TTS", "Offline text-to-speech", "Windows / Linux / macOS",
        "Local neural speech synthesis with separately downloaded voice models.",
        "Check the current license and voice-model license before bundling or redistribution.",
        "https://github.com/OHF-Voice/piper1-gpl/releases"),
    OfficialLibrary("llama.cpp", "Local AI model runtime", "Android / Windows / Linux / macOS",
        "Run compatible quantized language models locally; model files are separate and can be large.",
        "Choose a build for the exact CPU/GPU/ABI and download a compatible model only when requested.",
        "https://github.com/ggml-org/llama.cpp/releases"),
    OfficialLibrary("whisper.cpp", "Speech-to-text", "Android / Windows / Linux / macOS",
        "Local speech transcription using Whisper-compatible model files.",
        "Native build and model weights are separate; check memory and device compatibility first.",
        "https://github.com/ggml-org/whisper.cpp/releases"),
    OfficialLibrary("Tesseract OCR", "Desktop OCR", "Windows / Linux / macOS",
        "Read text from images and desktop screenshots; language data is installed separately.",
        "Install from the official release/source page and add required language data.",
        "https://github.com/tesseract-ocr/tesseract/releases"),
    OfficialLibrary("PyAutoGUI", "Desktop UI control", "Windows / Linux / macOS",
        "Mouse, keyboard, screenshot and desktop input automation for the PC companion.",
        "Python package; install inside the companion's managed environment, not system Python.",
        "https://pypi.org/project/PyAutoGUI/"),
    OfficialLibrary("pywinauto", "Windows app control", "Windows",
        "Windows UI Automation controls, window targeting and accessible control inspection.",
        "Python package; Windows-only capabilities depend on the target app's UI Automation support.",
        "https://pypi.org/project/pywinauto/"),
    OfficialLibrary("Playwright", "Browser automation", "Windows / Linux / macOS",
        "Browser automation and verification for Chromium, Firefox and WebKit.",
        "Install through the official Node.js package instructions and download matching browser binaries.",
        "https://playwright.dev/docs/intro"),
    OfficialLibrary("Appium", "Mobile app automation", "Android / iOS / Desktop",
        "Cross-platform app automation through WebDriver-compatible drivers; useful for device and app test automation.",
        "Install the Appium server and only the platform driver you need; device permissions and driver setup remain user-controlled.",
        "https://github.com/appium/appium/releases"),
    OfficialLibrary("Android SDK Platform-Tools (ADB)", "Android device bridge", "Windows / Linux / macOS",
        "Official adb and fastboot tools for authorized Android debugging and device communication.",
        "Download the platform-tools archive for your computer; USB debugging and device authorization must be enabled by the device owner.",
        "https://developer.android.com/tools/releases/platform-tools"),
    OfficialLibrary("scrcpy", "Android screen control", "Windows / Linux / macOS",
        "Mirror and control an Android device from a computer over an authorized USB or network connection.",
        "Use the official release for your desktop OS; Android USB debugging and local device authorization are required.",
        "https://github.com/Genymobile/scrcpy/releases"),
    OfficialLibrary("AndroidX WorkManager", "Background task lifecycle", "Android",
        "Persistent, constraint-aware background work with retries and lifecycle integration.",
        "Add the official AndroidX dependency through Gradle; use foreground execution only when Android policy requires it.",
        "https://developer.android.com/topic/libraries/architecture/workmanager"),
    OfficialLibrary("AndroidX Room", "Local structured storage", "Android",
        "Type-safe SQLite persistence for task journals, app profiles and local workflow metadata.",
        "Add the official Room runtime/compiler dependencies through Gradle and keep sensitive data encrypted.",
        "https://developer.android.com/training/data-storage/room"),
    OfficialLibrary("MediaPipe Tasks", "On-device vision and perception", "Android / Desktop",
        "On-device vision tasks such as object detection and image classification without requiring cloud processing.",
        "Choose the task package and compatible model bundle for the device; model downloads remain separate and user-triggered.",
        "https://ai.google.dev/edge/mediapipe/solutions/guide"),
    OfficialLibrary("pywin32", "Windows system APIs", "Windows",
        "Python bindings for Win32 APIs, COM and Windows system integration used by desktop companion features.",
        "Install the wheel matching the supported Python version and architecture in the companion's managed environment.",
        "https://pypi.org/project/pywin32/"),
    OfficialLibrary("psutil", "System health and process metrics", "Windows / Linux / macOS",
        "Cross-platform CPU, memory, disk, battery and process telemetry for bounded device-health reporting.",
        "Install from the official Python package page; platform metrics vary by OS and available permissions.",
        "https://pypi.org/project/psutil/"),
    OfficialLibrary("comtypes", "Windows COM automation", "Windows",
        "Python COM client support for Windows accessibility and system integrations.",
        "Install in the companion environment; use only the COM interfaces required by the selected feature.",
        "https://pypi.org/project/comtypes/"),
    OfficialLibrary("pycaw", "Windows audio control", "Windows",
        "Python Core Audio bindings for per-device and per-session Windows audio management.",
        "Install with a compatible pywin32/comtypes stack; Windows audio endpoint support is required.",
        "https://pypi.org/project/pycaw/"),
    OfficialLibrary("screen-brightness-control", "Display brightness control", "Windows / Linux",
        "Brightness control for supported physical displays; support depends on monitor and platform interfaces.",
        "Install only when the target display exposes a supported brightness interface; virtual displays may not work.",
        "https://pypi.org/project/screen-brightness-control/"),
    OfficialLibrary("AndroidX UI Automator", "Android app control", "Android",
        "Official Android UI automation APIs for interacting with visible app windows and system UI in authorized test flows.",
        "Use the AndroidX test dependency in a dedicated instrumentation-test configuration; it does not grant unrestricted production control.",
        "https://developer.android.com/training/testing/other-components/ui-automator"),
    OfficialLibrary("AndroidX CameraX", "Camera and live vision", "Android",
        "Lifecycle-aware camera capture and image analysis for supported Android devices.",
        "Add the official CameraX artifacts through Gradle and request camera permission only when the user enables a camera feature.",
        "https://developer.android.com/training/camerax"),
    OfficialLibrary("TensorFlow Lite", "On-device AI inference", "Android / Desktop / Edge",
        "Run supported machine-learning models locally on devices with constrained memory and compute.",
        "Use the current official runtime and a compatible model; check hardware delegates and model licenses separately.",
        "https://ai.google.dev/edge/litert"),
    OfficialLibrary("AndroidX Navigation", "App workflow navigation", "Android",
        "Lifecycle-aware navigation components for structured multi-screen Android workflows.",
        "Add the official Navigation Compose or Fragment artifacts through Gradle, matching the app UI architecture.",
        "https://developer.android.com/guide/navigation"),
    OfficialLibrary("AndroidX Biometric", "Secure user approval", "Android",
        "System biometric prompt integration for user authentication and sensitive-action confirmation.",
        "Add the AndroidX Biometric dependency through Gradle; actual biometric availability is device- and user-dependent.",
        "https://developer.android.com/identity/sign-in/biometric-authentication"),
    OfficialLibrary("Ktor Client", "Network and API integration", "Android / Desktop",
        "Kotlin multiplatform HTTP client for controlled API requests and service integrations.",
        "Select an engine supported by the target platform; keep API credentials in secure storage and never in source code.",
        "https://ktor.io/docs/client-create-new-application.html"),
    OfficialLibrary("OkHttp", "Reliable HTTPS networking", "Android / JVM",
        "HTTP client foundation for TLS-protected service communication, connection pooling and bounded network calls.",
        "Use the official project documentation and a compatible release; enforce certificate validation and timeouts.",
        "https://square.github.io/okhttp/")
)

@Composable
fun PluginManagerScreen(navController: NavController) {
    val context = LocalContext.current
    val colors = LocalNovaColors.current
    val scope = rememberCoroutineScope()
    var libraryQuery by remember { mutableStateOf("") }
    var rawManifest by remember { mutableStateOf("") }
    var manifest by remember { mutableStateOf<JSONObject?>(null) }
    var plugin by remember { mutableStateOf<JSONObject?>(null) }
    var pendingIndex by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Import a signed JSON manifest. Unsigned or executable plugins are rejected.") }

    fun verify() {
        if (busy) return
        if (rawManifest.isBlank() || rawManifest.toByteArray(Charsets.UTF_8).size > 24 * 1024) {
            status = "Signed plugin manifest must be between 1 byte and 24 KiB."
            manifest = null
            plugin = null
            return
        }
        val parsed = runCatching { JSONObject(rawManifest) }.getOrElse {
            status = "Manifest JSON is invalid: ${it.message}"
            return
        }
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { PluginGatewayClient.verify(context, parsed) } }
            result.onSuccess { response ->
                runCatching { PluginActionPolicy.verifyManifest(response, parsed) }
                    .onSuccess { verifiedPlugin ->
                        manifest = parsed
                        plugin = verifiedPlugin
                        status = "Signature verified. Only the exact signed local actions can be approved; no plugin code is downloaded."
                    }
                    .onFailure { error ->
                        manifest = null
                        plugin = null
                        status = "Plugin verification response rejected: ${error.message ?: "manifest mismatch"}"
                    }
            }.onFailure {
                manifest = null
                plugin = null
                status = it.message ?: "Plugin verification failed."
            }
            busy = false
        }
    }

    fun execute(index: Int) {
        val signedManifest = manifest ?: return
        if (busy) return
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val expectedActions = signedManifest.optJSONArray("actions")
                        ?: error("Signed plugin action list is missing.")
                    val expectedAction = expectedActions.optJSONObject(index)
                        ?: error("The selected signed plugin action is unavailable.")
                    val signedCapabilities = signedManifest.optJSONArray("capabilities")
                        ?: error("Signed plugin capabilities are missing.")
                    val expectedCapabilities = (0 until signedCapabilities.length())
                        .map { signedCapabilities.getString(it) }.toSet()
                    val authorization = PluginGatewayClient.authorize(context, signedManifest, index)
                    val action = PluginActionPolicy.parse(
                        authorization,
                        expectedActionIndex = index,
                        expectedPluginId = signedManifest.optString("id"),
                        expectedVersion = signedManifest.optString("version"),
                        expectedAction = expectedAction,
                        expectedCapabilities = expectedCapabilities
                    )
                    DeclarativePluginRuntime.execute(context, action, userConfirmed = true).getOrThrow()
                }
            }
            status = result.fold({ it }, { "Action not executed: ${it.message ?: "unknown error"}" })
            busy = false
            pendingIndex = null
        }
    }

    val libraryDownloadStates = remember { mutableStateMapOf<String, String>() }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, context) {
        fun refreshDownloadStates() {
            scope.launch {
                val latestStates = withContext(Dispatchers.IO) {
                    officialLibraries.associate { library ->
                        library.id to OfficialLibraryDownloadActivity.libraryDownloadState(context, library.id)
                    }
                }
                libraryDownloadStates.putAll(latestStates)
            }
        }
        // Populate immediately when this screen is composed, even if the host is already resumed.
        refreshDownloadStates()
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshDownloadStates()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        Modifier.fillMaxSize().nightSky().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        NovaTopBar(title = "LIBRARY & PLUGIN CENTER", navigationIcon = {
            IconButton(onClick = { navController.popBackStack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = colors.textPrimary)
            }
        })
        NovaGlassCard {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("OFFICIAL LIBRARY DOWNLOADS", color = colors.accent)
                Text("Trusted official library pages अब इसी ऐप के अंदर खुलेंगे। Download शुरू करने से पहले हर file के लिए पुष्टि माँगी जाएगी। SHRADDHA AI किसी library को अपने-आप install या execute नहीं करेगी; arbitrary APK, JAR, DEX, scripts या native binaries execute नहीं होंगे.", color = colors.textSecondary)
                Text("${officialLibraries.size} curated official sources • Android और Desktop", color = colors.textSecondary)
            }
        }
        NovaButton(
            text = "OPEN DOWNLOAD HISTORY",
            onClick = {
                runCatching {
                    context.startActivity(
                        Intent(context, OfficialLibraryDownloadActivity::class.java)
                            .putExtra(OfficialLibraryDownloadActivity.EXTRA_SHOW_HISTORY, true)
                    )
                }.onFailure { status = "Download history नहीं खुली: ${it.message}" }
            },
            modifier = Modifier.fillMaxWidth(),
            type = NovaButtonType.SECONDARY
        )
        OutlinedTextField(
            value = libraryQuery,
            onValueChange = { libraryQuery = it.take(80) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Agent या library खोजें — voice, AI, camera, OCR, automation…") }
        )
        val query = libraryQuery.trim()
        val visibleAgents = builtInAgents.filter { agent ->
            query.isBlank() || listOf(agent.name, agent.category, agent.purpose).any {
                it.contains(query, ignoreCase = true)
            }
        }
        Text("AI AGENT LIBRARY • ${visibleAgents.size} / ${builtInAgents.size} modules", color = colors.accent)
        Text("ये built-in agents ऐप के अंदर उपलब्ध हैं। OPEN MODULE सीधे संबंधित सुविधा खोलेगा; external code चुपचाप install या execute नहीं होता।", color = colors.textSecondary)
        if (visibleAgents.isEmpty()) {
            NovaGlassCard { Text("इस खोज से कोई built-in agent नहीं मिला।", color = colors.textSecondary) }
        }
        visibleAgents.forEach { agent ->
            NovaGlassCard {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(agent.name, color = colors.textPrimary)
                    Text(agent.category, color = colors.accent)
                    Text(agent.purpose, color = colors.textSecondary)
                    NovaButton(
                        text = "OPEN MODULE",
                        onClick = { navController.navigate(agent.route) { launchSingleTop = true } },
                        modifier = Modifier.fillMaxWidth(),
                        type = NovaButtonType.PRIMARY
                    )
                }
            }
        }
        Text("OFFICIAL LIBRARY & MODEL DOWNLOADS", color = colors.accent)
        val downloadedLibraryCount = officialLibraries.count { library ->
            libraryDownloadStates[library.id]?.startsWith("Downloaded") == true
        }
        Text(
            "Download status: $downloadedLibraryCount / ${officialLibraries.size} catalog entries have a recorded download. Downloaded files are not automatically installed.",
            color = colors.textSecondary
        )
        val visibleLibraries = officialLibraries.filter { library ->
            query.isBlank() || listOf(
                library.name, library.category, library.platforms, library.purpose, library.installNote
            ).any { it.contains(query, ignoreCase = true) }
        }
        Text("${visibleLibraries.size} / ${officialLibraries.size} libraries दिखाई जा रही हैं", color = colors.textSecondary)
        if (visibleLibraries.isEmpty()) {
            NovaGlassCard { Text("इस नाम या काम की लाइब्रेरी नहीं मिली। दूसरा शब्द खोजें।", color = colors.textSecondary) }
        }
        visibleLibraries.forEach { library ->
            NovaGlassCard {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(library.name, color = colors.textPrimary)
                Text("${library.category} • ${library.platforms}", color = colors.accent)
                Text(library.purpose, color = colors.textSecondary)
                Text("Setup note: ${library.installNote}", color = colors.textSecondary)
                Text("Version: ${library.versionInfo}", color = colors.textSecondary)
                Text("Size / compatibility: ${library.sizeInfo}", color = colors.textSecondary)
                Text("License: ${library.licenseInfo}", color = colors.textSecondary)
                Text("Permissions: ${library.permissionsInfo}", color = colors.textSecondary)
                Text("Integrity: ${library.integrityInfo}", color = colors.textSecondary)
                Text("Install status: ${library.installState}", color = colors.textSecondary)
                Text("Download: ${libraryDownloadStates[library.id] ?: "Not downloaded in SHRADDHA AI"}", color = colors.textSecondary)
                NovaButton(
                    text = "OPEN OFFICIAL DOWNLOAD / INSTALL PAGE",
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(context, OfficialLibraryDownloadActivity::class.java)
                                    .putExtra(OfficialLibraryDownloadActivity.EXTRA_URL, library.officialUrl)
                                    .putExtra(OfficialLibraryDownloadActivity.EXTRA_TITLE, library.name)
                                    .putExtra(OfficialLibraryDownloadActivity.EXTRA_LIBRARY_ID, library.id)
                            )
                        }.onFailure { status = "Official page नहीं खुला: ${it.message}" }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    type = NovaButtonType.SECONDARY
                )
                NovaButton(
                    text = "COPY OFFICIAL LINK",
                    onClick = {
                        runCatching {
                            val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                                ?: error("Clipboard उपलब्ध नहीं है")
                            clipboard.setPrimaryClip(android.content.ClipData.newPlainText(library.name, library.officialUrl))
                            status = "${library.name} का official link clipboard में copy हो गया।"
                        }.onFailure { status = "Link copy नहीं हुआ: ${it.message}" }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    type = NovaButtonType.SECONDARY
                )
                }
            }
        }
        NovaGlassCard {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("SIGNED DECLARATIVE PLUGINS", color = colors.accent)
            Text("Only Ed25519-trusted manifests and four built-in actions are supported: encrypted local note, Android notification, clipboard copy and safe HTTPS browser hand-off. Scripts, shell commands, remote URLs, DEX/JAR and arbitrary permissions are never executed.", color = colors.textSecondary)
            OutlinedTextField(
                value = rawManifest,
                onValueChange = {
                    rawManifest = it.take(24 * 1024)
                    manifest = null
                    plugin = null
                    pendingIndex = null
                    status = "Manifest changed. Verify its signature again before approving any action."
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(), minLines = 8, maxLines = 16,
                label = { Text("Signed plugin manifest JSON") }
            )
            NovaButton(text = if (busy) "Working…" else "VERIFY SIGNATURE", onClick = { verify() }, enabled = !busy && rawManifest.isNotBlank(), modifier = Modifier.fillMaxWidth())
            }
        }
        plugin?.let { verified ->
            NovaGlassCard {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(verified.optString("name"), color = colors.textPrimary)
                Text("ID: ${verified.optString("id")} • Version: ${verified.optString("version")}", color = colors.textSecondary)
                val actions = verified.optJSONArray("actions")
                if (actions != null) {
                    for (i in 0 until actions.length()) {
                        val action = actions.optJSONObject(i) ?: continue
                        Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                            Text("${i + 1}. ${action.optString("type")}", color = colors.textPrimary)
                            Text(action.optString("title") + " — " + action.optString("body") + if (action.has("url")) " — " + action.optString("url") else "", color = colors.textSecondary)
                            NovaButton(
                                text = "Review & run this action",
                                onClick = { pendingIndex = i },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                                type = NovaButtonType.SECONDARY
                            )
                        }
                    }
                }
                }
            }
        }
        NovaGlassCard {
            Column(Modifier.fillMaxWidth()) { Text(status, color = colors.textSecondary) }
        }
    }

    val index = pendingIndex
    if (index != null) {
        val action = manifest?.optJSONArray("actions")?.optJSONObject(index)
        AlertDialog(
            onDismissRequest = { if (!busy) pendingIndex = null },
            title = { Text("Approve plugin action?") },
            text = { Text(action?.let { it.optString("type") + "\\n" + it.optString("title") + "\\n" + it.optString("body") + if (it.has("url")) "\\n" + it.optString("url") else "" } ?: "Action unavailable") },
            confirmButton = { TextButton(onClick = { execute(index) }, enabled = !busy) { Text("Approve & run") } },
            dismissButton = { TextButton(onClick = { pendingIndex = null }, enabled = !busy) { Text("Cancel") } }
        )
    }
}
