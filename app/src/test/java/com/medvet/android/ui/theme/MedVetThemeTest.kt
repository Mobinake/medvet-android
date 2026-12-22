package com.medvet.android.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.math.max
import kotlin.math.min
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MedVetThemeTest {
    private fun contrastRatio(foreground: Color, background: Color): Double {
        val l1 = foreground.luminance().toDouble()
        val l2 = background.luminance().toDouble()
        return (max(l1, l2) + 0.05) / (min(l1, l2) + 0.05)
    }

    private fun assertWcagAa(name: String, scheme: ColorScheme) {
        val pairs = listOf(
            "onPrimary/primary" to (scheme.onPrimary to scheme.primary),
            "onPrimaryContainer/primaryContainer" to (scheme.onPrimaryContainer to scheme.primaryContainer),
            "onSecondary/secondary" to (scheme.onSecondary to scheme.secondary),
            "onSecondaryContainer/secondaryContainer" to (scheme.onSecondaryContainer to scheme.secondaryContainer),
            "onTertiary/tertiary" to (scheme.onTertiary to scheme.tertiary),
            "onTertiaryContainer/tertiaryContainer" to (scheme.onTertiaryContainer to scheme.tertiaryContainer),
            "onBackground/background" to (scheme.onBackground to scheme.background),
            "onSurface/surface" to (scheme.onSurface to scheme.surface),
            "onSurfaceVariant/surface" to (scheme.onSurfaceVariant to scheme.surface),
            "onSurfaceVariant/surfaceContainerLow" to (scheme.onSurfaceVariant to scheme.surfaceContainerLow),
            "primary/surface" to (scheme.primary to scheme.surface),
            "tertiary/surface" to (scheme.tertiary to scheme.surface),
            "error/surface" to (scheme.error to scheme.surface),
            "onError/error" to (scheme.onError to scheme.error),
            "onErrorContainer/errorContainer" to (scheme.onErrorContainer to scheme.errorContainer),
        )
        pairs.forEach { (label, pair) ->
            val ratio = contrastRatio(pair.first, pair.second)
            assertTrue(
                "$name $label contrast $ratio must be >= 4.5",
                ratio >= 4.5,
            )
        }
    }

    @Test
    fun `light scheme meets WCAG AA contrast and removes legacy neon cyan and default lavender`() {
        assertWcagAa("Light", LightColors)
        assertNotEquals(Color(0xFF6FF6FC), LightColors.primaryContainer)
        assertNotEquals(Color(0xFFE8DEF8), LightColors.secondaryContainer)
    }

    @Test
    fun `dark scheme meets WCAG AA contrast and removes legacy neon cyan and default lavender`() {
        assertWcagAa("Dark", DarkColors)
        assertNotEquals(Color(0xFF6FF6FC), DarkColors.onPrimaryContainer)
        assertNotEquals(Color(0xFF4A4458), DarkColors.secondaryContainer)
    }
}
