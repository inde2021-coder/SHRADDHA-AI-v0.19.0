package com.Lia.assistant.ui.theme

import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

val LocalBottomBarInset = compositionLocalOf { 80.dp }

@Composable
fun Modifier.nightSky(): Modifier {
    val colors = LocalNovaColors.current
    return this.drawBehind {
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(colors.backgroundGradientTop, colors.background, colors.background)
            )
        )
        drawCircle(
            color = colors.accentGlow.copy(alpha = colors.accentGlow.alpha * 0.72f),
            radius = size.minDimension * 0.42f,
            center = Offset(size.width * 0.98f, size.height * 0.04f)
        )
        drawCircle(
            color = colors.accentSecondary.copy(alpha = 0.075f),
            radius = size.minDimension * 0.34f,
            center = Offset(size.width * 0.02f, size.height * 0.62f)
        )
    }
}

fun Modifier.depthSurface(
    shape: Shape,
    elevation: Dp = 4.dp,
    rimColor: Color = Color(0x26FFFFFF)
): Modifier = this
    .shadow(
        elevation = elevation,
        shape = shape,
        ambientColor = Color(0x99030A14),
        spotColor = Color(0x663A7180)
    )
    .border(
        width = 1.dp,
        brush = Brush.verticalGradient(
            colors = listOf(rimColor, rimColor.copy(alpha = 0.05f))
        ),
        shape = shape
    )
