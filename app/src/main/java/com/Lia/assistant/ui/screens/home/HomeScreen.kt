package com.Lia.assistant.ui.screens.home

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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Translate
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
import androidx.compose.ui.text.style.TextAlign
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

/** Minimal voice-first home, matching the supplied Shraddha AI neon holographic reference. */
@Composable
fun HomeScreen(navController: NavController, appState: NovaAppState, modifier: Modifier = Modifier) {
    val colors = LocalNovaColors.current
    val orbState by VoiceSessionManager.state.collectAsState()
    val assistantName = appState.assistantName.ifBlank { "Shraddha AI" }
    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    val screenHeight = LocalConfiguration.current.screenHeightDp.dp
    val compactLayout = screenWidth < 380.dp
    val compactHeight = screenHeight < 700.dp
    // Reserve a square visual area for the orb; quick actions remain below it.
    // The parent scrolls on short screens instead of clipping the hero.
    val orbDiameter = (screenWidth - 64.dp).coerceIn(210.dp, 320.dp)
    val heroHeight = orbDiameter + 112.dp
    val activeGlow = when (orbState) {
        NovaOrbState.LISTENING -> colors.success
        NovaOrbState.THINKING -> colors.accent
        NovaOrbState.SPEAKING -> colors.accentSecondary
        NovaOrbState.ERROR -> colors.error
        else -> colors.accentSecondary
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
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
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
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 10.dp)
            )
            Box(
                Modifier.size(42.dp).clip(CircleShape)
                    .background(colors.surfaceRaised)
                    .border(1.dp, colors.accent.copy(alpha = 0.65f), CircleShape)
                    .clickable { navController.navigate("settings") },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Settings, contentDescription = "सेटिंग्स", tint = colors.textPrimary, modifier = Modifier.size(22.dp))
            }
        }

        Box(
            modifier = Modifier.fillMaxWidth().height(heroHeight)
                .clip(RoundedCornerShape(30.dp))
                .background(
                    Brush.radialGradient(
                        colors = listOf(colors.surfaceRaised, colors.surface, colors.background)
                    )
                )
                .border(1.dp, colors.accent.copy(alpha = 0.58f), RoundedCornerShape(30.dp)),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(
                    modifier = Modifier.size(orbDiameter),
                    contentAlignment = Alignment.Center
                ) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(Modifier.fillMaxSize().padding(4.dp)) {
                        val stroke = 2.dp.toPx()
                        drawCircle(activeGlow.copy(alpha = 0.16f), style = Stroke(stroke * 3f))
                        drawCircle(colors.accentSecondary.copy(alpha = 0.18f), style = Stroke(stroke))
                        drawArc(
                            color = colors.accent.copy(alpha = 0.92f),
                            startAngle = ringRotation,
                            sweepAngle = 235f,
                            useCenter = false,
                            style = Stroke(stroke * 1.8f)
                        )
                        drawArc(
                            color = colors.accentSecondary.copy(alpha = 0.92f),
                            startAngle = reverseRotation,
                            sweepAngle = 115f,
                            useCenter = false,
                            style = Stroke(stroke * 1.7f)
                        )
                    }
                    AssistantAvatarMedia(
                        uri = appState.assistantAvatarUri,
                        fallbackRes = R.drawable.shraddha_ai_avatar,
                        contentDescription = "$assistantName होलोग्राफिक अवतार",
                        modifier = Modifier
                            .size(orbDiameter * 0.74f)
                            .padding(4.dp)
                            .clip(CircleShape)
                    )
                }

                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    HomeAction(
                        modifier = Modifier.weight(1f).heightIn(min = 76.dp),
                        icon = Icons.Default.Mic,
                        label = "बोलें",
                        active = orbState == NovaOrbState.LISTENING,
                        onClick = { navController.navigate("voice") }
                    )
                    HomeAction(
                        modifier = Modifier.weight(1f).heightIn(min = 76.dp),
                        icon = Icons.Default.Keyboard,
                        label = "लिखें",
                        active = false,
                        onClick = { navController.navigate("chat") }
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(activeGlow))
            Spacer(Modifier.width(8.dp))
            Text(
                text = when (orbState) {
                    NovaOrbState.LISTENING -> "सुन रही हूँ"
                    NovaOrbState.THINKING -> "सोच रही हूँ"
                    NovaOrbState.SPEAKING -> "जवाब दे रही हूँ"
                    NovaOrbState.ERROR -> "कनेक्शन में समस्या"
                    else -> "आपकी सहायता के लिए तैयार"
                },
                color = colors.textSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                textAlign = TextAlign.Center
            )
        }

        Text(
            text = "शुरू करें",
            color = colors.accent,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.fillMaxWidth().padding(start = 6.dp, top = 4.dp)
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            HomeAction(
                modifier = Modifier.weight(1f).height(74.dp),
                icon = Icons.Default.CameraAlt,
                label = "कैमरे से पूछें",
                active = false,
                onClick = { navController.navigate("visual_lens") }
            )
            HomeAction(
                modifier = Modifier.weight(1f).height(74.dp),
                icon = Icons.Default.Devices,
                label = "फोन से PC चलाएँ",
                active = false,
                onClick = { navController.navigate("device_center") }
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            HomeAction(
                modifier = Modifier.weight(1f).height(64.dp),
                icon = Icons.Default.Translate,
                label = "ऑफ़लाइन अनुवाद",
                active = false,
                onClick = { navController.navigate("offline_translation") }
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
    val colors = LocalNovaColors.current
    val borderColor = if (active) colors.success else colors.accent.copy(alpha = 0.72f)
    Column(
        modifier = modifier.clip(RoundedCornerShape(20.dp))
            .background(
                Brush.verticalGradient(
                    listOf(colors.surfaceRaised, colors.surface)
                )
            )
            .border(1.dp, borderColor, RoundedCornerShape(20.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(icon, contentDescription = label, tint = if (active) colors.success else colors.accentSecondary, modifier = Modifier.size(30.dp))
        Spacer(Modifier.height(8.dp))
        Text(label, color = colors.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
    }
}
