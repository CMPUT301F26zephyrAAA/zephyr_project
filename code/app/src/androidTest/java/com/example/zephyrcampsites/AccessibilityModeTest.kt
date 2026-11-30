// AI Citation [AI-47]
// Anthropic, Claude Code assisted with the WF.01.04 Accessibility Mode UI tests.
// AI usage and citation documented in the team AI Documentation.
// Checks the Settings toggle and that Accessibility Mode restyles every screen at once.
package com.example.zephyrcampsites

import android.content.Context
import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Dp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.zephyrcampsites.ui.theme.ACCESSIBLE_DARK_COLORS
import com.example.zephyrcampsites.ui.theme.ACCESSIBLE_FONT_SCALE
import com.example.zephyrcampsites.ui.theme.ACCESSIBLE_LIGHT_COLORS
import com.example.zephyrcampsites.ui.theme.AccessibleComponentSizes
import com.example.zephyrcampsites.ui.theme.AccessibleStatusColors
import com.example.zephyrcampsites.ui.theme.DefaultComponentSizes
import com.example.zephyrcampsites.ui.theme.DefaultStatusColors
import com.example.zephyrcampsites.ui.theme.LocalAccessibilityMode
import com.example.zephyrcampsites.ui.theme.LocalStatusColors
import com.example.zephyrcampsites.ui.theme.ZephyrCampsitesTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Verifies WF.01.04 on the real Settings view, theme, and saved preference. */
@RunWith(AndroidJUnit4::class)
class AccessibilityModeTest {
    /** What a screen saw from the theme the last time it was drawn. */
    private data class ThemeSeen(
        val mode: Boolean,
        val fontScale: Float,
        val primary: Color,
        val statusColors: Any,
        val minTouchTarget: Dp
    )

    @get:Rule
    val composeTestRule = createComposeRule()

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var model: AccessibilityModel
    private var systemFontScale = 1f

    @Before
    fun startAsFirstTimeUser() {
        // Removes any saved choice, as on a new installation.
        context.getSharedPreferences("accessibility", Context.MODE_PRIVATE).edit().clear().commit()
        model = AccessibilityModel(SharedPreferencesAccessibilityStore(context))
        systemFontScale = context.resources.configuration.fontScale
    }

