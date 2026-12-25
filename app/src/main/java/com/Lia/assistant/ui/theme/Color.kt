package com.Lia.assistant.ui.theme

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

data class NovaColorScheme(
    val background: Color,
    val backgroundGradientTop: Color,
    val surface: Color,
    val surfaceGlass: Color,
    val surfaceBorder: Color,
    val surfaceRaised: Color,
    val accent: Color,
    val accentSecondary: Color,
    val accentGlow: Color,
    val onAccent: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val success: Color,
    val warning: Color,
    val error: Color,
    val userBubble: Color,
    val assistantBubble: Color,
    val depthShadow: Color,
    val rimLight: Color,
    val lagoon: Color,
    val lotus: Color
)

// Royal midnight, antique gold and emerald palette.
val DarkNovaColors = NovaColorScheme(
    background = Color(0xFF090E1A),
    backgroundGradientTop = Color(0xFF1B2638),
    surface = Color(0xFF141E2D),
    surfaceGlass = Color(0xD91A2937),
    surfaceBorder = Color(0x66D6B36A),
    surfaceRaised = Color(0xFF202E3D),
    accent = Color(0xFFD6B36A),
    accentSecondary = Color(0xFF62C6A5),
    accentGlow = Color(0x55D6B36A),
    onAccent = Color(0xFF17140D),
    textPrimary = Color(0xFFF7F1E5),
    textSecondary = Color(0xFFB7C1C6),
    textTertiary = Color(0xFF82929A),
    success = Color(0xFF69C99D),
    warning = Color(0xFFE9B86C),
    error = Color(0xFFE97878),
    userBubble = Color(0xFF293A49),
    assistantBubble = Color(0xFF172535),
    depthShadow = Color(0x99000000),
    rimLight = Color(0x55E0C27A),
    lagoon = Color(0xFF62C6A5),
    lotus = Color(0xFFD6B36A)
)

// Warm ivory surfaces with deep emerald and antique-gold accents.
val LightNovaColors = NovaColorScheme(
    background = Color(0xFFF5F0E6),
    backgroundGradientTop = Color(0xFFE9DEC8),
    surface = Color(0xFFFFFCF5),
    surfaceGlass = Color(0xF2FFFCF5),
    surfaceBorder = Color(0x44A77A40),
    surfaceRaised = Color(0xFFEFE6D4),
    accent = Color(0xFF9B6F26),
    accentSecondary = Color(0xFF176B53),
    accentGlow = Color(0x339B6F26),
    onAccent = Color(0xFFFFFDF7),
    textPrimary = Color(0xFF25251F),
    textSecondary = Color(0xFF625F55),
    textTertiary = Color(0xFF686256),
    success = Color(0xFF287A57),
    warning = Color(0xFF9A681F),
    error = Color(0xFFB74747),
    userBubble = Color(0xFFE8DCC3),
    assistantBubble = Color(0xFFFFFCF5),
    depthShadow = Color(0x1F302719),
    rimLight = Color(0x99FFFFFF),
    lagoon = Color(0xFF1B806B),
    lotus = Color(0xFFA77A30)
)

val LiaReferenceColors = LightNovaColors
val LocalNovaColors = staticCompositionLocalOf { DarkNovaColors }
val LocalNovaReducedMotion = staticCompositionLocalOf { false }
