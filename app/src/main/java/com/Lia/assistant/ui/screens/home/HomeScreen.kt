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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import com.Lia.assistant.voice.VoiceSessionManager
import com.Lia.assistant.voice.NovaOrbState
import `in`.shraddha.ai.R

private val HeroBorder = Color(0xFF55418C)
private val HeroGlow = Color(0xFF9B6DFF)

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
        NovaOrbState.SPEAKING -> "बोल रही हूँ"
        else -> "आपके साथ"
    }

    Column(
        modifier = modifier.fillMaxSize().nightSky()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 96.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Image(
                painter = androidx.compose.ui.res.painterResource(R.drawable.ic_launcher_foreground),
                contentDescription = "Shraddha AI",
                modifier = Modifier.size(42.dp),
                contentScale = ContentScale.Fit
            )
            Column(Modifier.padding(start = 10.dp)) {
                Text(assistantName, color = colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(colors.success))
                    Text("  $status", color = colors.textSecondary, fontSize = 11.sp)
                }
            }
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(colors.surfaceGlass)
                    .clickable { navController.navigate("settings") },
                contentAlignment = Alignment.Center
            ) {
                Text("⚙", color = colors.textPrimary, fontSize = 21.sp)
            }
        }

        // One consistent holographic hero surface, matching the Shraddha neon reference.
        Box(
            Modifier.fillMaxWidth().height(300.dp)
                .clip(RoundedCornerShape(30.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFF111329), Color(0xFF211944), Color(0xFF101A31))
                    )
                )
                .border(1.dp, HeroBorder, RoundedCornerShape(30.dp)),
            contentAlignment = Alignment.Center
        ) {
            Box(
                Modifier.size(250.dp).clip(CircleShape)
                    .border(1.dp, HeroGlow.copy(alpha = 0.45f), CircleShape)
                    .padding(10.dp)
                    .border(1.dp, Color(0xFF4D9DFF).copy(alpha = 0.35f), CircleShape)
            )
            Box(
                Modifier.size(210.dp).clip(CircleShape)
                    .background(Brush.radialGradient(listOf(Color(0x553D72FF), Color(0x00211A48))))
            )
            Image(
                painter = androidx.compose.ui.res.painterResource(R.drawable.shraddha_ai_avatar),
                contentDescription = "$assistantName holographic assistant",
                modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 18.dp),
                contentScale = ContentScale.Fit
            )
            Box(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp)
                    .size(66.dp).clip(CircleShape)
                    .background(Brush.radialGradient(listOf(Color(0xFFF7F1FF), Color(0xFFB99AFF), Color(0xFF5A3AA8))))
                    .border(1.dp, Color(0xFFE1D0FF), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                LiaOrb3D(
                    state = orbState,
                    size = 62.dp,
                    amplitude = amplitude,
                    style = orbTheme.style,
                    assistantName = assistantName
                )
            }
        }

        Text(
            status,
            color = colors.textPrimary,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 12.dp, bottom = 12.dp)
        )

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            HomeAction(
                modifier = Modifier.weight(1f),
                symbol = "🎙",
                label = "बोलें",
                onClick = { navController.navigate("voice") }
            )
            HomeAction(
                modifier = Modifier.weight(1f),
                symbol = "⌨",
                label = "लिखें",
                onClick = { navController.navigate("chat") }
            )
        }

        Text(
            "आपके AI टूल्स",
            color = colors.textPrimary,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 10.dp)
        )

        val features = listOf(
            Triple("🎓", "Learn", "expert_studio"),
            Triple("🧠", "Experts", "agent_council"),
            Triple("📱", "Devices", "device_center"),
            Triple("📁", "Projects", "project_lab"),
            Triple("⌂", "Smart Home", "smart_home"),
            Triple("👁", "Vision", "visual_lens"),
            Triple("☎", "Calls", "communication_hub"),
            Triple("🧑", "Memory", "people_memory"),
            Triple("⚡", "Quick Actions", "quick_actions"),
            Triple("✦", "Create", "app_builder"),
            Triple("⌘", "Workbench", "engineering_workbench"),
            Triple("🔒", "Privacy", "privacy")
        )
        features.chunked(3).forEach { rowItems ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                rowItems.forEach { item ->
                    FeatureTile(
                        modifier = Modifier.weight(1f),
                        symbol = item.first,
                        label = item.second,
                        onClick = { navController.navigate(item.third) }
                    )
                }
                repeat(3 - rowItems.size) { Spacer(Modifier.weight(1f)) }
            }
            Spacer(Modifier.height(10.dp))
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

@Composable
private fun FeatureTile(modifier: Modifier = Modifier, symbol: String, label: String, onClick: () -> Unit) {
    val colors = LocalNovaColors.current
    Column(
        modifier.height(92.dp).clip(RoundedCornerShape(18.dp))
            .background(colors.surfaceGlass)
            .border(1.dp, HeroBorder.copy(alpha = 0.7f), RoundedCornerShape(18.dp))
            .clickable(onClick = onClick).padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(symbol, fontSize = 25.sp)
        Text(label, color = colors.textPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 5.dp))
    }
}
