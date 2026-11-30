// AI Citation [AI-47]
// Anthropic, Claude Code assisted with the WF.01.04 Accessibility Mode theme values.
// AI usage and citation documented in the team AI Documentation.
// Theme values that change with Accessibility Mode. WF.01.01 (colour-blind palette), WF.01.02
// (font size), and WF.01.03 (component size) build on these.
package com.example.zephyrcampsites.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Text is shown 30% larger in Accessibility Mode, on top of the phone's own text size. */
const val ACCESSIBLE_FONT_SCALE = 1.3f

/** Whether Accessibility Mode is on. Read by any screen that needs to adjust itself. */
val LocalAccessibilityMode = compositionLocalOf { false }

/**
 * Colours for statuses, used instead of colours written into individual screens.
 *
 * @property available A date, campsite, or slot that can be chosen.
 * @property booked Something already taken.
 * @property winner A winning lottery result.
 * @property alert A warning or problem.
 */
@Immutable
data class StatusColors(
    val available: Color,
    val booked: Color,
    val winner: Color,
    val alert: Color
)

/**
 * Sizes for interactive components.
 *
 * @property minTouchTarget Smallest touch area for a control.
 * @property buttonMinHeight Smallest height for a button.
 * @property iconSize Size for interactive icons.
 */
@Immutable
data class ComponentSizes(
    val minTouchTarget: Dp,
    val buttonMinHeight: Dp,
    val iconSize: Dp
)

val DefaultStatusColors = StatusColors(
    available = Color(0xFF2E8B75),
    booked = Color(0xFFB3261E),
    winner = Color(0xFF1A3C34),
    alert = Color(0xFFB3261E)
)

// Okabe–Ito colours, which stay distinct for the common kinds of colour blindness.
private val OkabeBlue = Color(0xFF0072B2)
private val OkabeSkyBlue = Color(0xFF56B4E9)
private val OkabeOrange = Color(0xFFE69F00)
private val OkabeVermillion = Color(0xFFD55E00)
private val OkabeReddishPurple = Color(0xFFCC79A7)

val AccessibleStatusColors = StatusColors(
    available = OkabeBlue,
    booked = OkabeVermillion,
    winner = OkabeOrange,
    alert = OkabeReddishPurple
)

val DefaultComponentSizes = ComponentSizes(
    minTouchTarget = 48.dp,
    buttonMinHeight = 40.dp,
    iconSize = 24.dp
)

val AccessibleComponentSizes = ComponentSizes(
    minTouchTarget = 56.dp,
    buttonMinHeight = 56.dp,
    iconSize = 32.dp
)

val LocalStatusColors = compositionLocalOf { DefaultStatusColors }

val LocalComponentSizes = compositionLocalOf { DefaultComponentSizes }

internal val AccessibleLightColorScheme = lightColorScheme(
    primary = OkabeBlue,
    onPrimary = Color.White,
    secondary = OkabeOrange,
    onSecondary = Color.Black,
    tertiary = OkabeSkyBlue,
    onTertiary = Color.Black,
    error = OkabeVermillion,
    onError = Color.Black
)

internal val AccessibleDarkColorScheme = darkColorScheme(
    primary = OkabeSkyBlue,
    onPrimary = Color.Black,
    secondary = OkabeOrange,
    onSecondary = Color.Black,
    tertiary = OkabeBlue,
    onTertiary = Color.White,
    error = OkabeVermillion,
    onError = Color.Black
)
