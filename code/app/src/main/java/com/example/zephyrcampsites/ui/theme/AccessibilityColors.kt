// Defines the accessibility palettes and alternatives for custom Compose colors.
package com.example.zephyrcampsites.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color

internal val LocalAccessibilityMode = compositionLocalOf { false }

// AI Citation [AI-58]
// OpenAI, Codex, US WF.01.01, 2026-11-29. Defines color vision deficiency palettes.
// See Bhav's entry in the team AI Documentation Google Doc.
internal val ACCESSIBLE_LIGHT_COLORS = lightColorScheme(
    primary = Color(0xFF1D4E89),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD7E7FF),
    onPrimaryContainer = Color(0xFF102E53),
    inversePrimary = Color(0xFFA9CAFF),
    secondary = Color(0xFF424D62),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDDE4F4),
    onSecondaryContainer = Color(0xFF202B3D),
    tertiary = Color(0xFF784900),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFE0AB),
    onTertiaryContainer = Color(0xFF442800),
    error = Color(0xFF8A3C00),
    onError = Color.White,
    errorContainer = Color(0xFFFFDBC8),
    onErrorContainer = Color(0xFF4B2000),
    surface = Color(0xFFF9FAFE),
    onSurface = Color(0xFF191D27),
    background = Color(0xFFF9FAFE),
    onBackground = Color(0xFF191D27),
    surfaceVariant = Color(0xFFE1E5EE),
    onSurfaceVariant = Color(0xFF404858),
    outline = Color(0xFF657083),
    outlineVariant = Color(0xFFC0C7D4),
    inverseSurface = Color(0xFF2C303A),
    inverseOnSurface = Color(0xFFF0F2F9),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF1F3F9),
    surfaceContainer = Color(0xFFEBEDF4),
    surfaceContainerHigh = Color(0xFFE5E8F0),
    surfaceContainerHighest = Color(0xFFDFE3EC),
    surfaceBright = Color(0xFFF9FAFE),
    surfaceDim = Color(0xFFD8DCE6)
)

internal val ACCESSIBLE_DARK_COLORS = darkColorScheme(
    primary = Color(0xFFA9CAFF),
    onPrimary = Color(0xFF102E53),
    primaryContainer = Color(0xFF1D4E89),
    onPrimaryContainer = Color(0xFFD7E7FF),
    inversePrimary = Color(0xFF1D4E89),
    secondary = Color(0xFFBEC9E0),
    onSecondary = Color(0xFF202B3D),
    secondaryContainer = Color(0xFF424D62),
    onSecondaryContainer = Color(0xFFDDE4F4),
    tertiary = Color(0xFFFFC56C),
    onTertiary = Color(0xFF442800),
    tertiaryContainer = Color(0xFF784900),
    onTertiaryContainer = Color(0xFFFFE0AB),
    error = Color(0xFFFFB68B),
    onError = Color(0xFF4B2000),
    errorContainer = Color(0xFF8A3C00),
    onErrorContainer = Color(0xFFFFDBC8),
    surface = Color(0xFF151923),
    onSurface = Color(0xFFE4E8F1),
    background = Color(0xFF151923),
    onBackground = Color(0xFFE4E8F1),
    surfaceVariant = Color(0xFF363E4F),
    onSurfaceVariant = Color(0xFFC8D0DE),
    outline = Color(0xFFA0ABBE),
    outlineVariant = Color(0xFF495365),
    inverseSurface = Color(0xFFE4E8F1),
    inverseOnSurface = Color(0xFF2C303A),
    surfaceContainerLowest = Color(0xFF10141D),
    surfaceContainerLow = Color(0xFF191E29),
    surfaceContainer = Color(0xFF1E2430),
    surfaceContainerHigh = Color(0xFF272D3A),
    surfaceContainerHighest = Color(0xFF303746),
    surfaceBright = Color(0xFF373E4C),
    surfaceDim = Color(0xFF151923)
)

/** Selects the accessible alternative for a component with custom colors. */
@Composable
internal fun accessibilityColor(default: Color, accessible: Color): Color {
    return if (LocalAccessibilityMode.current) {
        accessible
    } else {
        default
    }
}

/** Keeps custom actions with white labels legible in both accessibility palettes. */
@Composable
internal fun whiteLabelActionColor(default: Color): Color {
    return accessibilityColor(default, ACCESSIBLE_LIGHT_COLORS.primary)
}
