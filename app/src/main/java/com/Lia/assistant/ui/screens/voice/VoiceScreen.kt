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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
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
    val scope = rememberCoroutineScope()
    var offlineLanguage by remember { mutableStateOf(IndicConformerRuntime.Language.HINDI) }
    var selectedModelStatus by remember { mutableStateOf(IndicConformerRuntime.Status(offlineLanguage, IndicConformerRuntime.Availability.MODEL_MISSING, "Offline model status जाँचा जा रहा है…")) }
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

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        hasRecordAudioPermission = isGranted
        if (isGranted) {
            if (hasKey && OnlineAiConsent.isAllowed(context)) {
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
                if (!hasRecordAudioPermission) {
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

            if (hasRecordAudioPermission) {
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
