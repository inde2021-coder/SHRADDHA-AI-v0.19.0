package com.Lia.assistant.ui.screens.voice

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.navigation.NavController
import com.Lia.assistant.data.VoiceGatewaySettings
import com.Lia.assistant.data.LanguagePreference
import com.Lia.assistant.data.NovaAppState
import com.Lia.assistant.ui.components.NovaButton
import com.Lia.assistant.ui.components.NovaButtonType
import com.Lia.assistant.ui.components.NovaGlassCard
import com.Lia.assistant.ui.components.NovaVoiceVisualizer
import com.Lia.assistant.ui.fx.LiaOrb3D
import com.Lia.assistant.ui.fx.ListeningEdgeGlow
import com.Lia.assistant.ui.fx.NovaOrbStyle
import com.Lia.assistant.ui.theme.LocalNovaColors
import com.Lia.assistant.ui.theme.SerifFontFamily
import com.Lia.assistant.ui.theme.depthSurface
import com.Lia.assistant.ui.theme.nightSky
import com.Lia.assistant.voice.NovaOrbState
import com.Lia.assistant.voice.VoiceForegroundService
import com.Lia.assistant.voice.VoiceSessionManager
import com.Lia.assistant.voice.IndicConformerRuntime
import com.Lia.assistant.voice.OfflineShraddhaVoiceRuntime
import com.Lia.assistant.voice.mithi.MithiTinyAssetManager
import com.Lia.assistant.voice.mithi.MithiTinyCharviRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun VoiceScreen(
    navController: NavController,
    appState: NovaAppState,
    modifier: Modifier = Modifier
) {
    val colors = LocalNovaColors.current
    val context = LocalContext.current
    val isPawariSelected = appState.language == LanguagePreference.PAWARI
    val lifecycleOwner = LocalLifecycleOwner.current
    var hasKey by remember { mutableStateOf(VoiceGatewaySettings.isConfigured(context)) }

    val state by VoiceSessionManager.state.collectAsState()
    val amplitude by VoiceSessionManager.amplitude.collectAsState()
    val isActive by VoiceSessionManager.isActive.collectAsState()
    val statusText by VoiceSessionManager.statusText.collectAsState()
    val lastError by VoiceSessionManager.lastError.collectAsState()
    val offlineTranscript by VoiceSessionManager.offlineTranscript.collectAsState()
    val offlineBrainResponse by VoiceSessionManager.offlineBrainResponse.collectAsState()
    val scope = rememberCoroutineScope()
    var offlineLanguage by remember { mutableStateOf(IndicConformerRuntime.Language.HINDI) }
    var pendingVoicePackLanguage by remember { mutableStateOf(OfflineShraddhaVoiceRuntime.Language.HINDI) }
    var isPreviewingShraddhaVoice by remember { mutableStateOf(false) }
    var shraddhaVoicePreviewStatus by remember { mutableStateOf("") }
    var localVoiceStatuses by remember {
        mutableStateOf<Map<OfflineShraddhaVoiceRuntime.Language, OfflineShraddhaVoiceRuntime.Status>>(emptyMap())
    }
    val refreshLocalVoiceStatuses: suspend () -> Unit = {
        val refreshed = withContext(Dispatchers.IO) {
            OfflineShraddhaVoiceRuntime.Language.entries.associateWith { language ->
                OfflineShraddhaVoiceRuntime.status(context.applicationContext, language)
            }
        }
        localVoiceStatuses = refreshed
    }
    var offlineModelStatus by remember { mutableStateOf("") }
    var isCheckingOfflineModel by remember { mutableStateOf(true) }
    var isDownloadingOfflineModel by remember { mutableStateOf(false) }
    var allowPriyamvadaPrivateUse by remember { mutableStateOf(false) }
    var isDownloadingPriyamvada by remember { mutableStateOf(false) }
    var charviInstalled by remember { mutableStateOf(false) }
    var isDownloadingCharvi by remember { mutableStateOf(false) }
    var isPreviewingCharvi by remember { mutableStateOf(false) }
    var charviStatus by remember { mutableStateOf("Free Charvi voice status जाँचा जा रहा है…") }
    var selectedModelStatus by remember { mutableStateOf(IndicConformerRuntime.Status(offlineLanguage, IndicConformerRuntime.Availability.MODEL_MISSING, "Offline model status जाँचा जा रहा है…")) }
    var pendingOfflineStart by remember { mutableStateOf(false) }
    var showOfflinePanel by remember { mutableStateOf(!hasKey) }
    val microphoneReady = isActive && state !in setOf(NovaOrbState.IDLE, NovaOrbState.CONNECTING, NovaOrbState.ERROR)

    // SHA-256 verification can read hundreds of megabytes. Never hash model files during
    // Compose rendering or on the main thread; refresh status asynchronously per language.
    LaunchedEffect(context) {
        refreshLocalVoiceStatuses()
    }

    LaunchedEffect(context) {
        val ready = withContext(Dispatchers.IO) {
            MithiTinyAssetManager.isInstalled(context.applicationContext)
        }
        charviInstalled = ready
        charviStatus = if (ready) {
            "Charvi Hindi-English voice • installed and integrity-verified"
        } else {
            "Charvi voice not installed • first download about 16.4 MB"
        }
    }

    LaunchedEffect(context, offlineLanguage) {
        isCheckingOfflineModel = true
        try {
            val refreshed = withContext(Dispatchers.IO) {
                IndicConformerRuntime.status(context.applicationContext, offlineLanguage)
            }
            selectedModelStatus = refreshed
            offlineModelStatus = refreshed.detail
        } finally {
            isCheckingOfflineModel = false
        }
    }

    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    val orbSize = screenWidth * 0.70f

    var hasRecordAudioPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasKey = VoiceGatewaySettings.isConfigured(context)
                if (!hasKey) showOfflinePanel = true
                hasRecordAudioPermission = ContextCompat.checkSelfPermission(
                    context, Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                scope.launch { refreshLocalVoiceStatuses() }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val voicePackLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            offlineModelStatus = "Importing local Shraddha voice pack into private storage…"
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    OfflineShraddhaVoiceRuntime.installFromTree(
                        context, uri, pendingVoicePackLanguage
                    )
                }
                offlineModelStatus = result.fold(
                    { it.detail },
                    { it.localizedMessage ?: "Local voice pack import failed." }
                )
                refreshLocalVoiceStatuses()
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        hasRecordAudioPermission = isGranted
        if (isGranted) {
            if (pendingOfflineStart) {
                pendingOfflineStart = false
                if (!isPawariSelected) {
                    VoiceForegroundService.startOffline(context, offlineLanguage)
                }
            } else {
                VoiceForegroundService.start(context)
            }
        } else {
            pendingOfflineStart = false
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .nightSky()
    ) {
        ListeningEdgeGlow()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.Top)
        ) {
            // Top Bar: Dismiss/Close button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(colors.surfaceGlass)
                        .clickable { navController.popBackStack() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close",
                        tint = colors.textPrimary
                    )
                }
            }

            if (hasKey && !showOfflinePanel) {
                NovaButton(
                    text = "OPEN OFFLINE VOICE LIBRARY & DOWNLOADS",
                    onClick = { showOfflinePanel = true },
                    modifier = Modifier.fillMaxWidth(),
                    type = NovaButtonType.SECONDARY
                )
            }

            // Center: 70% width 3D Orb & Status
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                if (!hasKey || showOfflinePanel) {
                    LiaOrb3D(
                        state = NovaOrbState.IDLE,
                        size = orbSize * 0.62f,
                        amplitude = 0f,
                        assistantName = appState.assistantName
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "Offline Speech Input • Phone-only mode",
                        fontFamily = SerifFontFamily,
                        fontStyle = FontStyle.Italic,
                        fontSize = 17.sp,
                        color = colors.textPrimary
                    )
                    if (hasKey) {
                        NovaButton(text = "USE ONLINE VOICE", onClick = { showOfflinePanel = false }, type = NovaButtonType.TEXT)
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("ऑफलाइन माइक्रोफोन और स्थानीय speech recognition", color = colors.textSecondary, fontSize = 12.sp)
                    NovaGlassCard {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("CHARVI • FREE LOCAL FEMALE VOICE", color = colors.accent, fontSize = 13.sp)
                            Text(
                                "Hindi + English की एक ही female voice। लगभग 16.4 MB एक बार download होगा; इसके बाद online AI replies और offline AI replies दोनों इसी फोन पर Charvi से बोलेंगे। कोई paid TTS API या Google system voice नहीं।",
                                color = colors.textSecondary,
                                fontSize = 11.sp
                            )
                            Text(charviStatus, color = if (charviInstalled) colors.accent else colors.textSecondary, fontSize = 10.sp)
                            NovaButton(
                                text = if (isDownloadingCharvi) "DOWNLOADING & VERIFYING CHARVI…" else if (charviInstalled) "VERIFY / REPAIR CHARVI VOICE" else "DOWNLOAD FREE CHARVI VOICE • ~16.4 MB",
                                onClick = {
                                    if (!isDownloadingCharvi) {
                                        isDownloadingCharvi = true
                                        charviStatus = "Pinned model और pronunciation data download हो रहे हैं…"
                                        scope.launch {
                                            val result = MithiTinyAssetManager.install(context.applicationContext) { progress ->
                                                scope.launch(Dispatchers.Main) { charviStatus = progress }
                                            }
                                            charviInstalled = result.isSuccess
                                            charviStatus = result.fold(
                                                { "Charvi Hindi-English voice installed • SHA verification passed" },
                                                { "Charvi installation failed: " + (it.localizedMessage ?: "unknown error") }
                                            )
                                            isDownloadingCharvi = false
                                        }
                                    }
                                },
                                enabled = !isActive && !isDownloadingCharvi && !isPreviewingCharvi,
                                modifier = Modifier.fillMaxWidth(),
                                type = NovaButtonType.PRIMARY
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                NovaButton(
                                    text = if (isPreviewingCharvi) "PLAYING…" else "LISTEN HINDI",
                                    onClick = {
                                        if (charviInstalled && !isPreviewingCharvi) {
                                            isPreviewingCharvi = true
                                            scope.launch {
                                                val result = withContext(Dispatchers.IO) {
                                                    MithiTinyCharviRuntime.speak(context, "नमस्ते! मैं श्रद्धा हूँ। आपकी कैसे मदद करूँ?", "hi")
                                                }
                                                charviStatus = result.fold(
                                                    { "Hindi Charvi sample played." },
                                                    { "Hindi sample failed: " + (it.localizedMessage ?: "unknown error") }
                                                )
                                                isPreviewingCharvi = false
                                            }
                                        }
                                    },
                                    enabled = charviInstalled && !isActive && !isPreviewingCharvi && !isDownloadingCharvi,
                                    modifier = Modifier.weight(1f),
                                    type = NovaButtonType.SECONDARY
                                )
                                NovaButton(
                                    text = if (isPreviewingCharvi) "PLAYING…" else "LISTEN ENGLISH",
                                    onClick = {
                                        if (charviInstalled && !isPreviewingCharvi) {
                                            isPreviewingCharvi = true
                                            scope.launch {
                                                val result = withContext(Dispatchers.IO) {
                                                    MithiTinyCharviRuntime.speak(context, "Hello! I am Shraddha. How can I help you today?", "en")
                                                }
                                                charviStatus = result.fold(
                                                    { "English Charvi sample played." },
                                                    { "English sample failed: " + (it.localizedMessage ?: "unknown error") }
                                                )
                                                isPreviewingCharvi = false
                                            }
                                        }
                                    },
                                    enabled = charviInstalled && !isActive && !isPreviewingCharvi && !isDownloadingCharvi,
                                    modifier = Modifier.weight(1f),
                                    type = NovaButtonType.SECONDARY
                                )
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        IndicConformerRuntime.Language.entries.forEach { language ->
                            Text(
                                text = language.label,
                                color = if (offlineLanguage == language) colors.accent else colors.textPrimary,
                                modifier = Modifier.clip(RoundedCornerShape(12.dp))
                                    .background(colors.surfaceGlass).clickable(enabled = !isActive && !isDownloadingOfflineModel && !isPawariSelected) {
                                        offlineLanguage = language
                                        selectedModelStatus = IndicConformerRuntime.Status(
                                            language, IndicConformerRuntime.Availability.MODEL_MISSING, "जाँचा जा रहा है…"
                                        )
                                        offlineModelStatus = "जाँचा जा रहा है…"
                                    }.padding(horizontal = 10.dp, vertical = 8.dp),
                                fontSize = 12.sp
                            )
                        }
                    }
                    Text(
                        if (isPawariSelected) "Pawari/Powari offline ASR and TTS are not verified. Offline microphone start is disabled for this selection; use live voice as experimental best-effort only."
                        else "Pawari/Powari: community data collection and native-speaker validation required; not yet supported offline.",
                        color = colors.textSecondary,
                        fontSize = 10.sp
                    )
                    val selectedStatus = selectedModelStatus
                    NovaGlassCard {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("HINDI OFFLINE VOICE DOWNLOAD", color = colors.accent, fontSize = 13.sp)
                            Text(
                                "Priyamvada Hindi Piper voice pack • लगभग 67 MB डाउनलोड। यह अलग offline बोलने वाला model है; Gemini API या speech recognition model से अलग है।",
                                color = colors.textSecondary,
                                fontSize = 11.sp
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = allowPriyamvadaPrivateUse,
                                    onCheckedChange = { allowPriyamvadaPrivateUse = it },
                                    enabled = !isDownloadingPriyamvada
                                )
                                Column(Modifier.weight(1f)) {
                                    Text("मैंने license notice पढ़ा है और केवल private, non-commercial evaluation के लिए उपयोग की पुष्टि करता/करती हूँ।", color = colors.textPrimary, fontSize = 11.sp)
                                    Text("ONNX weights की अलग license स्थिति independently verified नहीं है; commercial use या redistribution नहीं।", color = colors.textSecondary, fontSize = 10.sp)
                                }
                            }
                            NovaButton(
                                text = if (isDownloadingPriyamvada) "DOWNLOADING & INSTALLING HINDI VOICE…" else "DOWNLOAD & INSTALL HINDI OFFLINE VOICE",
                                onClick = {
                                    if (!allowPriyamvadaPrivateUse) {
                                        offlineModelStatus = "Download से पहले license confirmation चुनें।"
                                    } else if (!isDownloadingPriyamvada) {
                                        isDownloadingPriyamvada = true
                                        offlineModelStatus = "Secure download शुरू हो रहा है…"
                                        scope.launch {
                                            val result = withContext(Dispatchers.IO) {
                                                OfflineShraddhaVoiceRuntime.downloadAndInstallPriyamvadaHindi(
                                                    context,
                                                    authorizedPrivateNonCommercialUse = allowPriyamvadaPrivateUse
                                                ) { progress ->
                                                    scope.launch(Dispatchers.Main) { offlineModelStatus = progress }
                                                }
                                            }
                                            offlineModelStatus = result.fold(
                                                { it.detail },
                                                { "Hindi offline voice download/install failed: " + (it.localizedMessage ?: "unknown error") }
                                            )
                                            refreshLocalVoiceStatuses()
                                            isDownloadingPriyamvada = false
                                        }
                                    }
                                },
                                enabled = !isActive && !isDownloadingPriyamvada && !isDownloadingOfflineModel,
                                modifier = Modifier.fillMaxWidth(),
                                type = NovaButtonType.PRIMARY
                            )
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        OfflineShraddhaVoiceRuntime.Language.entries.forEach { voiceLanguage ->
                            val localVoiceStatus = localVoiceStatuses[voiceLanguage]
                            Text(
                                text = "Local ${voiceLanguage.name.lowercase()} Shraddha voice: ${localVoiceStatus?.detail ?: "Status जाँचा जा रहा है…"}",
                                color = if (localVoiceStatus?.ready == true) colors.accent else colors.textSecondary,
                                fontSize = 10.sp
                            )
                            NovaButton(
                                text = "IMPORT ${voiceLanguage.name} SHRADDHA VOICE PACK",
                                onClick = {
                                    pendingVoicePackLanguage = voiceLanguage
                                    voicePackLauncher.launch(null)
                                },
                                enabled = !isActive && !isPreviewingShraddhaVoice && !isDownloadingPriyamvada,
                                type = NovaButtonType.SECONDARY
                            )
                            NovaButton(
                                text = if (isPreviewingShraddhaVoice) "PLAYING SHRADDHA VOICE SAMPLE…" else "LISTEN TO ${voiceLanguage.name} VOICE SAMPLE",
                                onClick = {
                                    val sample = when (voiceLanguage) {
                                        OfflineShraddhaVoiceRuntime.Language.HINDI ->
                                            "नमस्ते! मैं श्रद्धा हूँ। आप बताइए, आज मैं आपकी क्या मदद करूँ? मुझे आपसे बात करके बहुत अच्छा लगता है।"
                                        OfflineShraddhaVoiceRuntime.Language.MARATHI ->
                                            "नमस्कार! मी श्रद्धा आहे. आज मी तुमची कशी मदत करू शकते?"
                                        OfflineShraddhaVoiceRuntime.Language.SANSKRIT ->
                                            "नमस्ते! अहं श्रद्धा अस्मि। अद्य अहं भवतः कथं साहाय्यं कर्तुं शक्नोमि?"
                                        OfflineShraddhaVoiceRuntime.Language.ENGLISH ->
                                            "Hello! I am Shraddha. It is lovely to talk with you. How may I help you today?"
                                    }
                                    isPreviewingShraddhaVoice = true
                                    shraddhaVoicePreviewStatus = "Playing a short local voice sample…"
                                    scope.launch {
                                        val result = try {
                                            withContext(Dispatchers.IO) {
                                                OfflineShraddhaVoiceRuntime.speak(context, sample, voiceLanguage)
                                            }
                                        } finally {
                                            // A preview must not keep speaking after the Voice screen is left
                                            // or its coroutine is cancelled by navigation.
                                            OfflineShraddhaVoiceRuntime.stop()
                                            isPreviewingShraddhaVoice = false
                                        }
                                        shraddhaVoicePreviewStatus = result.fold(
                                            { "${voiceLanguage.name.lowercase().replaceFirstChar { it.uppercase() }} Shraddha voice sample finished." },
                                            { it.localizedMessage ?: "Voice sample could not be played." }
                                        )
                                    }
                                },
                                enabled = localVoiceStatus?.ready == true && !isActive && !isPreviewingShraddhaVoice &&
                                    !isDownloadingPriyamvada && !isDownloadingOfflineModel,
                                modifier = Modifier.fillMaxWidth(),
                                type = NovaButtonType.SECONDARY
                            )
                        }
                    }
                    if (shraddhaVoicePreviewStatus.isNotBlank()) {
                        Text(shraddhaVoicePreviewStatus, color = colors.textSecondary, fontSize = 11.sp)
                    }
                    Text(
                        text = offlineModelStatus.ifBlank { selectedStatus.detail },
                        color = if (selectedStatus.availability == IndicConformerRuntime.Availability.READY) colors.accent else colors.textSecondary,
                        fontSize = 11.sp
                    )
                    NovaButton(
                        text = if (isDownloadingOfflineModel) "DOWNLOADING ${offlineLanguage.label} MODEL…" else "DOWNLOAD / VERIFY ${offlineLanguage.label} MODEL",
                        onClick = {
                            val downloadLanguage = offlineLanguage
                            isDownloadingOfflineModel = true
                            offlineModelStatus = "Downloading ${downloadLanguage.label} model and checking SHA-256…"
                            scope.launch {
                                try {
                                    val result = withContext(Dispatchers.IO) {
                                        runCatching {
                                            IndicConformerRuntime.download(context, downloadLanguage) { progress ->
                                                scope.launch(Dispatchers.Main) {
                                                    offlineModelStatus = "Downloading ${downloadLanguage.label} model • $progress"
                                                }
                                            }
                                        }
                                    }
                                    val refreshed = withContext(Dispatchers.IO) {
                                        IndicConformerRuntime.status(context.applicationContext, downloadLanguage)
                                    }
                                    if (offlineLanguage == downloadLanguage) selectedModelStatus = refreshed
                                    offlineModelStatus = result.fold(
                                        { refreshed.detail },
                                        { it.localizedMessage ?: "Model download failed safely." }
                                    )
                                } finally {
                                    isDownloadingOfflineModel = false
                                }
                            }
                        },
                        enabled = !isActive && !isDownloadingOfflineModel && selectedStatus.availability != IndicConformerRuntime.Availability.CHECKSUM_NOT_PINNED,
                        type = NovaButtonType.SECONDARY
                    )
                    NovaButton(
                        text = if (isActive) "STOP OFFLINE MICROPHONE" else "START OFFLINE MICROPHONE",
                        onClick = {
                            if (isActive) VoiceForegroundService.stop(context)
                            else if (!hasRecordAudioPermission) {
                                pendingOfflineStart = true
                                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            } else {
                                VoiceForegroundService.startOffline(context, offlineLanguage)
                            }
                        },
                        enabled = isActive || (!isPawariSelected && !isDownloadingOfflineModel && !isPreviewingShraddhaVoice &&
                            !isCheckingOfflineModel && selectedModelStatus.availability == IndicConformerRuntime.Availability.READY),
                        type = NovaButtonType.PRIMARY
                    )
                    if (offlineTranscript.isNotBlank()) Text("पहचाना गया: $offlineTranscript", color = colors.textPrimary, fontSize = 12.sp)
                    if (offlineBrainResponse.isNotBlank()) {
                        Text(offlineBrainResponse, color = colors.textPrimary, fontSize = 12.sp)
                        Text("Local Shraddha voice model वैकल्पिक है; Google या cloud TTS fallback नहीं होगा।", color = colors.textSecondary, fontSize = 10.sp)
                    }
                } else if (!hasRecordAudioPermission) {
                    LiaOrb3D(
                        state = NovaOrbState.ERROR,
                        size = orbSize,
                        amplitude = 0f,
                        assistantName = appState.assistantName
                    )
                    Spacer(modifier = Modifier.height(24.dp))
                    Text(
                        text = "Microphone Permission Required",
                        fontFamily = SerifFontFamily,
                        fontStyle = FontStyle.Italic,
                        fontSize = 18.sp,
                        color = colors.textPrimary
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    NovaButton(
                        text = "Grant Permission",
                        onClick = { permissionLauncher.launch(Manifest.permission.RECORD_AUDIO) }
                    )
                } else {
                    Box(
                        modifier = Modifier.size(orbSize),
                        contentAlignment = Alignment.Center
                    ) {
                        LiaOrb3D(
                            state = state,
                            size = orbSize,
                            amplitude = amplitude,
                            style = NovaOrbStyle.fromString(appState.orbStyle),
                            assistantName = appState.assistantName
                        )
                    }

                    Spacer(modifier = Modifier.height(28.dp))

                    Text(
                        text = statusText,
                        fontFamily = SerifFontFamily,
                        fontStyle = FontStyle.Italic,
                        fontSize = 20.sp,
                        color = colors.textPrimary
                    )
                    if (!lastError.isNullOrBlank()) {
                        Text(
                            text = lastError.orEmpty(),
                            color = colors.textSecondary,
                            fontSize = 12.sp
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    if (state == NovaOrbState.SPEAKING) {
                        NovaVoiceVisualizer(
                            amplitude = amplitude,
                            barCount = 48,
                            modifier = Modifier.padding(horizontal = 32.dp)
                        )
                    }
                }
            }

            if (hasKey && hasRecordAudioPermission && !showOfflinePanel) {
                NovaButton(text = "USE OFFLINE VOICE", onClick = { showOfflinePanel = true }, type = NovaButtonType.TEXT)
                // One microphone control: tap once to end the active session,
                // tap again to start it. The close control above only dismisses this screen.
                val micShape = RoundedCornerShape(50)
                Box(
                    modifier = Modifier
                        .depthSurface(shape = micShape, elevation = 6.dp)
                        .clip(micShape)
                        .background(colors.surfaceGlass)
                        .clickable {
                            if (isActive) VoiceForegroundService.stop(context)
                            else if (hasKey && hasRecordAudioPermission) VoiceForegroundService.start(context)
                        }
                        .padding(horizontal = 28.dp, vertical = 14.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Mic,
                            contentDescription = when {
                                !isActive -> "Turn microphone on"
                                state == NovaOrbState.CONNECTING -> "Cancel voice connection"
                                state == NovaOrbState.ERROR -> "Stop voice session with an error"
                                else -> "Turn microphone off"
                            },
                            tint = if (microphoneReady) colors.accent else colors.textPrimary,
                            modifier = Modifier.size(26.dp)
                        )
                        Text(
                            text = when {
                                !isActive -> "MICROPHONE OFF · TAP TO TURN ON"
                                state == NovaOrbState.CONNECTING -> "CONNECTING · TAP TO CANCEL"
                                state == NovaOrbState.ERROR -> "VOICE SESSION ERROR · TAP TO STOP"
                                else -> "MICROPHONE ON · TAP TO TURN OFF"
                            },
                            color = colors.textPrimary,
                            fontSize = 12.sp
                        )
                    }
                }

            }
        }
    }
}
