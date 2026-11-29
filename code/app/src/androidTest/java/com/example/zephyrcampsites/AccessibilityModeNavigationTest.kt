// Checks the Accessibility Mode setting in each real role's profile route.
package com.example.zephyrcampsites

import android.content.Context
import android.content.res.Configuration
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.zephyrcampsites.ui.theme.ACCESSIBLE_DARK_COLORS
import com.example.zephyrcampsites.ui.theme.ACCESSIBLE_LIGHT_COLORS
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.functions.FirebaseFunctions
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// AI Citation [AI-58]
// OpenAI, Codex, US WF.01.01, 2026-11-29. Tests applying and restoring the palette across roles.
// See Bhav's entry in the team AI Documentation Google Doc.
/** Uses the demo Firebase project with the local Auth and Firestore emulator ports reversed. */
@RunWith(AndroidJUnit4::class)
class AccessibilityModeNavigationTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun modeChangesImmediatelyAndStaysEnabledAcrossRelaunchAndRoles() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(InstrumentationRegistry.getArguments().getString("accessibilityModeEmulator") == "true")
        val app = FirebaseApp.getInstance()
        assertEquals(DEMO_PROJECT_ID, app.options.projectId)

        val auth = FirebaseAuth.getInstance(app).apply { useEmulator("127.0.0.1", 9099) }
        val firestore = FirebaseFirestore.getInstance(app).apply { useEmulator("127.0.0.1", 8082) }
        FirebaseFunctions.getInstance(app).useEmulator("127.0.0.1", 5001)
        val context = instrumentation.targetContext
        val preferences = AccessibilityPreferences(
            context.getSharedPreferences(MainActivity::class.java.simpleName, Context.MODE_PRIVATE)
        )
        val originalMode = preferences.enabled
        val darkTheme = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
        val accessibleBackground = if (darkTheme) {
            ACCESSIBLE_DARK_COLORS.background
        } else {
            ACCESSIBLE_LIGHT_COLORS.background
        }

        auth.signOut()
        val user = checkNotNull(await(auth.signInAnonymously()).user)
        val account = Account("auth_${user.uid}", notificationsEnabled = false).apply {
            name = "Casey Morgan"
        }
        val profile = firestore.document("accounts/${account.id}")
        val userId = JSONObject().put("localId", user.uid)
        try {
            preferences.setAccessibilityMode(false)
            updateDemoAuth("update", JSONObject(userId.toString()).put("customAttributes", "{\"admin\":true}"))
            await(profile.set(account))

            val toggle = compose.onNodeWithTag("AccessibilityModeToggle")
            var defaultBackground: Color? = null
            ActivityScenario.launch(MainActivity::class.java).use {
                openSettings("Entrant")
                defaultBackground = settingsBackground()
                assertNotEquals(accessibleBackground, defaultBackground)
                toggle.assertIsOff().performClick()
                toggle.assertIsOn()
                assertEquals(accessibleBackground, settingsBackground())
                compose.onNodeWithTag("NotificationsToggle").assertIsOff()
                assertBackReturnsToProfile()
            }
            ActivityScenario.launch(MainActivity::class.java).use {
                openSettings("Owner")
                toggle.assertIsOn()
                assertEquals(accessibleBackground, settingsBackground())
                assertBackReturnsToProfile()
            }
            ActivityScenario.launch(MainActivity::class.java).use {
                openSettings("Admin")
                toggle.assertIsOn().performClick()
                toggle.assertIsOff()
                assertEquals(defaultBackground, settingsBackground())
                assertBackReturnsToProfile()
            }
            ActivityScenario.launch(MainActivity::class.java).use {
                openSettings("Entrant")
                toggle.assertIsOff()
                assertEquals(defaultBackground, settingsBackground())
            }
        } finally {
            preferences.setAccessibilityMode(originalMode)
            try {
                await(profile.delete())
            } finally {
                auth.signOut()
                updateDemoAuth("delete", userId)
            }
        }
    }

    private fun openSettings(role: String) {
        val roleAction = hasText(role) and isEnabled()
        compose.waitUntil(20_000) { compose.onAllNodes(roleAction).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(roleAction).performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("My Profile")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("My Profile").performScrollTo().performClick()
        compose.onNodeWithTag("AccountSettingsEntry").performScrollTo().performClick()
        compose.onNodeWithTag("AccessibilityModeToggle").assertIsDisplayed()
    }

    private fun assertBackReturnsToProfile() {
        compose.onNodeWithTag("SettingsBack").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasTestTag("AccountSettingsEntry")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("AccountSettingsEntry").performScrollTo().assertIsDisplayed()
    }

    private fun settingsBackground(): Color {
        val pixels = compose.onNodeWithTag("AccountSettingsScreen").captureToImage().toPixelMap()
        return pixels[pixels.width / 2, pixels.height * 3 / 4]
    }

    private fun updateDemoAuth(action: String, body: JSONObject) {
        val url = "http://127.0.0.1:9099/identitytoolkit.googleapis.com/v1/projects/$DEMO_PROJECT_ID/accounts:$action"
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 5_000
            connection.readTimeout = 5_000
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Authorization", "Bearer owner")
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(body.toString().toByteArray()) }
            assertEquals(200, connection.responseCode)
        } finally {
            connection.disconnect()
        }
    }

    private fun <T> await(task: Task<T>): T = Tasks.await(task, 15, TimeUnit.SECONDS)

    private companion object {
        const val DEMO_PROJECT_ID = "demo-zephyr-notifications"
    }
}
