package com.kwanwoo.app.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.test.Test
import kotlin.test.assertTrue

class ThemeContrastTest {
    @Test
    fun textStaysReadableInBothThemes() {
        for (colors in listOf(LightColors, DarkColors)) with(colors) {
            checkContrast(onPrimary, primary)
            checkContrast(onPrimaryContainer, primaryContainer)
            checkContrast(onSecondary, secondary)
            checkContrast(onSecondaryContainer, secondaryContainer)
            checkContrast(onError, error)
            checkContrast(onBackground, background)
            for (base in listOf(background, surface, surfaceVariant, surfaceContainer, surfaceContainerHigh, surfaceContainerHighest)) {
                checkContrast(onSurface, base)
                checkContrast(onSurfaceVariant, base)
                checkContrast(primary, base)
                checkContrast(error, base)
                checkContrast(outline, base, minimum = 3f)
            }
        }
    }

    private fun checkContrast(text: Color, base: Color, minimum: Float = 4.5f) {
        val a = text.luminance()
        val b = base.luminance()
        val ratio = (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)
        assertTrue(ratio >= minimum, "Contrast $ratio for $text on $base is below $minimum")
    }
}
