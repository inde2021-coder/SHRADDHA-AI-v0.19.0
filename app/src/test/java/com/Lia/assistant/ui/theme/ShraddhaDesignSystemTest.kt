package com.Lia.assistant.ui.theme

import androidx.compose.ui.graphics.toArgb
import com.Lia.assistant.data.AssistantBrand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ShraddhaDesignSystemTest {
    @Test fun canonicalBrandIsShraddhaAi() {
        assertEquals("Shraddha AI", AssistantBrand.NAME)
        assertEquals("Shraddha AI", AssistantBrand.FULL_NAME)
    }

    @Test fun defaultDarkPaletteUsesPremiumDarkBackgroundAndDistinctAccents() {
        assertEquals(0xFF070B14.toInt(), DarkNovaColors.background.toArgb())
        assertEquals(0xFF68E7EA.toInt(), DarkNovaColors.accent.toArgb())
        assertEquals(0xFF8CE8E7.toInt(), DarkNovaColors.accentSecondary.toArgb())
        assertNotEquals(DarkNovaColors.accent, DarkNovaColors.accentSecondary)
        assertEquals(0xFFF5F0E6.toInt(), LightNovaColors.background.toArgb())
    }
}
