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
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.Lia.assistant.data.LanguagePreference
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
    val context = LocalContext.current
    val isEnglishUi = context.resources.configuration.locales[0].language == "en"
    var showLanguageDialog by remember { mutableStateOf(false) }
    val orbState by VoiceSessionManager.state.collectAsState()
    val assistantName = appState.assistantName.ifBlank { "Shraddha AI" }
    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    val screenHeight = LocalConfiguration.current.screenHeightDp.dp
    val compactLayout = screenWidth < 380.dp
    val compactHeight = screenHeight < 700.dp
    // Keep the holographic hero proportional on short phones instead of forcing
    // a tall minimum that pushes the useful controls below the first viewport.
    val heroHeight = (screenHeight * if (compactHeight) 0.38f else 0.42f)
        .coerceIn(if (compactHeight) 220.dp else 250.dp, 300.dp)
    val actionWidth = if (compactLayout) 58.dp else 66.dp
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
            .verticalScroll(rememberScrollState())
            .padding(bottom = 16.dp),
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
                Icon(Icons.Default.Settings, contentDescription = if (isEnglishUi) "Settings" else "सेटिंग्स", tint = colors.textPrimary, modifier = Modifier.size(22.dp))
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.clip(RoundedCornerShape(18.dp))
                    .background(colors.surfaceRaised)
                    .border(1.dp, colors.accent.copy(alpha = 0.55f), RoundedCornerShape(18.dp))
                    .clickable(role = Role.Button) { showLanguageDialog = true }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Translate, contentDescription = if (isEnglishUi) "Change app language" else "भाषा बदलें", tint = colors.accentSecondary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(7.dp))
                Text("${if (isEnglishUi) "Language" else "भाषा"}: ${appState.language.displayName}", color = colors.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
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
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                HomeAction(
                    modifier = Modifier.width(actionWidth).height(86.dp),
                    icon = Icons.Default.Mic,
                    label = if (isEnglishUi) "Speak" else "बोलें",
                    active = orbState == NovaOrbState.LISTENING,
                    onClick = { navController.navigate("voice") }
                )

                BoxWithConstraints(
                    modifier = Modifier.weight(1f).height(heroHeight - 30.dp).padding(horizontal = 2.dp),
                    contentAlignment = Alignment.Center
                ) {
                    val heroCircleSize = minOf(maxWidth, maxHeight).coerceAtLeast(1.dp)
                    Box(Modifier.size(heroCircleSize), contentAlignment = Alignment.Center) {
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
                        contentDescription = if (isEnglishUi) "$assistantName holographic avatar" else "$assistantName होलोग्राफिक अवतार",
                        modifier = Modifier
                             .size((heroCircleSize - 20.dp).coerceAtLeast(1.dp))
                            .clip(CircleShape),
                        // Preserve the complete portrait inside the circular frame.
                        fillFrame = false
                    )
                    }
                }

                HomeAction(
                    modifier = Modifier.width(actionWidth).height(86.dp),
                    icon = Icons.Default.Keyboard,
                    label = if (isEnglishUi) "Type" else "लिखें",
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
            Spacer(Modifier.width(8.dp))
            Text(
                text = when (orbState) {
                    NovaOrbState.LISTENING -> if (isEnglishUi) "Listening" else "सुन रही हूँ"
                    NovaOrbState.THINKING -> if (isEnglishUi) "Thinking" else "सोच रही हूँ"
                    NovaOrbState.SPEAKING -> if (isEnglishUi) "Replying" else "जवाब दे रही हूँ"
                    NovaOrbState.ERROR -> if (isEnglishUi) "Connection problem" else "कनेक्शन में समस्या"
                    else -> if (isEnglishUi) "Ready to help" else "आपकी सहायता के लिए तैयार"
                },
                color = colors.textSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                textAlign = TextAlign.Center
            )
        }

        Text(
            text = if (isEnglishUi) "Get started" else "शुरू करें",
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
                modifier = Modifier.weight(1f).height(82.dp),
                icon = Icons.Default.CameraAlt,
                label = if (isEnglishUi) "Ask with camera" else "कैमरे से पूछें",
                active = false,
                onClick = { navController.navigate("visual_lens") }
            )
            HomeAction(
                modifier = Modifier.weight(1f).height(82.dp),
                icon = Icons.Default.Devices,
                label = if (isEnglishUi) "Control PC from phone" else "फोन से PC चलाएँ",
                active = false,
                onClick = { navController.navigate("device_center") }
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            HomeAction(
                modifier = Modifier.weight(1f).height(72.dp),
                icon = Icons.Default.Translate,
                label = if (isEnglishUi) "Offline translation" else "ऑफ़लाइन अनुवाद",
                active = false,
                onClick = { navController.navigate("offline_translation") }
            )
        }
    }

    if (showLanguageDialog) {
        val languageOptions = listOf(
            LanguagePreference.HINDI,
            LanguagePreference.ENGLISH
        )
        AlertDialog(
            onDismissRequest = { showLanguageDialog = false },
            title = { Text(if (isEnglishUi) "Choose app language" else "ऐप की भाषा चुनें", color = colors.textPrimary) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    languageOptions.forEach { language ->
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(role = Role.RadioButton) {
                                    if (appState.applyLanguage(context, language)) {
                                        showLanguageDialog = false
                                        (context as? android.app.Activity)?.recreate()
                                    } else {
                                        android.widget.Toast.makeText(
                                            context,
                                            if (isEnglishUi) "Could not save the app language. Please try again." else "ऐप की भाषा save नहीं हो सकी। कृपया दोबारा प्रयास करें।",
                                            android.widget.Toast.LENGTH_LONG
                                        ).show()
                                    }
                                }
                                .padding(vertical = 5.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = appState.language == language,
                                onClick = {
                                    if (appState.applyLanguage(context, language)) {
                                        showLanguageDialog = false
                                        (context as? android.app.Activity)?.recreate()
                                    } else {
                                        android.widget.Toast.makeText(
                                            context,
                                            "Could not save the app language. Please try again.",
                                            android.widget.Toast.LENGTH_LONG
                                        ).show()
                                    }
                                }
                            )
                            Column(modifier = Modifier.weight(1f).padding(start = 8.dp)) {
                                Text(if (language == LanguagePreference.ENGLISH) "English" else "हिन्दी", color = colors.textPrimary, fontWeight = FontWeight.SemiBold)
                                Text(if (isEnglishUi) { if (language == LanguagePreference.ENGLISH) "Use English for the app interface" else "Use Hindi for the app interface" } else { if (language == LanguagePreference.ENGLISH) "ऐप इंटरफ़ेस अंग्रेज़ी में रखें" else "ऐप इंटरफ़ेस हिन्दी में रखें" }, color = colors.textSecondary, fontSize = 11.sp)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Text(
                    if (isEnglishUi) "Close" else "बंद करें",
                    modifier = Modifier.clickable { showLanguageDialog = false }.padding(12.dp),
                    color = colors.accent
                )
            },
            containerColor = colors.surfaceRaised
        )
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
