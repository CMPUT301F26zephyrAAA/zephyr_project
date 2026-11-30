// Applies the app color scheme and optional accessibility text scale.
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

private const val ACCESSIBLE_FONT_SCALE = 1.25f

private val LocalAppTextDensity = staticCompositionLocalOf<Density?> { null }

/** Restores app text scaling inside Compose dialogs and popups, which have their own density. */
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

@Composable
fun ZephyrCampsitesTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    // Dynamic color is available on Android 12+
    dynamicColor: Boolean = false,
    accessibilityMode: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }

        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    // Preserve the system display density and any larger Android font preference.
    val systemDensity = LocalDensity.current
    val textDensity = remember(systemDensity, accessibilityMode) {
        if (accessibilityMode && systemDensity.fontScale < ACCESSIBLE_FONT_SCALE) {
            Density(systemDensity.density, ACCESSIBLE_FONT_SCALE)
        } else {
            systemDensity
        }
    }

    CompositionLocalProvider(LocalAppTextDensity provides textDensity) {
        AppTextDensity {
            MaterialTheme(
                colorScheme = colorScheme,
                typography = Typography,
                content = content
            )
        }
    }
}