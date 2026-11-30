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
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.storage.FirebaseStorage
import org.junit.After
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
        toggle().performClick()
        toggle().assertIsOn()
        state().assertTextEquals("On")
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
    }

    /**
     * Runs only the requested phase, after pointing every Firebase service at the emulators.
     *
     * @param phase Phase the script asked this process to run.
     */
    private fun startPhase(phase: String) {
        assumeTrue(InstrumentationRegistry.getArguments().getString(PHASE_ARGUMENT) == phase)
        // useEmulator fails if a service was already used, so the live project is never reached.
        FirebaseAuth.getInstance().useEmulator("127.0.0.1", 9099)
        FirebaseFirestore.getInstance().useEmulator("127.0.0.1", 8082)
        FirebaseFunctions.getInstance().useEmulator("127.0.0.1", 5001)
        FirebaseStorage.getInstance().useEmulator("127.0.0.1", 9199)
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    /**
     * Opens Settings from a role's profile.
     *
     * @param role Role to choose on the first screen.
     */
    private fun openSettings(role: String) {
        // Owner appears once the profile has loaded, so both choices are ready to tap.
        waitForText("Entrant")
        waitForText("Owner")
        composeTestRule.onNodeWithText(role).performClick()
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
