// Defines the default app accents and the shared profile action color.
package com.example.zephyrcampsites.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Purple80 = Color(0xFFD0BCFF)
val PurpleGrey80 = Color(0xFFCCC2DC)
val Pink80 = Color(0xFFEFB8C8)

val Purple40 = Color(0xFF6650a4)
val PurpleGrey40 = Color(0xFF625b71)
val Pink40 = Color(0xFF7D5260)

val GreenLight = Color(0xFA03FCA1)

val GreenDark = Color(0xFA017D50)

val LightText = Color(0xFF1C1B1F)

val DarkText = Color(0xDEFFFFFF)

val SecondaryGreenLight = Color(0xFF009C63)

val SecondaryGreenDark = Color(0xFF00AD6E)

val SecondaryBackgroundLight = Color(0xFFABABAB)

val SecondaryBackgroundDark = Color(0xFF242424)

/** Color for profile controls and message bubbles with white text. */
internal val profileMenuColor: Color
    @Composable get() = whiteLabelActionColor(Color(0xFF1A3C34))
