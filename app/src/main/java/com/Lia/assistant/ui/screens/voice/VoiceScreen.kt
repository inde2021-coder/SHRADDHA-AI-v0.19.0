package com.Lia.assistant.ui.screens.voice

import android.Manifest
import android.content.pm.PackageManager
import android.content.Intent
import android.speech.tts.TextToSpeech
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
import androidx.compose.foundation.layout.navigationBarsPadding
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
import `in`.shraddha.ai.future.OnlineAiConsent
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
    val isEnglishUi = context.resources.configuration.locales[0].language == "en"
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
        mutableStateOf(
            OfflineShraddhaVoiceRuntime.Language.entries.associateWith {
                OfflineShraddhaVoiceRuntime.Status(false, "स्थानीय voice pack जाँचा जा रहा है…")
            }
        )
    }
    var voicePackRefreshKey by remember { mutableStateOf(0) }
    var offlineModelStatus by remember { mutableStateOf("") }
    var isDownloadingOfflineModel by remember { mutableStateOf(false) }
    var allowPriyamvadaPrivateUse by remember { mutableStateOf(false) }
    var isDownloadingPriyamvada by remember { mutableStateOf(false) }
    var selectedModelStatus by remember { mutableStateOf(IndicConformerRuntime.Status(offlineLanguage, IndicConformerRuntime.Availability.MODEL_MISSING, "Offline model status जाँचा जा रहा है…")) }
    var pendingOfflineStart by remember { mutableStateOf(false) }
    // The model-management panel stays hidden; speech setup is automatic.
    var showOfflinePanel by remember { mutableStateOf(false) }
    val microphoneReady = isActive && state !in setOf(NovaOrbState.IDLE, NovaOrbState.CONNECTING, NovaOrbState.ERROR)

    // SHA-256 verification can read hundreds of megabytes. Never hash model files during
    // Compose rendering or on the main thread; refresh status asynchronously per language.
    LaunchedEffect(context, offlineLanguage) {
        val refreshed = withContext(Dispatchers.IO) {
            IndicConformerRuntime.status(context.applicationContext, offlineLanguage)
        }
        selectedModelStatus = refreshed
        offlineModelStatus = refreshed.detail
    }

    // Voice-pack status touches app-private files. Resolve all language cards off the
    // main thread and refresh after an import instead of doing file I/O on every recomposition.
    LaunchedEffect(context, voicePackRefreshKey) {
        val refreshed = withContext(Dispatchers.IO) {
            listOf(OfflineShraddhaVoiceRuntime.Language.HINDI, OfflineShraddhaVoiceRuntime.Language.ENGLISH).associateWith { language ->
                OfflineShraddhaVoiceRuntime.status(context.applicationContext, language)
            }
        }
        localVoiceStatuses = refreshed
    }

    val configuration = LocalConfiguration.current
    val screenWidth = configuration.screenWidthDp.dp
    val screenHeight = configuration.screenHeightDp.dp
    // Keep the voice orb legible on phones without letting it dominate tablets
    // or short landscape windows.
    val orbSize = (screenWidth * 0.70f).coerceIn(
        180.dp,
        (screenHeight * 0.38f).coerceIn(180.dp, 320.dp)
    )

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
                hasRecordAudioPermission = ContextCompat.checkSelfPermission(
                    context, Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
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
                voicePackRefreshKey++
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
                scope.launch {
                    val status = withContext(Dispatchers.IO) { IndicConformerRuntime.status(context.applicationContext, offlineLanguage) }
                    selectedModelStatus = status
                    offlineModelStatus = status.detail
                    if (status.availability == IndicConformerRuntime.Availability.READY) {
                        VoiceForegroundService.startOffline(context, offlineLanguage)
                    } else {
                        android.widget.Toast.makeText(context, status.detail, android.widget.Toast.LENGTH_LONG).show()
                    }
                }
            } else if (hasKey && OnlineAiConsent.isAllowed(context)) {
                VoiceForegroundService.start(context)
            } else {
                scope.launch {
                    val status = withContext(Dispatchers.IO) {
                        IndicConformerRuntime.status(context.applicationContext, offlineLanguage)
                    }
                    selectedModelStatus = status
                    offlineModelStatus = status.detail
                    if (status.availability == IndicConformerRuntime.Availability.READY) {
                        VoiceForegroundService.startOffline(context, offlineLanguage)
                    } else {
                        android.widget.Toast.makeText(context, status.detail, android.widget.Toast.LENGTH_LONG).show()
                    }
                }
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
                .navigationBarsPadding()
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
                        contentDescription = if (isEnglishUi) "Close" else "बंद करें",
                        tint = colors.textPrimary
                    )
                }
            }

            // Center: 70% width 3D Orb & Status
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                if (showOfflinePanel) {
                    LiaOrb3D(
                        state = NovaOrbState.IDLE,
                        size = orbSize * 0.54f,
                        amplitude = 0f,
                        assistantName = appState.assistantName
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "ऑफ़लाइन आवाज़ पहचान • केवल फ़ोन पर",
                        fontFamily = SerifFontFamily,
                        fontStyle = FontStyle.Italic,
                        fontSize = 15.sp,
                        color = colors.textPrimary
                    )
                    if (hasKey) {
                        NovaButton(text = "ऑनलाइन आवाज़ इस्तेमाल करें", onClick = { showOfflinePanel = false }, type = NovaButtonType.TEXT)
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("माइक्रोफोन से बिना इंटरनेट आवाज़ पहचानें", color = colors.textSecondary, fontSize = 12.sp)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        IndicConformerRuntime.Language.entries.forEach { language ->
                            Text(
                                text = language.label,
                                color = if (offlineLanguage == language) colors.accent else colors.textPrimary,
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                    .background(colors.surfaceGlass).clickable(enabled = !isActive && !isDownloadingOfflineModel) {
                                        offlineLanguage = language
                                        offlineModelStatus = "जाँचा जा रहा है…"
                                    }.padding(horizontal = 12.dp, vertical = 10.dp),
                                fontSize = 12.sp
                            )
                        }
                    }
                    Text("पावरी/पोवारी अभी ऑफ़लाइन समर्थित नहीं है। इसके लिए समुदाय से आवाज़ के नमूने और मूल वक्ताओं द्वारा जाँच आवश्यक है।", color = colors.textSecondary, fontSize = 12.sp)
                    val selectedStatus = selectedModelStatus
                    NovaGlassCard {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("हिंदी ऑफ़लाइन आवाज़ डाउनलोड", color = colors.accent, fontSize = 13.sp)
                            Text(
                                "Priyamvada Hindi Piper voice pack • लगभग 67 MB डाउनलोड। यह अलग offline बोलने वाला model है; Gemini API या speech recognition model से अलग है।",
                                color = colors.textSecondary,
                                fontSize = 12.sp
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = allowPriyamvadaPrivateUse,
                                    onCheckedChange = { allowPriyamvadaPrivateUse = it },
                                    enabled = !isDownloadingPriyamvada
                                )
                                Column(Modifier.weight(1f)) {
                                    Text("मैंने license notice पढ़ा है और केवल private, non-commercial evaluation के लिए उपयोग की पुष्टि करता/करती हूँ।", color = colors.textPrimary, fontSize = 12.sp)
                                    Text("ONNX weights की अलग license स्थिति independently verified नहीं है; commercial use या redistribution नहीं।", color = colors.textSecondary, fontSize = 12.sp)
                                }
                            }
                            NovaButton(
                                text = if (isDownloadingPriyamvada) "हिंदी आवाज़ डाउनलोड और इंस्टॉल हो रही है…" else "हिंदी ऑफलाइन आवाज़ डाउनलोड और इंस्टॉल करें",
                                onClick = {
                                    if (!allowPriyamvadaPrivateUse) {
                                        offlineModelStatus = "डाउनलोड से पहले लाइसेंस की पुष्टि करें।"
                                    } else if (!isDownloadingPriyamvada) {
                                        isDownloadingPriyamvada = true
                                        offlineModelStatus = "सुरक्षित डाउनलोड शुरू हो रहा है…"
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
                                                { "हिंदी ऑफलाइन आवाज़ डाउनलोड/इंस्टॉल विफल: " + (it.localizedMessage ?: "अज्ञात त्रुटि") }
                                            )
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
                                ?: OfflineShraddhaVoiceRuntime.Status(false, "स्थानीय voice pack स्थिति उपलब्ध नहीं है।")
                            Text(
                                text = "Local ${voiceLanguage.name.lowercase()} Shraddha voice: ${localVoiceStatus.detail}",
                                color = if (localVoiceStatus.ready) colors.accent else colors.textSecondary,
                                fontSize = 12.sp
                            )
                            NovaButton(
                                text = "IMPORT ${voiceLanguage.name} SHRADDHA VOICE PACK",
                                onClick = {
                                    pendingVoicePackLanguage = voiceLanguage
                                    voicePackLauncher.launch(null)
                                },
                                enabled = !isActive && !isPreviewingShraddhaVoice,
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
                                        val result = withContext(Dispatchers.IO) {
                                            OfflineShraddhaVoiceRuntime.speak(context, sample, voiceLanguage)
                                        }
                                        isPreviewingShraddhaVoice = false
                                        shraddhaVoicePreviewStatus = result.fold(
                                            { "${voiceLanguage.name.lowercase().replaceFirstChar { it.uppercase() }} Shraddha voice sample finished." },
                                            { it.localizedMessage ?: "Voice sample could not be played." }
                                        )
                                    }
                                },
                                enabled = localVoiceStatus.ready && !isActive && !isPreviewingShraddhaVoice,
                                modifier = Modifier.fillMaxWidth(),
                                type = NovaButtonType.SECONDARY
                            )
                        }
                    }
                    NovaButton(
                        text = "OPEN ANDROID SYSTEM TTS VOICE DATA SETTINGS",
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }.onFailure {
                                android.widget.Toast.makeText(
                                    context,
                                    "Android में Text-to-Speech settings खोलकर Hindi offline voice data install करें।",
                                    android.widget.Toast.LENGTH_LONG
                                ).show()
                            }
                        },
                        enabled = !isActive && !isDownloadingOfflineModel && !isPreviewingShraddhaVoice,
                        type = NovaButtonType.SECONDARY
                    )
                    Text(
                        "यह Android का system TTS data installer है; Shraddha/Priyamvada offline model ऊपर वाले download button से install होता है।",
                        color = colors.textSecondary,
                        fontSize = 12.sp
                    )
                    if (shraddhaVoicePreviewStatus.isNotBlank()) {
                        Text(shraddhaVoicePreviewStatus, color = colors.textSecondary, fontSize = 12.sp)
                    }
                    Text(
                        text = offlineModelStatus.ifBlank { selectedStatus.detail },
                        color = if (selectedStatus.availability == IndicConformerRuntime.Availability.READY) colors.accent else colors.textSecondary,
                        fontSize = 12.sp
                    )
                    NovaButton(
                        text = if (isDownloadingOfflineModel) "डाउनलोड हो रहा है: ${offlineLanguage.label} मॉडल…" else "${offlineLanguage.label} मॉडल डाउनलोड / सत्यापित करें",
                        onClick = {
                            val downloadLanguage = offlineLanguage
                            isDownloadingOfflineModel = true
                            offlineModelStatus = "${downloadLanguage.label} मॉडल डाउनलोड हो रहा है और SHA-256 जाँचा जा रहा है…"
                            scope.launch {
                                try {
                                    val result = withContext(Dispatchers.IO) {
                                        runCatching {
                                            IndicConformerRuntime.download(context, downloadLanguage) { progress ->
                                                scope.launch(Dispatchers.Main) {
                                                    offlineModelStatus = "${downloadLanguage.label} मॉडल डाउनलोड हो रहा है • $progress"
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
                                        { it.localizedMessage ?: "मॉडल डाउनलोड सुरक्षित रूप से पूरा नहीं हुआ।" }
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
                        text = if (isActive) "ऑफ़लाइन माइक्रोफ़ोन बंद करें" else "ऑफ़लाइन माइक्रोफ़ोन शुरू करें",
                        onClick = {
                            if (isActive) VoiceForegroundService.stop(context)
                            else if (!hasRecordAudioPermission) {
                                pendingOfflineStart = true
                                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            } else {
                                scope.launch {
                                    val status = withContext(Dispatchers.IO) { IndicConformerRuntime.status(context.applicationContext, offlineLanguage) }
                                    selectedModelStatus = status
                                    offlineModelStatus = status.detail
                                    if (status.availability == IndicConformerRuntime.Availability.READY) {
                                        VoiceForegroundService.startOffline(context, offlineLanguage)
                                    }
                                }
                            }
                        },
                        enabled = isActive || (!isDownloadingOfflineModel && !isPreviewingShraddhaVoice),
                        type = NovaButtonType.PRIMARY
                    )
                    if (offlineTranscript.isNotBlank()) Text("पहचाना गया: $offlineTranscript", color = colors.textPrimary, fontSize = 12.sp)
                    if (offlineBrainResponse.isNotBlank()) {
                        Text(offlineBrainResponse, color = colors.textPrimary, fontSize = 12.sp)
                        Text("लोकल श्रद्धा वॉइस मॉडल वैकल्पिक है; Google या क्लाउड TTS का विकल्प अपने-आप उपयोग नहीं होगा।", color = colors.textSecondary, fontSize = 12.sp)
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
                        text = if (isEnglishUi) "Microphone permission is required" else "माइक्रोफ़ोन की अनुमति आवश्यक है",
                        fontFamily = SerifFontFamily,
                        fontStyle = FontStyle.Italic,
                        fontSize = 18.sp,
                        color = colors.textPrimary
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    NovaButton(
                        text = if (isEnglishUi) "Allow microphone" else "अनुमति दें",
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
                        modifier = Modifier.fillMaxWidth(),
                        fontFamily = SerifFontFamily,
                        fontStyle = FontStyle.Italic,
                        fontSize = if (screenWidth < 360.dp) 18.sp else 20.sp,
                        color = colors.textPrimary,
                        maxLines = 3,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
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

            if (hasRecordAudioPermission && !showOfflinePanel) {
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
                            else if (hasRecordAudioPermission && hasKey && OnlineAiConsent.isAllowed(context)) VoiceForegroundService.start(context)
                            else if (hasRecordAudioPermission) {
                                scope.launch {
                                    val status = withContext(Dispatchers.IO) {
                                        IndicConformerRuntime.status(context.applicationContext, offlineLanguage)
                                    }
                                    selectedModelStatus = status
                                    offlineModelStatus = status.detail
                                    if (status.availability == IndicConformerRuntime.Availability.READY) {
                                        VoiceForegroundService.startOffline(context, offlineLanguage)
                                    } else {
                                        android.widget.Toast.makeText(
                                            context,
                                            status.detail.ifBlank { "Offline Hindi-English speech models could not be prepared automatically." },
                                            android.widget.Toast.LENGTH_LONG
                                        ).show()
                                        // Bundled model provisioning is automatic; do not send users to a hidden download library.
                                    }
                                }
                            }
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
                                !isActive -> if (isEnglishUi) "Turn microphone on" else "माइक्रोफ़ोन चालू करें"
                                state == NovaOrbState.CONNECTING -> if (isEnglishUi) "Cancel voice connection" else "वॉइस कनेक्शन रद्द करें"
                                state == NovaOrbState.ERROR -> if (isEnglishUi) "Stop voice session with an error" else "त्रुटि वाली वॉइस सेवा बंद करें"
                                else -> if (isEnglishUi) "Turn microphone off" else "माइक्रोफ़ोन बंद करें"
                            },
                            tint = if (microphoneReady) colors.accent else colors.textPrimary,
                            modifier = Modifier.size(26.dp)
                        )
                        Text(
                            text = when {
                                !isActive -> if (isEnglishUi) "MICROPHONE OFF · TAP TO TURN ON" else "माइक्रोफ़ोन बंद · चालू करने के लिए दबाएँ"
                                state == NovaOrbState.CONNECTING -> if (isEnglishUi) "CONNECTING · TAP TO CANCEL" else "कनेक्ट हो रहा है · रद्द करने के लिए दबाएँ"
                                state == NovaOrbState.ERROR -> if (isEnglishUi) "VOICE SESSION ERROR · TAP TO STOP" else "वॉइस में त्रुटि · बंद करने के लिए दबाएँ"
                                else -> if (isEnglishUi) "MICROPHONE ON · TAP TO TURN OFF" else "माइक्रोफ़ोन चालू · बंद करने के लिए दबाएँ"
                            },
                            modifier = Modifier.weight(1f),
                            color = colors.textPrimary,
                            fontSize = 12.sp
                        )
                    }
                }

            }
        }
    }
}
