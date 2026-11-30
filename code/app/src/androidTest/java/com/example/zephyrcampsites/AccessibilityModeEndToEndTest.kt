// AI Citation [AI-47]
// Anthropic, Claude Code assisted with the WF.01.04 Accessibility Mode restart test.
// AI usage and citation documented in the team AI Documentation.
// Turns Accessibility Mode on in the real app, then checks it after a real app restart. Run it
// with scripts/run-accessibility-e2e.sh, which runs each phase as its own `am instrument`
// process. Every Firebase service is pointed at the local emulators before the activity starts.
package com.example.zephyrcampsites

import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.storage.FirebaseStorage
import java.net.HttpURLConnection
import java.net.URI
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Verifies WF.01.04 through the real app, one phase per app process. */
@RunWith(AndroidJUnit4::class)
class AccessibilityModeEndToEndTest {
    private companion object {
        const val PHASE_ARGUMENT = "accessibilityPhase"
        const val TIMEOUT_MILLIS = 30_000L
    }

    @get:Rule
    val composeTestRule = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null

    @After
    fun closeApp() {
        scenario?.close()
    }

    @Test
    fun firstLaunchIsOffAndAnEntrantTurnsItOn() {
        startPhase("first")
        openSettings("Entrant")

        toggle().assertIsOff()
        state().assertTextEquals("Off")
        assertNotificationsUnchanged()
        toggle().performClick()
        toggle().assertIsOn()
        state().assertTextEquals("On")
        assertNotificationsUnchanged()
    }

    @Test
    fun laterLaunchKeepsItOnForAnOwnerWhoTurnsItOff() {
        startPhase("later")
        openSettings("Owner")

        // Saved by the first process and applied before this screen was shown.
        toggle().assertIsOn()
        state().assertTextEquals("On")
        toggle().performClick()
        toggle().assertIsOff()
        state().assertTextEquals("Off")
        assertNotificationsUnchanged()
    }

    // AI Citation [AI-47] Anthropic, Claude Code, administrator Settings test. See the AI Documentation.
    @Test
    fun administratorUsesSettingsAndAllRolesShareTheChoice() {
        startPhase("admin") { grantAdminClaim() }

        // An administrator reaches Settings from their own profile and can switch it both ways.
        openSettings("Admin")
        expectMode(on = false)
        setMode(on = true)
        setMode(on = false)
        setMode(on = true)

        // The administrator's choice is what the entrant and owner see.
        switchRoleFromSettings("Entrant")
        openSettingsFromMenu()
        expectMode(on = true)
        switchRoleFromSettings("Owner")
        openSettingsFromMenu()
        expectMode(on = true)

        // A change made as Owner is what the administrator and entrant see.
        setMode(on = false)
        switchRoleFromSettings("Admin")
        openSettingsFromMenu()
        expectMode(on = false)
        switchRoleFromSettings("Entrant")
        openSettingsFromMenu()
        expectMode(on = false)
    }

    /**
     * Switches Accessibility Mode and checks the notification preference did not change.
     *
     * @param on Whether Accessibility Mode should end up on.
     */
    private fun setMode(on: Boolean) {
        toggle().performClick()
        expectMode(on)
        assertNotificationsUnchanged()
    }

    /**
     * Checks the toggle and its On or Off label.
     *
     * @param on Whether Accessibility Mode should be on.
     */
    private fun expectMode(on: Boolean) {
        if (on) {
            toggle().assertIsOn()
        } else {
            toggle().assertIsOff()
        }
        state().assertTextEquals(if (on) "On" else "Off")
    }

