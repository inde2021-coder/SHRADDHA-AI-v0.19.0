package com.Lia.assistant.ui.screens.debug
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.Lia.assistant.ui.components.NovaGlassCard
import com.Lia.assistant.ui.theme.LocalNovaColors
import com.Lia.assistant.ui.theme.nightSky
import com.Lia.assistant.voice.VoiceLatencyTracker
import com.Lia.assistant.voice.VoiceSessionManager
import androidx.compose.foundation.layout.navigationBarsPadding

@Composable
fun DebugScreen(
    navController: NavController,
    modifier: Modifier = Modifier
) {
    val colors = LocalNovaColors.current
    val isEnglishUi = LocalContext.current.resources.configuration.locales[0].language == "en"

    val state by VoiceSessionManager.state.collectAsState()
    val personality by VoiceSessionManager.currentPersonality.collectAsState()
    val configuredLang by VoiceSessionManager.currentLanguage.collectAsState()
    val detectedLang by VoiceSessionManager.detectedLanguage.collectAsState()
    val vadActive by VoiceSessionManager.vadActive.collectAsState()
    val muted by VoiceSessionManager.muted.collectAsState()
    val reconnectCount by VoiceLatencyTracker.reconnectCount.collectAsState()
    val lastLatency by VoiceLatencyTracker.lastTurnLatencyMs.collectAsState()

    Column(
        modifier = modifier
            .fillMaxSize()
            .nightSky()
            .navigationBarsPadding().verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { navController.popBackStack() }) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = if (isEnglishUi) "Back" else "वापस",
                    tint = colors.textPrimary
                )
            }
            Text(
                text = if (isEnglishUi) "Voice system diagnostics" else "वॉइस सिस्टम जाँच",
                style = androidx.compose.material3.MaterialTheme.typography.titleLarge,
                color = colors.textPrimary,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        NovaGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                DebugRow(if (isEnglishUi) "Live connection status" else "लाइव कनेक्शन स्थिति", state.name)
                DebugRow(if (isEnglishUi) "Active personality" else "सक्रिय व्यक्तित्व", personality.displayName)
                DebugRow(if (isEnglishUi) "Selected language" else "चुनी गई भाषा", configuredLang.displayName)
                DebugRow(if (isEnglishUi) "Detected speech language" else "पहचानी गई बोली की भाषा", detectedLang)
                DebugRow(if (isEnglishUi) "Voice activity detection (VAD)" else "आवाज़ पहचान (VAD)", if (vadActive) { if (isEnglishUi) "Active" else "सक्रिय" } else { if (isEnglishUi) "Inactive" else "निष्क्रिय" })
                DebugRow(if (isEnglishUi) "Microphone status" else "माइक्रोफ़ोन स्थिति", if (muted) { if (isEnglishUi) "Muted" else "म्यूट" } else { if (isEnglishUi) "Unmuted" else "अनम्यूट" })
                DebugRow(if (isEnglishUi) "Last response latency" else "पिछले जवाब की देरी", "$lastLatency ms")
                DebugRow(if (isEnglishUi) "Session reconnections" else "सेशन दोबारा कनेक्शन", "$reconnectCount")
            }
        }
    }
}

@Composable
private fun DebugRow(label: String, value: String) {
    val colors = LocalNovaColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, fontSize = 13.sp, color = colors.textSecondary, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(text = value, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = colors.accent, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.End, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
