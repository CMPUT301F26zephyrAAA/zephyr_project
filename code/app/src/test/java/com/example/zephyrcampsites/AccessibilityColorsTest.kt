// Guards text contrast in the two Accessibility Mode palettes.
package com.example.zephyrcampsites

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.luminance
import com.example.zephyrcampsites.ui.theme.ACCESSIBLE_DARK_COLORS
import com.example.zephyrcampsites.ui.theme.ACCESSIBLE_LIGHT_COLORS
import org.junit.Assert.assertTrue
import org.junit.Test

// AI Citation [AI-58]
// OpenAI, Codex, US WF.01.01, 2026-11-29. Verifies contrast for text and status colors.
// See Bhav's entry in the team AI Documentation Google Doc.
class AccessibilityColorsTest {
    @Test
    fun lightPaletteTextHasAtLeastFourAndAHalfToOneContrast() {
        assertTextContrast(ACCESSIBLE_LIGHT_COLORS)
    }

    @Test
    fun darkPaletteTextHasAtLeastFourAndAHalfToOneContrast() {
        assertTextContrast(ACCESSIBLE_DARK_COLORS)
    }

    private fun assertTextContrast(colors: ColorScheme) {
        val pairs = mapOf(
            "primary" to (colors.primary to colors.onPrimary),
            "primary container" to (colors.primaryContainer to colors.onPrimaryContainer),
            "secondary" to (colors.secondary to colors.onSecondary),
            "secondary container" to (colors.secondaryContainer to colors.onSecondaryContainer),
            "tertiary" to (colors.tertiary to colors.onTertiary),
            "tertiary container" to (colors.tertiaryContainer to colors.onTertiaryContainer),
            "error" to (colors.error to colors.onError),
            "error container" to (colors.errorContainer to colors.onErrorContainer),
            "error text on surface" to (colors.surface to colors.error),
            "surface" to (colors.surface to colors.onSurface),
            "surface variant" to (colors.surfaceVariant to colors.onSurfaceVariant)
        )
        // WCAG 2.2 contrast formula and small-text threshold, W3C.
        // https://www.w3.org/TR/WCAG22/#dfn-contrast-ratio
        for ((role, pair) in pairs) {
            val background = pair.first.luminance()
            val foreground = pair.second.luminance()
            val ratio = (maxOf(background, foreground) + 0.05) / (minOf(background, foreground) + 0.05)
            assertTrue("$role contrast is $ratio:1", ratio >= 4.5)
        }
    }
}
