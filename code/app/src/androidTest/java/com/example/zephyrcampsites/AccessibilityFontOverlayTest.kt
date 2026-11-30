//Hiral - [AI-18] OpenAI ChatGPT Implementing WF.01.02
// Verifies that the Settings switch scales rendered text in place, including dialogs.
package com.example.zephyrcampsites

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import com.example.zephyrcampsites.ui.theme.ACCESSIBLE_FONT_SCALE
import com.example.zephyrcampsites.ui.theme.ZephyrCampsitesTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AccessibilityFontOverlayTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun settingsToggleResizesTextImmediatelyAndRestoresDefaultSize() {
        var screenTextHeight = 0
        var dialogTextHeight = 0
        compose.setContent {
            var enabled by remember { mutableStateOf(false) }
            var showDialog by remember { mutableStateOf(false) }
            CompositionLocalProvider(LocalDensity provides Density(1f, 1f)) {
                ZephyrCampsitesTheme(accessibilityMode = enabled) {
                    Column {
                        Text("Sample text", fontSize = 20.sp, lineHeight = 24.sp, onTextLayout = {
                            screenTextHeight = it.size.height
                        })
                        SettingsView().SettingsView(
                            notificationsEnabled = true,
                            onNotificationsChanged = {},
                            onBack = { showDialog = true },
                            accessibilityModeEnabled = enabled,
                            onAccessibilityModeChanged = { enabled = it }
                        )
                    }
                    if (showDialog) {
                        AppAlertDialog(
                            onDismissRequest = { showDialog = false },
                            confirmButton = {},
                            text = {
                                Text("Sample text", fontSize = 20.sp, lineHeight = 24.sp, onTextLayout = {
                                    dialogTextHeight = it.size.height
                                })
                            }
                        )
                    }
                }
            }
        }
        val toggle = compose.onNodeWithTag("AccessibilityModeToggle")
        toggle.assertIsOff()
        val defaultHeight = compose.runOnIdle { screenTextHeight }

        toggle.performClick().assertIsOn()
        val accessibleHeight = compose.runOnIdle {
            assertTrue(screenTextHeight > defaultHeight)
            screenTextHeight
        }
        toggle.performClick().assertIsOff()
        compose.runOnIdle { assertEquals(defaultHeight, screenTextHeight) }

        toggle.performClick()
        compose.onNodeWithTag("SettingsBack").performClick()
        compose.runOnIdle { assertEquals(accessibleHeight, dialogTextHeight) }
    }

    @Test
    fun customDialogScalesTextAndRestoresIt() {
        assertOverlayScales(listOf("Booking confirmation")) {
            AppDialog(onDismissRequest = {}) {
                Text("Booking confirmation")
            }
        }
    }

    @Test
    fun datePickerDialogScalesContentAndActions() {
        assertOverlayScales(listOf("Select dates", "Apply dates", "Cancel dates")) {
            AppDatePickerDialog(
                onDismissRequest = {},
                confirmButton = { TextButton(onClick = {}) { Text("Apply dates") } },
                dismissButton = { TextButton(onClick = {}) { Text("Cancel dates") } }
            ) {
                Text("Select dates")
            }
        }
    }

    @Test
    fun dropdownMenuScalesTextAndRestoresIt() {
        assertOverlayScales(listOf("Lottery option")) {
            Box {
                Text("Choose lottery")
                AppDropdownMenu(expanded = true, onDismissRequest = {}) {
                    Text("Lottery option")
                }
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun distanceMenuScalesEveryOption() {
        assertOverlayScales(listOf("15km", "30km", "50km", "100km")) {
            ExposedDropdownMenuBox(expanded = true, onExpandedChange = {}) {
                TextButton(
                    onClick = {},
                    modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                ) {
                    Text("Distance filter")
                }
                DistanceOptionsMenu(expanded = true, onDismissRequest = {}, onSelected = {})
            }
        }
    }

    private fun assertOverlayScales(labels: List<String>, overlay: @Composable () -> Unit) {
        val systemDensity = Density(1f, 1f)
        val enabled = mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides systemDensity) {
                ZephyrCampsitesTheme(accessibilityMode = enabled.value, content = overlay)
            }
        }

        assertTextScale(labels, systemDensity.fontScale)
        compose.runOnIdle { enabled.value = true }
        assertTextScale(labels, systemDensity.fontScale * ACCESSIBLE_FONT_SCALE)
        compose.runOnIdle { enabled.value = false }
        assertTextScale(labels, systemDensity.fontScale)
    }

    private fun assertTextScale(labels: List<String>, expectedScale: Float) {
        for (label in labels) {
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(label, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { getLayout ->
                    assertTrue(getLayout(layouts))
                }
            assertEquals(label, expectedScale, layouts.single().layoutInput.density.fontScale, 0.001f)
        }
    }
}
