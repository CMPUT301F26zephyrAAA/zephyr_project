//Hiral - [AI-18] OpenAI ChatGPT Implementing WF.01.02
// Verifies that the Settings switch scales rendered text in place, including dialogs.
package com.example.zephyrcampsites

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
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
}
