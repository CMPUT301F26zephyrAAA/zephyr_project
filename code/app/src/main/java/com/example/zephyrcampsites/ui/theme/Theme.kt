// Applies the app palette, font scale, and touch-target size to the Compose hierarchy.
package com.example.zephyrcampsites.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

//Hiral - [AI-18] OpenAI ChatGPT Implementing WF.01.02
private val LocalAppTextDensity = staticCompositionLocalOf<Density?> { null }

/** Restores the app text scale for dialogs and popups hosted in separate windows. */
@Composable
internal fun AppTextDensity(content: @Composable () -> Unit) {
    val density = LocalAppTextDensity.current ?: LocalDensity.current
    CompositionLocalProvider(LocalDensity provides density, content = content)
}

private val DarkColorScheme = darkColorScheme(
    primary = GreenDark,
    secondary = SecondaryGreenDark,
    tertiary = SecondaryBackgroundDark,
    onPrimary = DarkText,
    onSecondary = LightText,
    onTertiary = LightText
)

private val LightColorScheme = lightColorScheme(
    primary = GreenLight,
    secondary = SecondaryGreenLight,
    tertiary = SecondaryBackgroundLight,
    onPrimary = LightText,
    onSecondary = DarkText,
    onTertiary = DarkText

    /* Other default colors to override
    background = Color(0xFFFFFBFE),
    surface = Color(0xFFFFFBFE),
    onPrimary = Color.White,
    onSecondary = Color.White,
    onTertiary = Color.White,
    onBackground = Color(0xFF1C1B1F),
    onSurface = Color(0xFF1C1B1F),
    */
)

/**
 * Applies the app theme.
 *
 * @param darkTheme Whether to use the dark colours.
 * @param dynamicColor Whether to use Android 12+ wallpaper colours.
 * @param accessibilityMode Whether Accessibility Mode is on. It switches to the colour-blind
 * friendly palette, larger text, and larger touch targets for everything inside [content].
 * @param content Screens to theme.
 */
@Composable
fun ZephyrCampsitesTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    // Dynamic color is available on Android 12+
    dynamicColor: Boolean = false,
    accessibilityMode: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        // AI Citation [AI-47] Anthropic, Claude Code, Accessibility Mode theme. See the AI Documentation.
        // AI Citation [AI-58]
        // OpenAI, Codex, US WF.01.01, 2026-11-29. Uses the full palettes with the shared mode.
        // See Bhav's entry in the team AI Documentation Google Doc.
        accessibilityMode && darkTheme -> ACCESSIBLE_DARK_COLORS
        accessibilityMode -> ACCESSIBLE_LIGHT_COLORS
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }

        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    //Hiral - [AI-18] OpenAI ChatGPT Implementing WF.01.02
    val systemDensity = LocalDensity.current
    val textDensity = if (accessibilityMode) {
        Density(systemDensity.density, systemDensity.fontScale * ACCESSIBLE_FONT_SCALE)
    } else {
        systemDensity
    }
    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography
    ) {
        // Scaling the font through density also enlarges text sizes set directly in screens.
        CompositionLocalProvider(
            LocalAccessibilityMode provides accessibilityMode,
            LocalStatusColors provides
                if (accessibilityMode) AccessibleStatusColors else DefaultStatusColors,
            LocalComponentSizes provides
                if (accessibilityMode) AccessibleComponentSizes else DefaultComponentSizes,
            LocalMinimumInteractiveComponentSize provides
                if (accessibilityMode) {
                    AccessibleComponentSizes.minTouchTarget
                } else {
                    DefaultComponentSizes.minTouchTarget
                },
            LocalDensity provides textDensity,
            LocalAppTextDensity provides textDensity,
            content = content
        )
    }
}