    @Test
    fun toggleIsOffByDefaultAndSaysWhetherItIsOnOrOff() {
        val seen = mutableListOf<ThemeSeen>()
        showSettings(seen)

        composeTestRule.onNodeWithTag("AccessibilityModeToggle").assertIsOff()
        composeTestRule.onNodeWithTag("AccessibilityModeState").assertTextEquals("Off")
        composeTestRule.onNodeWithTag("AccessibilityModeToggle")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Off"))

        composeTestRule.onNodeWithTag("AccessibilityModeToggle").performClick()

        composeTestRule.onNodeWithTag("AccessibilityModeToggle").assertIsOn()
        composeTestRule.onNodeWithTag("AccessibilityModeState").assertTextEquals("On")
        composeTestRule.onNodeWithTag("AccessibilityModeToggle")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "On"))
    }

    // AI Citation [AI-58]
    // OpenAI, Codex, 2026-11-29. Checks the actual palette and Back button bounds in both system themes.
    // See Bhav's entry in the team AI Documentation Google Doc.
    @Test
    fun turningItOnRestylesImmediatelyAndTurningItOffRestoresTheDefaults() {
        val seen = mutableListOf<ThemeSeen>()
        showSettings(seen)
        val defaultHeight = nodeHeight("SettingsBack")
        val defaults = composeTestRule.runOnIdle { seen.last() }
        assertFalse(defaults.mode)
        assertEquals(systemFontScale, defaults.fontScale, 0.001f)
        assertEquals(DefaultStatusColors, defaults.statusColors)
        assertEquals(DefaultComponentSizes.minTouchTarget, defaults.minTouchTarget)

        composeTestRule.onNodeWithTag("AccessibilityModeToggle").performClick()

        // The same open screen is redrawn with the accessible theme, with no restart.
        val accessible = composeTestRule.runOnIdle { seen.last() }
        assertTrue(accessible.mode)
        assertEquals(systemFontScale * ACCESSIBLE_FONT_SCALE, accessible.fontScale, 0.001f)
        assertNotEquals(defaults.primary, accessible.primary)
        val darkTheme = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
        val expectedPrimary = if (darkTheme) {
            ACCESSIBLE_DARK_COLORS.primary
        } else {
            ACCESSIBLE_LIGHT_COLORS.primary
        }
        assertEquals(expectedPrimary, accessible.primary)
        assertTrue(nodeHeight("SettingsBack") > defaultHeight)
        assertEquals(AccessibleStatusColors, accessible.statusColors)
        assertEquals(AccessibleComponentSizes.minTouchTarget, accessible.minTouchTarget)

        composeTestRule.onNodeWithTag("AccessibilityModeToggle").performClick()

        assertEquals(defaults, composeTestRule.runOnIdle { seen.last() })
        assertEquals(defaultHeight, nodeHeight("SettingsBack"))
    }

    @Test
    fun interactiveComponentsGrowImmediatelyWhenAccessibilityModeChanges() {
        val accessibilityEnabled = mutableStateOf(false)
        composeTestRule.setContent {
            ZephyrCampsitesTheme(accessibilityMode = accessibilityEnabled.value) {
                Column {
                    Button(
                        onClick = {},
                        modifier = Modifier.testTag("AccessibleSizeButton")
                    ) {
                        Text("Action")
                    }
                    Box(Modifier.testTag("AccessibleSizeIcon")) { // Includes the space reserved around the icon.
                        IconButton(onClick = {}) {
                            Icon(Icons.Filled.Add, contentDescription = "Add")
                        }
                    }
                    OutlinedTextField(
                        value = "",
                        onValueChange = {},
                        label = { Text("Accessible input") },
                        modifier = Modifier.testTag("AccessibleSizeInput")
                    )
                }
            }
        }

        val defaultButtonHeight = nodeHeight("AccessibleSizeButton")
        val defaultIconHeight = nodeHeight("AccessibleSizeIcon")
        val defaultInputHeight = nodeHeight("AccessibleSizeInput")

        composeTestRule.runOnIdle { accessibilityEnabled.value = true }

        assertTrue(nodeHeight("AccessibleSizeButton") > defaultButtonHeight)
        assertTrue(nodeHeight("AccessibleSizeIcon") > defaultIconHeight)
        assertTrue(nodeHeight("AccessibleSizeInput") > defaultInputHeight)
    }

    @Test
    fun theChoiceStaysTheSameOnOtherScreens() {
        val seenOnTrips = mutableListOf<ThemeSeen>()
        composeTestRule.setContent {
            AppRoot {
                val navController = rememberNavController()
                NavHost(navController, startDestination = "settings") {
                    composable("settings") {
                        SettingsWithToggle()
                        Button(onClick = { navController.navigate("trips") }) {
                            Text("Open trips")
                        }
                    }
                    composable("trips") { RecordTheme(seenOnTrips) }
                }
            }
        }

        composeTestRule.onNodeWithTag("AccessibilityModeToggle").performClick()
        composeTestRule.onNodeWithText("Open trips").performClick()

        val trips = composeTestRule.runOnIdle { seenOnTrips.last() }
        assertTrue(trips.mode)
        assertEquals(systemFontScale * ACCESSIBLE_FONT_SCALE, trips.fontScale, 0.001f)
        assertEquals(AccessibleStatusColors, trips.statusColors)
    }

    @Test
    fun changingAccessibilityModeLeavesTheNotificationPreferenceAlone() {
        val notificationsOn = mutableStateOf(true)
        val notificationChanges = mutableListOf<Boolean>()
        composeTestRule.setContent {
            AppRoot {
                SettingsView().SettingsView(
                    notificationsEnabled = notificationsOn.value,
                    onNotificationsChanged = { notificationChanges.add(it) },
                    onBack = {},
                    accessibilityModeEnabled = model.enabled,
                    onAccessibilityModeChanged = model::updateEnabled
                )
            }
        }

        // Checked with notifications both on and off.
        for (saved in listOf(true, false)) {
            composeTestRule.runOnIdle { notificationsOn.value = saved }
            composeTestRule.onNodeWithTag("AccessibilityModeToggle").performClick()
            composeTestRule.onNodeWithTag("AccessibilityModeToggle").performClick()

            // Accessibility Mode changed twice, and notifications were never asked to change.
            composeTestRule.runOnIdle { assertTrue(notificationChanges.isEmpty()) }
            val notifications = composeTestRule.onNodeWithTag("NotificationsToggle")
            if (saved) {
                notifications.assertIsOn()
            } else {
                notifications.assertIsOff()
            }
        }
    }

    @Test
    fun theChoiceIsSavedForTheNextLaunch() {
        model.updateEnabled(true)

        // A new store reads the saved file, as the app does on its next launch.
        assertTrue(AccessibilityModel(SharedPreferencesAccessibilityStore(context)).enabled)

        model.updateEnabled(false)
        assertFalse(AccessibilityModel(SharedPreferencesAccessibilityStore(context)).enabled)
    }

    /** Wraps content the way MainActivity does, with the theme read from the model. */
    @Composable
    private fun AppRoot(content: @Composable () -> Unit) {
        ZephyrCampsitesTheme(accessibilityMode = model.enabled) {
            CompositionLocalProvider(LocalAccessibilityModel provides model, content = content)
        }
    }

    @Composable
    private fun SettingsWithToggle() {
        SettingsView().SettingsView(
            notificationsEnabled = true,
            onNotificationsChanged = {},
            onBack = {},
            accessibilityModeEnabled = model.enabled,
            onAccessibilityModeChanged = model::updateEnabled
        )
    }

    private fun showSettings(seen: MutableList<ThemeSeen>) {
        composeTestRule.setContent {
            AppRoot {
                SettingsWithToggle()
                RecordTheme(seen)
            }
        }
    }

    /** Returns a node's layout height so accessibility sizing is checked at the rendered UI. */
    private fun nodeHeight(tag: String): Dp = composeTestRule
        .onNodeWithTag(tag)
        .getUnclippedBoundsInRoot()
        .let { bounds -> bounds.bottom - bounds.top }

    /** Records what the theme provides each time this screen is drawn. */
    @Composable
    private fun RecordTheme(seen: MutableList<ThemeSeen>) {
        seen.add(
            ThemeSeen(
                mode = LocalAccessibilityMode.current,
                fontScale = LocalDensity.current.fontScale,
                primary = MaterialTheme.colorScheme.primary,
                statusColors = LocalStatusColors.current,
                minTouchTarget = LocalMinimumInteractiveComponentSize.current
            )
        )
    }
}
