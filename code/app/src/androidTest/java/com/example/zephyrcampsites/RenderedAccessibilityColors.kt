// Checks rendered component colours as Accessibility Mode changes in both themes.
package com.example.zephyrcampsites

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import com.example.zephyrcampsites.ui.theme.ACCESSIBLE_DARK_COLORS
import com.example.zephyrcampsites.ui.theme.ACCESSIBLE_LIGHT_COLORS
import com.example.zephyrcampsites.ui.theme.ZephyrCampsitesTheme
import kotlin.math.abs
import org.junit.Assert.assertTrue

// AI Citation [AI-58]
// OpenAI, Codex, US WF.01.01 follow-up, 2026-11-29. Checks pixels from real Compose controls.
// See Bhav's entry in the team AI Documentation Google Doc.
/**
 * Verifies each expected colour in the component's captured pixels before, during, and after
 * Accessibility Mode. Both system palettes are selected explicitly in the fixture.
 */
internal fun ComposeContentTestRule.assertRenderedAccessibilityColors(
    component: SemanticsNodeInteraction,
    defaultColors: (dark: Boolean) -> List<Color>,
    accessibleColors: (ColorScheme) -> List<Color>,
    content: @Composable () -> Unit
) {
    val darkTheme = mutableStateOf(false)
    val accessibilityMode = mutableStateOf(false)
    setContent {
        ZephyrCampsitesTheme(darkTheme.value, accessibilityMode = accessibilityMode.value) {
            Surface(content = content)
        }
    }

    for (dark in listOf(false, true)) {
        val palette = if (dark) {
            ACCESSIBLE_DARK_COLORS
        } else {
            ACCESSIBLE_LIGHT_COLORS
        }
        val default = defaultColors(dark)
        val accessible = accessibleColors(palette)
        for (enabled in listOf(false, true, false)) {
            runOnIdle {
                darkTheme.value = dark
                accessibilityMode.value = enabled
            }
            val pixels = component.assertIsDisplayed().captureToImage().toPixelMap()
            val expected = if (enabled) {
                accessible
            } else {
                default
            }
            for (color in expected) {
                assertTrue(
                    "Expected rendered $color with dark theme=$dark and Accessibility Mode=$enabled",
                    pixels.containsColor(color)
                )
            }
        }
    }
}

private fun PixelMap.containsColor(expected: Color): Boolean {
    val argb = expected.toArgb()
    for (y in 0 until height) {
        for (x in 0 until width) {
            val pixel = this[x, y].toArgb()
            if (abs((pixel ushr 16 and 0xFF) - (argb ushr 16 and 0xFF)) <= 1 &&
                abs((pixel ushr 8 and 0xFF) - (argb ushr 8 and 0xFF)) <= 1 &&
                abs((pixel and 0xFF) - (argb and 0xFF)) <= 1
            ) {
                return true
            }
        }
    }
    return false
}
