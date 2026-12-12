package com.Lia.assistant.ui.screens.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.Lia.assistant.data.NovaAppState
import com.Lia.assistant.ui.fx.LiaOrb3D
import com.Lia.assistant.ui.fx.rememberDailyOrbTheme
import com.Lia.assistant.ui.theme.LocalNovaColors
import com.Lia.assistant.ui.theme.nightSky
import com.Lia.assistant.voice.NovaOrbState
import com.Lia.assistant.voice.VoiceSessionManager
import `in`.shraddha.ai.R

private val HeroBorder = Color(0xFF55418C)
private val HeroGlow = Color(0xFF9B6DFF)

/**
 * Voice-first home: the assistant is the product surface. Feature destinations remain
 * reachable through voice intents and their existing deep links, not a grid of screens.
 */
@Composable
fun HomeScreen(navController: NavController, appState: NovaAppState, modifier: Modifier = Modifier) {
    val colors = LocalNovaColors.current
    val orbState by VoiceSessionManager.state.collectAsState()
    val amplitude by VoiceSessionManager.amplitude.collectAsState()
    val assistantName = appState.assistantName.ifBlank { "Shraddha AI" }
    val orbTheme = rememberDailyOrbTheme()
    val status = when (orbState) {
        NovaOrbState.LISTENING -> "सुन रही हूँ"
        NovaOrbState.THINKING -> "सोच रही हूँ"
        NovaOrbState.SPEAKING -> "जवाब दे रही हूँ"
        else -> "आपकी सहायक तैयार है"
    }

    Column(
        modifier = modifier.fillMaxSize().nightSky().padding(horizontal = 20.dp).padding(bottom = 28.dp).verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Image(
                painter = androidx.compose.ui.res.painterResource(R.drawable.ic_launcher_foreground),
                contentDescription = assistantName,
                modifier = Modifier.size(42.dp),
                contentScale = ContentScale.Fit
            )
            Column(Modifier.padding(start = 10.dp)) {
                Text(assistantName, color = colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text("VOICE • ALL-IN-ONE ASSISTANT", color = colors.textSecondary, fontSize = 9.sp, letterSpacing = 1.sp)
            }
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(colors.surfaceGlass)
                    .border(1.dp, HeroBorder, CircleShape)
                    .clickable { navController.navigate("settings") },
                contentAlignment = Alignment.Center
            ) {
                Text("⚙", color = colors.textPrimary, fontSize = 22.sp)
            }
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.fillMaxWidth().height(320.dp)
                    .clip(RoundedCornerShape(30.dp))
                    .background(Brush.verticalGradient(listOf(Color(0xFF111329), Color(0xFF211944), Color(0xFF101A31))))
                    .border(1.dp, HeroBorder, RoundedCornerShape(30.dp)),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier.size(258.dp).clip(CircleShape)
                        .border(1.dp, HeroGlow.copy(alpha = 0.45f), CircleShape).padding(10.dp)
                        .border(1.dp, Color(0xFF4D9DFF).copy(alpha = 0.35f), CircleShape)
                )
                Image(
                    painter = androidx.compose.ui.res.painterResource(R.drawable.shraddha_ai_avatar),
                    contentDescription = "$assistantName assistant",
                    modifier = Modifier.fillMaxSize().padding(20.dp),
                    contentScale = ContentScale.Fit
                )
                Box(
                    Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp)
                        .size(70.dp).clip(CircleShape)
                        .background(Brush.radialGradient(listOf(Color(0xFFF7F1FF), Color(0xFFB99AFF), Color(0xFF5A3AA8))))
                        .border(1.dp, Color(0xFFE1D0FF), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    LiaOrb3D(state = orbState, size = 66.dp, amplitude = amplitude, style = orbTheme.style, assistantName = assistantName)
                }
            }
            Text(status, color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 18.dp))
            Text("मोबाइल या PC का काम बोलकर बताइए", color = colors.textSecondary, fontSize = 13.sp,
                modifier = Modifier.padding(top = 6.dp))
        }

        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            HomeAction(
                modifier = Modifier.fillMaxWidth(),
                symbol = "🎙",
                label = "बोलकर कमांड दें",
                onClick = { navController.navigate("voice") }
            )
            HomeAction(
                modifier = Modifier.fillMaxWidth(),
                symbol = "⌨",
                label = "टेक्स्ट कमांड",
                onClick = { navController.navigate("chat") }
            )
            HomeAction(
                modifier = Modifier.fillMaxWidth(),
                symbol = "🧠",
                label = "AI एजेंट वर्कस्पेस",
                onClick = { navController.navigate("agent_council") }
            )
            HomeAction(
                modifier = Modifier.fillMaxWidth(),
                symbol = "📚",
                label = "AI लाइब्रेरी डाउनलोड",
                onClick = { navController.navigate("plugins") }
            )
            Text(
                "डिवाइस कंट्रोल और ऑटोमेशन उपलब्ध अनुमतियों के अनुसार काम करेंगे।",
                color = colors.textSecondary,
                fontSize = 10.sp,
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
        }
    }
}

@Composable
private fun HomeAction(modifier: Modifier = Modifier, symbol: String, label: String, onClick: () -> Unit) {
    Row(
        modifier.height(58.dp).clip(RoundedCornerShape(20.dp))
            .background(Brush.horizontalGradient(listOf(Color(0xFF4D38A1), Color(0xFF245A9B))))
            .border(1.dp, HeroGlow.copy(alpha = 0.45f), RoundedCornerShape(20.dp))
            .clickable(onClick = onClick).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Text(symbol, fontSize = 20.sp)
        Text(label, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 8.dp))
    }
}
