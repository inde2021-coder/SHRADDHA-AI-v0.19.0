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

// Canonical Shraddha Premium Glass palette: midnight navy, deep teal and cyan.
val DarkNovaColors = NovaColorScheme(
    background = Color(0xFF070B14),
    backgroundGradientTop = Color(0xFF0C202D),
    surface = Color(0xFF102B37),
    surfaceGlass = Color(0xD90C202D),
    surfaceBorder = Color(0x6678D6E8),
    surfaceRaised = Color(0xFF173540),
    accent = Color(0xFF68E7EA),
    accentSecondary = Color(0xFF8CE8E7),
    accentGlow = Color(0x5568E7EA),
    onAccent = Color(0xFF06151A),
    textPrimary = Color(0xFFF2FBFC),
    textSecondary = Color(0xFFB7CED2),
    textTertiary = Color(0xFF7F9AA1),
    success = Color(0xFF69E7C0),
    warning = Color(0xFFF0C779),
    error = Color(0xFFF28C8C),
    userBubble = Color(0xFF153744),
    assistantBubble = Color(0xFF0C2631),
    depthShadow = Color(0x99000000),
    rimLight = Color(0x6678D6E8),
    lagoon = Color(0xFF8CE8E7),
    lotus = Color(0xFF68E7EA)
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
    textTertiary = Color(0xFF8D8779),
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