    /**
     * Checks that App Notifications is still on, both on screen and in the saved profile.
     * A new profile starts with notifications on, and this test never changes them.
     */
    private fun assertNotificationsUnchanged() {
        composeTestRule.onNodeWithTag("NotificationsToggle").assertIsOn()
        val uid = checkNotNull(FirebaseAuth.getInstance().currentUser).uid
        val projectId = checkNotNull(FirebaseApp.getInstance().options.projectId)
        val connection = URI(
            "http://127.0.0.1:8082/v1/projects/$projectId/databases/(default)/documents/" +
                "accounts/auth_$uid"
        ).toURL().openConnection() as HttpURLConnection
        try {
            connection.setRequestProperty("Authorization", "Bearer owner")
            assertEquals(200, connection.responseCode)
            val fields = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                .getJSONObject("fields")
            assertEquals(
                true,
                fields.getJSONObject("notificationsEnabled").getBoolean("booleanValue")
            )
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Gives this installation's saved sign-in the administrator claim, as an operator does.
     * The app reads the claim from a fresh ID token when it starts.
     */
    private fun grantAdminClaim() {
        val user = checkNotNull(FirebaseAuth.getInstance().currentUser) {
            "Run the first phase before the admin phase."
        }
        val projectId = checkNotNull(FirebaseApp.getInstance().options.projectId)
        val connection = URI(
            "http://127.0.0.1:9099/identitytoolkit.googleapis.com/v1/projects/$projectId/" +
                "accounts:update"
        ).toURL().openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.setRequestProperty("Authorization", "Bearer owner")
            connection.setRequestProperty("Content-Type", "application/json")
            connection.doOutput = true
            val body = JSONObject()
                .put("localId", user.uid)
                .put("customAttributes", JSONObject().put("admin", true).toString())
            connection.outputStream.use { it.write(body.toString().toByteArray()) }
            assertEquals(200, connection.responseCode)
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Leaves Settings and Profile, then switches to another role from the role menu.
     *
     * @param role Role to switch to.
     */
    private fun switchRoleFromSettings(role: String) {
        // Uses the screens' own BACK buttons, as a user would.
        composeTestRule.onNodeWithText("BACK").performClick()
        waitForText("Account and App Settings")
        composeTestRule.onNodeWithText("BACK").performClick()
        waitForText("Switch Role")
        // With larger text the administrator menu scrolls, so bring the button into view.
        composeTestRule.onNodeWithText("Switch Role").performScrollTo().performClick()
        waitForText("Switch role")
        composeTestRule.onNodeWithText(role).performClick()
        waitForText("My Profile")
    }

    /**
     * Runs only the requested phase, after pointing every Firebase service at the emulators.
     *
     * @param phase Phase the script asked this process to run.
     */
    private fun startPhase(phase: String, beforeLaunch: () -> Unit = {}) {
        assumeTrue(InstrumentationRegistry.getArguments().getString(PHASE_ARGUMENT) == phase)
        // useEmulator fails if a service was already used, so the live project is never reached.
        FirebaseAuth.getInstance().useEmulator("127.0.0.1", 9099)
        FirebaseFirestore.getInstance().useEmulator("127.0.0.1", 8082)
        FirebaseFunctions.getInstance().useEmulator("127.0.0.1", 5001)
        FirebaseStorage.getInstance().useEmulator("127.0.0.1", 9199)
        beforeLaunch()
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    /**
     * Opens Settings from a role's profile.
     *
     * @param role Role to choose on the first screen.
     */
    private fun openSettings(role: String) {
        // Owner appears once the profile has loaded, and Admin once the admin claim is read.
        waitForText("Entrant")
        waitForText("Owner")
        waitForText(role)
        composeTestRule.onNodeWithText(role).performClick()
        openSettingsFromMenu()
    }

    /** Opens Settings from the current role's menu. */
    private fun openSettingsFromMenu() {
        waitForText("My Profile")
        composeTestRule.onNodeWithText("My Profile").performClick()
        waitForText("Account and App Settings")
        composeTestRule.onNodeWithText("Account and App Settings").performClick()
        composeTestRule.waitUntil(TIMEOUT_MILLIS) {
            composeTestRule.onAllNodesWithTag("AccessibilityModeToggle")
                .fetchSemanticsNodes().isNotEmpty()
        }
        toggle().performScrollTo()
    }

    private fun toggle() = composeTestRule.onNodeWithTag("AccessibilityModeToggle")

    private fun state() = composeTestRule.onNodeWithTag("AccessibilityModeState")

    private fun waitForText(text: String) {
        composeTestRule.waitUntil(TIMEOUT_MILLIS) {
            composeTestRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }
}
