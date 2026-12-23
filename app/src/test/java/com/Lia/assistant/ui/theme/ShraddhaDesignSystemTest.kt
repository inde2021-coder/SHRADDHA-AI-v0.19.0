package com.Lia.assistant.ui.theme

import androidx.compose.ui.graphics.toArgb
import com.Lia.assistant.data.AssistantBrand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShraddhaDesignSystemTest {
    @Test fun canonicalBrandIsShraddhaAi() {
        assertEquals("Shraddha AI", AssistantBrand.NAME)
        assertEquals("Shraddha AI", AssistantBrand.FULL_NAME)
    }

    @Test fun primaryAndSecondaryTextMeetReadableContrastTargets() {
        assertTrue("Dark primary text on background", contrast(DarkNovaColors.textPrimary, DarkNovaColors.background) >= 7.0)
        assertTrue("Dark secondary text on surface", contrast(DarkNovaColors.textSecondary, DarkNovaColors.surface) >= 4.5)
        assertTrue("Dark accent on background", contrast(DarkNovaColors.accent, DarkNovaColors.background) >= 4.5)
        assertTrue("Dark button label on accent", contrast(DarkNovaColors.onAccent, DarkNovaColors.accent) >= 4.5)

        assertTrue("Light primary text on background", contrast(LightNovaColors.textPrimary, LightNovaColors.background) >= 7.0)
        assertTrue("Light secondary text on background", contrast(LightNovaColors.textSecondary, LightNovaColors.background) >= 4.5)
    }

    private fun contrast(foreground: androidx.compose.ui.graphics.Color, background: androidx.compose.ui.graphics.Color): Double {
        fun luminance(color: androidx.compose.ui.graphics.Color): Double {
            fun linear(channel: Float): Double {
                val value = channel.toDouble()
                return if (value <= 0.04045) value / 12.92 else Math.pow((value + 0.055) / 1.055, 2.4)
            }
            return 0.2126 * linear(foreground = color.red) +
                0.7152 * linear(color.green) +
                0.0722 * linear(color.blue)
        }
        val first = luminance(foreground)
        val second = luminance(background)
        return (maxOf(first, second) + 0.05) / (minOf(first, second) + 0.05)
    }

    @Test fun defaultDarkPaletteUsesPremiumDarkBackgroundAndDistinctAccents() {
        assertEquals(0xFF070B14.toInt(), DarkNovaColors.background.toArgb())
        assertEquals(0xFF68E7EA.toInt(), DarkNovaColors.accent.toArgb())
        assertEquals(0xFF8CE8E7.toInt(), DarkNovaColors.accentSecondary.toArgb())
        assertNotEquals(DarkNovaColors.accent, DarkNovaColors.accentSecondary)
        assertEquals(0xFFF5F0E6.toInt(), LightNovaColors.background.toArgb())
    }
}
