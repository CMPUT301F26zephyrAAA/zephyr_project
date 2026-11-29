// Applies the default or accessibility palette to the Compose hierarchy.
package com.example.zephyrcampsites.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext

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

@Composable
fun ZephyrCampsitesTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    // Dynamic color is available on Android 12+
    dynamicColor: Boolean = false,
    accessibilityMode: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        accessibilityMode && darkTheme -> ACCESSIBLE_DARK_COLORS
        accessibilityMode -> ACCESSIBLE_LIGHT_COLORS
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }

        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    CompositionLocalProvider(LocalAccessibilityMode provides accessibilityMode) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            content = content
        )
    }
}