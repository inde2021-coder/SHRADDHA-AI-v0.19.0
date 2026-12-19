package com.Lia.assistant.ui.screens.home

import androidx.media3.common.util.UnstableApi

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.Lia.assistant.data.NovaAppState
import com.Lia.assistant.ui.components.AssistantAvatarMedia
import com.Lia.assistant.ui.theme.LocalNovaColors
import com.Lia.assistant.ui.theme.nightSky
import com.Lia.assistant.voice.NovaOrbState
import com.Lia.assistant.voice.VoiceSessionManager
import `in`.shraddha.ai.R

private val HeroBorder = Color(0xFF315CBA)
private val PurpleGlow = Color(0xFFB56BFF)
private val BlueGlow = Color(0xFF38D9FF)

/** Minimal voice-first home, matching the supplied Shraddha AI neon holographic reference. */
@UnstableApi
@Composable
fun HomeScreen(navController: NavController, appState: NovaAppState, modifier: Modifier = Modifier) {
    val colors = LocalNovaColors.current
    val orbState by VoiceSessionManager.state.collectAsState()
    val assistantName = appState.assistantName.ifBlank { "Shraddha AI" }
    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    val screenHeight = LocalConfiguration.current.screenHeightDp.dp
    val compactLayout = screenWidth < 380.dp
    val shortDisplay = screenHeight < 680.dp
    val heroHeight = (screenHeight * if (shortDisplay) 0.34f else 0.40f)
        .coerceIn(220.dp, 350.dp)
    val actionWidth = if (compactLayout) 58.dp else 66.dp
    val activeGlow = when (orbState) {
        NovaOrbState.LISTENING -> Color(0xFF55F0E1)
        NovaOrbState.THINKING -> PurpleGlow
        NovaOrbState.SPEAKING -> BlueGlow
        NovaOrbState.ERROR -> Color(0xFFFF6868)
        else -> BlueGlow
    }
    val ringTransition = rememberInfiniteTransition(label = "shraddha-home-rings")
    val ringRotation by ringTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(12_000, easing = LinearEasing)),
        label = "shraddha-home-ring-rotation"
    )
    val reverseRotation by ringTransition.animateFloat(
        initialValue = 360f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(tween(17_000, easing = LinearEasing)),
        label = "shraddha-home-ring-reverse"
    )

    Column(
        modifier = modifier.fillMaxSize().nightSky()
            .padding(horizontal = 14.dp)
            .padding(bottom = 10.dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Image(
                painter = androidx.compose.ui.res.painterResource(R.drawable.ic_launcher_foreground),
                contentDescription = assistantName,
                modifier = Modifier.size(40.dp),
                contentScale = ContentScale.Fit
            )
            Text(
                text = assistantName,
                color = colors.textPrimary,
                fontSize = if (compactLayout) 19.sp else 22.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f).padding(start = 10.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.size(42.dp).clip(CircleShape)
                    .background(Color(0xFF121C3B).copy(alpha = 0.88f))
                    .border(1.dp, PurpleGlow.copy(alpha = 0.75f), CircleShape)
                    .clickable { navController.navigate("settings") },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Settings, contentDescription = "Settings", tint = colors.textPrimary, modifier = Modifier.size(22.dp))
            }
        }

        Box(
            modifier = Modifier.fillMaxWidth().height(heroHeight)
                .clip(RoundedCornerShape(30.dp))
                .background(
                    Brush.radialGradient(
                        colors = listOf(Color(0xFF15285C), Color(0xFF0B1430), Color(0xFF050A19))
                    )
                )
                .border(1.dp, HeroBorder.copy(alpha = 0.7f), RoundedCornerShape(30.dp)),
            contentAlignment = Alignment.Center
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                HomeAction(
                    modifier = Modifier.width(actionWidth).height(86.dp),
                    icon = Icons.Default.Mic,
                    label = "Speak",
                    active = orbState == NovaOrbState.LISTENING,
                    onClick = { navController.navigate("voice") }
                )

                Box(
                    modifier = Modifier.weight(1f).height(heroHeight - 30.dp).padding(horizontal = 2.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(Modifier.fillMaxSize().padding(4.dp)) {
                        val stroke = 2.dp.toPx()
                        drawCircle(activeGlow.copy(alpha = 0.16f), style = Stroke(stroke * 3f))
                        drawCircle(Color(0xFF477BFF).copy(alpha = 0.22f), style = Stroke(stroke))
                        drawArc(
                            color = PurpleGlow.copy(alpha = 0.95f),
                            startAngle = ringRotation,
                            sweepAngle = 235f,
                            useCenter = false,
                            style = Stroke(stroke * 1.8f)
                        )
                        drawArc(
                            color = BlueGlow.copy(alpha = 0.95f),
                            startAngle = reverseRotation,
                            sweepAngle = 115f,
                            useCenter = false,
                            style = Stroke(stroke * 1.7f)
                        )
                    }
                    AssistantAvatarMedia(
                        uri = appState.assistantAvatarUri,
                        fallbackRes = R.drawable.shraddha_ai_avatar,
                        contentDescription = "$assistantName holographic avatar",
                        modifier = Modifier.fillMaxSize().padding(if (compactLayout) 9.dp else 13.dp)
                    )
                }

                HomeAction(
                    modifier = Modifier.width(66.dp).height(92.dp),
                    icon = Icons.Default.Keyboard,
                    label = "Type",
                    active = false,
                    onClick = { navController.navigate("chat") }
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(activeGlow))
            Text(
                text = when (orbState) {
                    NovaOrbState.LISTENING -> " सुन रही हूँ"
                    NovaOrbState.THINKING -> " सोच रही हूँ"
                    NovaOrbState.SPEAKING -> " जवाब दे रही हूँ"
                    NovaOrbState.ERROR -> " कनेक्शन में समस्या"
                    else -> " आपकी सहायता के लिए तैयार"
                },
                color = colors.textSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun HomeAction(
    modifier: Modifier = Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit
) {
    val borderColor = if (active) Color(0xFF57F0E4) else PurpleGlow.copy(alpha = 0.82f)
    Column(
        modifier = modifier.clip(RoundedCornerShape(20.dp))
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF25205B).copy(alpha = 0.96f), Color(0xFF0E1B43).copy(alpha = 0.96f))
                )
            )
            .border(1.dp, borderColor, RoundedCornerShape(20.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(icon, contentDescription = label, tint = if (active) Color(0xFF72FFF0) else Color(0xFF68DFFF), modifier = Modifier.size(30.dp))
        Spacer(Modifier.height(8.dp))
        Text(label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}
