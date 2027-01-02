package com.Lia.assistant.ui.screens.plugins

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    val installState: String = "Opening or saving a package never installs or executes it; installation remains an explicit user-managed action."
)


private data class BuiltInAgent(
    val name: String,
    val category: String,
    val purpose: String,
    val purposeEnglish: String,
    val route: String
)

private val builtInAgents = listOf(
    BuiltInAgent("Shraddha Assistant", "Core AI", "Gemini और configured backend providers के साथ बातचीत और सामान्य काम।", "Chat and everyday assistance with Gemini and configured backend providers.", "chat"),
    BuiltInAgent("Voice Agent", "Voice & Language", "हिंदी-अंग्रेज़ी लाइव बातचीत और ऐप में पहले से शामिल ऑफ़लाइन speech recognition मॉडल।", "Live Hindi-English conversations and offline speech recognition models bundled with the app.", "voice"),
    BuiltInAgent("Expert Studio", "Research & Experts", "विषय-विशेषज्ञ सहायता, तकनीकी विश्लेषण और multi-agent reasoning।", "Subject-matter help, technical analysis and multi-agent reasoning.", "expert_studio"),
    BuiltInAgent("Project Planner", "Planning & Automation", "बड़े कामों की योजना, चरण, प्रगति और project workspace।", "Plan large tasks, organize steps and track progress in a project workspace.", "project_lab"),
    BuiltInAgent("Device Operator", "Device & PC", "अनुमति और पुष्टि के साथ फोन तथा paired PC workflows।", "Phone and paired-PC workflows with permission and user confirmation.", "device_center"),
    BuiltInAgent("Visual Agent", "Vision", "कैमरा/चित्र से सवाल, OCR और visual understanding।", "Ask questions about camera or image content, including OCR and visual understanding.", "visual_lens"),
    BuiltInAgent("Agent Council", "Multi-agent", "कई विशेषज्ञ एजेंटों से अलग-अलग विश्लेषण और समेकित उत्तर।", "Get separate analyses from multiple expert agents and a combined answer.", "agent_council"),
    BuiltInAgent("Website & App Builder", "Creation", "वेबसाइट, ऐप और project generation workspace।", "Create websites, apps and project workspaces.", "forge")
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


/** Opens a known catalog page; never installs or executes a package from a voice command. */
fun openLibraryFromCommand(context: android.content.Context, text: String): String? {
    val normalized = LibraryCommandIntent.requestedName(text) ?: return null
    val hindiIntent = Regex("[\\u0900-\\u097F]").containsMatchIn(text) || Regex("(?i)\\b(karo|kijiye|karein|karen|hai|kya|mujhe|batao)\\b").containsMatchIn(text)
    val english = !hindiIntent
    fun reply(hindi: String, englishText: String): String = if (english) englishText else hindi
    if (normalized.isBlank()) return reply(
        "किस लाइब्रेरी का आधिकारिक डाउनलोड पेज खोलना है? उसका नाम बताइए।",
        "Which library's official download page should I open? Please tell me its name."
    )

    val candidates = officialLibraries.filter { it.name.lowercase(java.util.Locale.ROOT) == normalized }
        .ifEmpty { officialLibraries.filter { it.name.lowercase(java.util.Locale.ROOT).contains(normalized) } }
    if (candidates.size != 1) {
        return if (candidates.isEmpty()) reply(
            "इस नाम की लाइब्रेरी सूची में नहीं मिली। सही नाम बताइए।",
            "No library with that name was found. Please provide the correct name."
        ) else reply("कई लाइब्रेरी मिलीं। पूरा नाम बताइए: ", "Multiple libraries found. Please provide the full name: ") +
            candidates.joinToString { it.name }
    }
    val library = candidates.single()
    return runCatching {
        context.startActivity(Intent(context, OfficialLibraryDownloadActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(OfficialLibraryDownloadActivity.EXTRA_URL, library.officialUrl)
            .putExtra(OfficialLibraryDownloadActivity.EXTRA_TITLE, library.name)
            .putExtra(OfficialLibraryDownloadActivity.EXTRA_LIBRARY_ID, OfficialLibraryDownloadPolicy.catalogItemId(library.name)))
        reply(
            library.name + " का आधिकारिक पेज खोला। डाउनलोड या इंस्टॉल करने से पहले विवरण और पुष्टि देखें।",
            "Opened the official page for " + library.name + ". Review the details and confirm before downloading or installing."
        )
    }.getOrElse { reply("आधिकारिक पेज नहीं खुला। कृपया दोबारा प्रयास करें।", "Could not open the official page. Please try again.") }
}

@Composable
fun PluginManagerScreen(navController: NavController) {
    val context = LocalContext.current
    val colors = LocalNovaColors.current
    val isEnglishUi = context.resources.configuration.locales[0].language == "en"
    val scope = rememberCoroutineScope()
    var libraryQuery by remember { mutableStateOf("") }
    var libraryTab by remember { mutableStateOf(1) }
    var libraryRefreshToken by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) libraryRefreshToken++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var expandedLibraryName by remember { mutableStateOf<String?>(null) }
    var rawManifest by remember { mutableStateOf("") }
    var manifest by remember { mutableStateOf<JSONObject?>(null) }
    var plugin by remember { mutableStateOf<JSONObject?>(null) }
    var pendingIndex by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf(if (isEnglishUi) "Import a signed JSON manifest. Unsigned or executable plugins are rejected." else "हस्ताक्षरित JSON manifest जोड़ें। बिना हस्ताक्षर या executable plugin स्वीकार नहीं होंगे।") }

    fun verify() {
        if (busy) return
        val parsed = runCatching { JSONObject(rawManifest) }.getOrElse {
            status = if (isEnglishUi) "Manifest JSON is invalid: ${it.message}" else "Manifest JSON सही नहीं है: ${it.message}"
            return
        }
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { PluginGatewayClient.verify(context, parsed) } }
            result.onSuccess { response ->
                manifest = parsed
                plugin = response.optJSONObject("plugin")
                status = if (isEnglishUi) "Signature verified. Only listed local actions can be approved; no plugin code is downloaded." else "हस्ताक्षर सत्यापित। केवल सूचीबद्ध स्थानीय कार्रवाइयों की अनुमति दी जा सकती है; कोई plugin code डाउनलोड नहीं होता।"
            }.onFailure { status = it.message ?: if (isEnglishUi) "Plugin verification failed." else "प्लगइन सत्यापन विफल हुआ।" }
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
                    val authorization = PluginGatewayClient.authorize(context, signedManifest, index)
                    val action = PluginActionPolicy.parse(authorization)
                    DeclarativePluginRuntime.execute(context, action, userConfirmed = true).getOrThrow()
                }
            }
            status = result.fold({ it }, { if (isEnglishUi) "Action not executed: ${it.message ?: "unknown error"}" else "कार्रवाई नहीं हुई: ${it.message ?: "अज्ञात त्रुटि"}" })
            busy = false
            pendingIndex = null
        }
    }

    Column(
        Modifier.fillMaxSize().nightSky().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        NovaTopBar(title = if (isEnglishUi) "Library" else "लाइब्रेरी", navigationIcon = {
            IconButton(onClick = { navController.popBackStack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = if (isEnglishUi) "Back" else "वापस", tint = colors.textPrimary)
            }
        })
        Text(
            if (isEnglishUi) "Choose only what you need. Other sections stay hidden." else "जिस चीज़ की ज़रूरत है, वही चुनें। बाकी सेक्शन छिपे रहेंगे।",
            color = colors.textSecondary,
            fontSize = 14.sp
        )
        androidx.compose.material3.TabRow(
            selectedTabIndex = libraryTab,
            containerColor = colors.surface,
            contentColor = colors.accent
        ) {
            (if (isEnglishUi) listOf("AI agents", "Downloads", "Plugins") else listOf("AI एजेंट", "डाउनलोड", "प्लगइन")).forEachIndexed { index, label ->
                androidx.compose.material3.Tab(
                    selected = libraryTab == index,
                    onClick = {
                        if (libraryTab != index) {
                            libraryTab = index
                            libraryQuery = ""
                            expandedLibraryName = null
                        }
                    },
                    text = { Text(label, maxLines = 1) }
                )
            }
        }

        when (libraryTab) {
            0 -> {
                Text(if (isEnglishUi) "AI agents" else "AI एजेंट", color = colors.accent)
                Text(if (isEnglishUi) "Open a feature already included in the app." else "ऐप में मौजूद सुविधा खोलें।", color = colors.textSecondary, fontSize = 12.sp)
                OutlinedTextField(
                    value = libraryQuery,
                    onValueChange = { libraryQuery = it.take(80) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text(if (isEnglishUi) "Search agents — voice, AI, camera…" else "एजेंट खोजें — आवाज़, AI, कैमरा…") }
                )
                val query = libraryQuery.trim()
                val visibleAgents = builtInAgents.filter { agent ->
                    query.isBlank() || listOf(agent.name, agent.category, agent.purpose).any {
                        it.contains(query, ignoreCase = true)
                    }
                }
                if (query.isBlank()) {
                    Text(if (isEnglishUi) "Enter an agent name; the full list stays hidden by default." else "एजेंट का नाम लिखें; पूरी सूची अपने-आप नहीं खुलेगी।", color = colors.textSecondary, fontSize = 12.sp)
                } else {
                    Text(if (isEnglishUi) "${visibleAgents.size} agents" else "${visibleAgents.size} एजेंट", color = colors.textSecondary, fontSize = 12.sp)
                }
                if (visibleAgents.isEmpty()) {
                    NovaGlassCard { Text(if (isEnglishUi) "No agents found. Try another search." else "कोई एजेंट नहीं मिला। दूसरा शब्द खोजें।", color = colors.textSecondary) }
                }
                visibleAgents.filter { query.isNotBlank() }.forEach { agent ->
                    NovaGlassCard {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(agent.name, color = colors.textPrimary)
                            Text(agent.category, color = colors.accent, fontSize = 12.sp)
                            Text(if (isEnglishUi) agent.purposeEnglish else agent.purpose, color = colors.textSecondary, fontSize = 12.sp)
                            NovaButton(
                                text = if (isEnglishUi) "Open" else "खोलें",
                                onClick = { navController.navigate(agent.route) { launchSingleTop = true } },
                                modifier = Modifier.fillMaxWidth(),
                                type = NovaButtonType.PRIMARY
                            )
                        }
                    }
                }
            }
            1 -> {
                Text(if (isEnglishUi) "Official downloads" else "आधिकारिक डाउनलोड", color = colors.accent)
                Text(if (isEnglishUi) "Search only for the library you need. Downloads always require your confirmation." else "केवल ज़रूरी लाइब्रेरी खोजें। डाउनलोड हमेशा आपकी पुष्टि से होगा।", color = colors.textSecondary, fontSize = 12.sp)
                OutlinedTextField(
                    value = libraryQuery,
                    onValueChange = { libraryQuery = it.take(80) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text(if (isEnglishUi) "Search by name or purpose — OCR, voice, AI…" else "नाम या काम खोजें — OCR, आवाज़, AI…") }
                )
                val query = libraryQuery.trim()
                val visibleLibraries = officialLibraries.filter { library ->
                    query.isBlank() || listOf(library.name, library.category, library.platforms, library.purpose).any {
                        it.contains(query, ignoreCase = true)
                    }
                }
                if (query.isBlank()) {
                    Text(if (isEnglishUi) "Enter a library name or ask Shraddha to download it." else "लाइब्रेरी का नाम लिखें या श्रद्धा से डाउनलोड करने को कहें।", color = colors.textSecondary, fontSize = 12.sp)
                } else {
                    Text(if (isEnglishUi) "${visibleLibraries.size} libraries" else "${visibleLibraries.size} लाइब्रेरी", color = colors.textSecondary, fontSize = 12.sp)
                }
                NovaButton(
                    text = if (isEnglishUi) "Download history" else "डाउनलोड हिस्ट्री",
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(context, OfficialLibraryDownloadActivity::class.java)
                                    .putExtra(OfficialLibraryDownloadActivity.EXTRA_SHOW_HISTORY, true)
                                    .putExtra(OfficialLibraryDownloadActivity.EXTRA_TITLE, "Library download history")
                            )
                        }.onFailure { status = if (isEnglishUi) "Could not open download history: ${it.message}" else "डाउनलोड हिस्ट्री नहीं खुली: ${it.message}" }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    type = NovaButtonType.SECONDARY
                )
                visibleLibraries.filter { query.isNotBlank() }.forEach { library ->
                    val savedDownloadState by produceState(
                        initialValue = if (isEnglishUi) "Checking status…" else "स्थिति जाँची जा रही है…",
                        key1 = library.name,
                        key2 = libraryRefreshToken
                    ) {
                        value = withContext(Dispatchers.IO) {
                            OfficialLibraryDownloadActivity.libraryDownloadState(
                                context,
                                OfficialLibraryDownloadPolicy.catalogItemId(library.name)
                            )
                        }
                    }
                    NovaGlassCard {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Text(library.name, color = colors.textPrimary)
                            Text("${library.category} • ${library.platforms}", color = colors.accent, fontSize = 12.sp)
                            Text(library.purpose, color = colors.textSecondary, fontSize = 12.sp)
                            Text(savedDownloadState, color = colors.textSecondary, fontSize = 11.sp)
                            TextButton(
                                onClick = {
                                    expandedLibraryName = if (expandedLibraryName == library.name) null else library.name
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    if (isEnglishUi) { if (expandedLibraryName == library.name) "Hide details" else "More details" } else { if (expandedLibraryName == library.name) "अधिक जानकारी छिपाएँ" else "अधिक जानकारी" },
                                    color = colors.accent
                                )
                            }
                            if (expandedLibraryName == library.name) {
                                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Text(if (isEnglishUi) "How to add: ${library.installNote}" else "जोड़ने का तरीका: ${library.installNote}", color = colors.textSecondary, fontSize = 12.sp)
                                    Text(if (isEnglishUi) "Version: ${library.versionInfo}" else "वर्ज़न: ${library.versionInfo}", color = colors.textSecondary, fontSize = 11.sp)
                                    Text(if (isEnglishUi) "Size: ${library.sizeInfo}" else "आकार: ${library.sizeInfo}", color = colors.textSecondary, fontSize = 11.sp)
                                    Text(if (isEnglishUi) "License: ${library.licenseInfo}" else "लाइसेंस: ${library.licenseInfo}", color = colors.textSecondary, fontSize = 11.sp)
                                    Text(if (isEnglishUi) "Permissions: ${library.permissionsInfo}" else "अनुमतियाँ: ${library.permissionsInfo}", color = colors.textSecondary, fontSize = 11.sp)
                                    Text(if (isEnglishUi) "Security: ${library.integrityInfo}" else "सुरक्षा: ${library.integrityInfo}", color = colors.textSecondary, fontSize = 11.sp)
                                    TextButton(
                                        onClick = {
                                            runCatching {
                                                val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                                                    ?: error(if (isEnglishUi) "Clipboard is unavailable" else "Clipboard उपलब्ध नहीं है")
                                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText(library.name, library.officialUrl))
                                                status = if (isEnglishUi) "Copied link for ${library.name}." else "${library.name} का लिंक कॉपी हो गया।"
                                            }.onFailure { status = if (isEnglishUi) "Could not copy link: ${it.message}" else "लिंक कॉपी नहीं हुआ: ${it.message}" }
                                        }
                                    ) { Text(if (isEnglishUi) "Copy link" else "लिंक कॉपी करें") }
                                }
                            }
                            NovaButton(
                                text = if (isEnglishUi) "Open official page" else "आधिकारिक पेज खोलें",
                                onClick = {
                                    runCatching {
                                        context.startActivity(
                                            Intent(context, OfficialLibraryDownloadActivity::class.java)
                                                .putExtra(OfficialLibraryDownloadActivity.EXTRA_URL, library.officialUrl)
                                                .putExtra(OfficialLibraryDownloadActivity.EXTRA_TITLE, library.name)
                                                .putExtra(
                                                    OfficialLibraryDownloadActivity.EXTRA_LIBRARY_ID,
                                                    OfficialLibraryDownloadPolicy.catalogItemId(library.name)
                                                )
                                        )
                                    }.onFailure { status = if (isEnglishUi) "Could not open official page: ${it.message}" else "आधिकारिक पेज नहीं खुला: ${it.message}" }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                type = NovaButtonType.SECONDARY
                            )
                        }
                    }
                }
                NovaButton(
                    text = if (isEnglishUi) "Refresh download status" else "डाउनलोड स्थिति refresh करें",
                    onClick = { libraryRefreshToken++ },
                    modifier = Modifier.fillMaxWidth(),
                    type = NovaButtonType.SECONDARY
                )
            }
            else -> {
                NovaGlassCard {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(if (isEnglishUi) "Secure plugins" else "सुरक्षित प्लगइन", color = colors.accent)
                        Text(
                            if (isEnglishUi) "Only signed manifests are accepted. Scripts and external executable code will not run." else "केवल हस्ताक्षरित manifest स्वीकार होगा। Script या बाहरी executable code नहीं चलेगा।",
                            color = colors.textSecondary,
                            fontSize = 12.sp
                        )
                        OutlinedTextField(
                            value = rawManifest,
                            onValueChange = { rawManifest = it.take(32_000) },
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 5,
                            maxLines = 10,
                            placeholder = { Text(if (isEnglishUi) "Paste signed JSON manifest" else "हस्ताक्षरित JSON manifest पेस्ट करें") }
                        )
                        NovaButton(
                            text = if (busy) { if (isEnglishUi) "Verifying…" else "जाँच जारी…" } else if (isEnglishUi) "Verify signature" else "हस्ताक्षर सत्यापित करें",
                            onClick = { verify() },
                            enabled = !busy && rawManifest.isNotBlank(),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(status, color = colors.textSecondary, fontSize = 12.sp)
                    }
                }
                plugin?.let { verified ->
                    NovaGlassCard {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(verified.optString("name"), color = colors.textPrimary)
                            Text(if (isEnglishUi) "ID: ${verified.optString("id")} • Version: ${verified.optString("version")}" else "ID: ${verified.optString("id")} • वर्ज़न: ${verified.optString("version")}", color = colors.textSecondary)
                            val actions = verified.optJSONArray("actions")
                            if (actions != null) {
                                for (i in 0 until actions.length()) {
                                    val action = actions.optJSONObject(i) ?: continue
                                    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                                        Text("${i + 1}. ${action.optString("type")}", color = colors.textPrimary)
                                        Text(
                                            action.optString("title") + " — " + action.optString("body") +
                                                if (action.has("url")) " — " + action.optString("url") else "",
                                            color = colors.textSecondary
                                        )
                                        NovaButton(
                                            text = if (isEnglishUi) "Review action" else "कार्रवाई की समीक्षा करें",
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
            }
        }
    }

    val index = pendingIndex
    if (index != null) {
        val action = manifest?.optJSONArray("actions")?.optJSONObject(index)
        AlertDialog(
            onDismissRequest = { if (!busy) pendingIndex = null },
            title = { Text(if (isEnglishUi) "Allow this plugin action?" else "क्या प्लगइन कार्रवाई की अनुमति दें?") },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())
                ) {
                    Text(action?.let { it.optString("type") + "\n" + it.optString("title") + "\n" + it.optString("body") + if (it.has("url")) "\n" + it.optString("url") else "" } ?: if (isEnglishUi) "Action unavailable" else "कार्रवाई उपलब्ध नहीं है")
                }
            },
            confirmButton = { TextButton(onClick = { execute(index) }, enabled = !busy) { Text(if (isEnglishUi) "Approve and run" else "अनुमति दें और चलाएँ") } },
            dismissButton = { TextButton(onClick = { pendingIndex = null }, enabled = !busy) { Text(if (isEnglishUi) "Cancel" else "रद्द करें") } }
        )
    }
}
