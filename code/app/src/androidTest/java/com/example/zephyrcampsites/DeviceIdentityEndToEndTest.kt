// AI Citation [AI-46]
// Anthropic, Claude Code assisted with the US 01.09.01 end-to-end device identity test.
// AI usage and citation documented in the team AI Documentation.
// Launches the real MainActivity across separate app processes to check that an installation is
// identified without a login, is recognized after a real restart, and that a new installation
// gets a separate profile. Run it with scripts/run-device-identity-e2e.sh, which runs each phase
// as its own `am instrument` process. Every Firebase service is pointed at the local emulators
// before the activity starts, so nothing reaches the live project.
package com.example.zephyrcampsites

import android.content.Context
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.time.Instant
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Verifies US 01.09.01 through the real app, one phase per app process. */
@RunWith(AndroidJUnit4::class)
class DeviceIdentityEndToEndTest {
    private companion object {
        const val PHASE_ARGUMENT = "deviceIdentityPhase"
        const val TIMEOUT_MILLIS = 30_000L
        const val DAY_SECONDS = 86_400L
        const val CAMPSITE_ID = "910401"
        const val CAMPSITE_NAME = "Lakeview E2E"
        const val LOTTERY_ID = "device-e2e-lottery"
        const val STAY_ID = "device-e2e-stay"
        const val OWNER_ID = "auth_device-e2e-owner"
        const val SAVED_ID_FILE = "device-identity-e2e.txt"

        /** Words a login screen would show. None may appear on first launch. */
        val LOGIN_WORDS = listOf("Log in", "Login", "Sign in", "Sign up", "Password", "Username")
    }

    @get:Rule
    val composeTestRule = createEmptyComposeRule()

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private var scenario: ActivityScenario<MainActivity>? = null

    @After
    fun closeApp() {
        scenario?.close()
    }

    @Test
    fun firstLaunchCreatesProfileWithoutLogin() {
        startPhase("first")
        waitForRoleScreen()
        LOGIN_WORDS.forEach { word ->
            assertTrue(
                "First launch showed \"$word\"",
                composeTestRule.onAllNodesWithText(word, substring = true, ignoreCase = true)
                    .fetchSemanticsNodes().isEmpty()
            )
        }
        val accountId = signedInAccountId()
        waitForDocument("accounts/$accountId")

        // Activity for this installation: a confirmed stay, and a lottery it joins in the app.
        seedCampsiteAndLottery()
        seed(
            "reservation/$STAY_ID",
            mapOf(
                "id" to STAY_ID,
                "accountId" to accountId,
                "campsiteId" to CAMPSITE_ID,
                "lotteryId" to "device-e2e-past-lottery",
                "status" to "confirmed",
                "cancelled" to false,
                "bookedPeriodStart" to Instant.now().plusSeconds(10 * DAY_SECONDS),
                "bookedPeriodEnd" to Instant.now().plusSeconds(12 * DAY_SECONDS)
            )
        )
        openCampsiteAsEntrant()
        composeTestRule.onNodeWithText("Join Lottery").performScrollTo().performClick()
        waitForText("Joined")
        waitForDocument("waitingList/${LOTTERY_ID}_$accountId")

        // Kept in the app's own storage, which survives a restart but not clearing app data.
        File(context.filesDir, SAVED_ID_FILE).writeText(accountId)
    }

    @Test
    fun laterLaunchRestoresProfileAndActivity() {
        startPhase("later")
        waitForRoleScreen()
        val savedId = File(context.filesDir, SAVED_ID_FILE).readText()
        assertEquals(savedId, signedInAccountId())
        assertEquals(listOf(savedId), entrantProfileIds())

        composeTestRule.onNodeWithText("Entrant").performClick()
        waitForText("My Trips")
        composeTestRule.onNodeWithText("My Trips").performClick()
        waitForText(CAMPSITE_NAME)
        composeTestRule.onNodeWithText("Status: Upcoming").assertExists()

        composeTestRule.onNodeWithText("Back").performClick()
        waitForText("Browse Campsites")
        composeTestRule.onNodeWithText("Browse Campsites").performClick()
        waitForText("View Details")
        composeTestRule.onNodeWithText("View Details").performClick()
        waitForText("Joined")
        composeTestRule.onNodeWithText("Leave Waiting List").assertExists()
    }

    @Test
    fun newInstallationGetsSeparateProfile() {
        startPhase("fresh")
        try {
            waitForRoleScreen()
            val previousId = checkNotNull(
                JSONObject(request("GET", "reservation/$STAY_ID")).getJSONObject("fields")
                    .getJSONObject("accountId").getString("stringValue")
            )
            val newId = signedInAccountId()
            assertNotEquals(previousId, newId)
            waitForDocument("accounts/$newId")
            assertEquals(setOf(previousId, newId), entrantProfileIds().toSet())

            composeTestRule.onNodeWithText("Entrant").performClick()
            waitForText("My Trips")
            composeTestRule.onNodeWithText("My Trips").performClick()
            waitForText("No active reservations.")
            assertTrue(
                composeTestRule.onAllNodesWithText(CAMPSITE_NAME)
                    .fetchSemanticsNodes().isEmpty()
            )

            composeTestRule.onNodeWithText("Back").performClick()
            waitForText("Browse Campsites")
            composeTestRule.onNodeWithText("Browse Campsites").performClick()
            waitForText("View Details")
            composeTestRule.onNodeWithText("View Details").performClick()
            waitForText("Join Lottery")
        } finally {
            removeSeededData()
        }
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

    private fun openCampsiteAsEntrant() {
        composeTestRule.onNodeWithText("Entrant").performClick()
        waitForText("Browse Campsites")
        composeTestRule.onNodeWithText("Browse Campsites").performClick()
        waitForText("View Details")
        composeTestRule.onNodeWithText("View Details").performClick()
        waitForText("Join Lottery")
    }

    private fun signedInAccountId(): String {
        composeTestRule.waitUntil(TIMEOUT_MILLIS) { FirebaseAuth.getInstance().currentUser != null }
        return "auth_${checkNotNull(FirebaseAuth.getInstance().currentUser).uid}"
    }

    /** Lists the profiles created by app installations, leaving out the fixture owner. */
    private fun entrantProfileIds(): List<String> {
        val body = JSONObject(request("GET", "accounts"))
        val documents = body.optJSONArray("documents") ?: JSONArray()
        return (0 until documents.length())
            .map { documents.getJSONObject(it).getString("name").substringAfterLast('/') }
            .filter { it.startsWith("auth_") && it != OWNER_ID }
    }

    private fun seedCampsiteAndLottery() {
        val now = Instant.now()
        seed("accounts/$OWNER_ID", mapOf("id" to OWNER_ID, "name" to "Olive Owner"))
        seed(
            "campsite/$CAMPSITE_ID",
            mapOf(
                "id" to CAMPSITE_ID,
                "name" to CAMPSITE_NAME,
                "location" to "Jasper, AB",
                // Browse Campsites only lists campsites that fit at least one guest.
                "maxOccupancy" to 4L,
                "ownerID" to OWNER_ID,
                "bookingPeriodStart" to now.minusSeconds(DAY_SECONDS),
                "bookingPeriodEnd" to now.plusSeconds(60 * DAY_SECONDS)
            )
        )
        // Registration opened two days ago, since the emulator's clock can be hours behind.
        seed(
            "lottery/$LOTTERY_ID",
            mapOf(
                "id" to LOTTERY_ID,
                "lotteryName" to "Device E2E Draw",
                "campsiteId" to CAMPSITE_ID,
                "campsiteIds" to listOf(CAMPSITE_ID),
                "registrationStart" to now.minusSeconds(2 * DAY_SECONDS).toEpochMilli(),
                "registrationEnd" to now.plusSeconds(2 * DAY_SECONDS).toEpochMilli(),
                "bookingStart" to now.plusSeconds(5 * DAY_SECONDS).toEpochMilli(),
                "bookingEnd" to now.plusSeconds(9 * DAY_SECONDS).toEpochMilli(),
                "numberOfWinners" to 1L,
                "entrantCount" to 0L,
                "drawCompleted" to false,
                "drawStatus" to "PENDING"
            )
        )
    }

    private fun removeSeededData() {
        val saved = listOf(
            "reservation/$STAY_ID",
            "lottery/$LOTTERY_ID",
            "campsite/$CAMPSITE_ID",
            "accounts/$OWNER_ID"
        )
        val profiles = entrantProfileIds()
        (saved + profiles.map { "accounts/$it" } +
            profiles.map { "waitingList/${LOTTERY_ID}_$it" })
            .forEach { request("DELETE", it) }
    }

    /** Waits for the role choice. Owner appears only once the profile has loaded. */
    private fun waitForRoleScreen() {
        waitForText("Entrant")
        waitForText("Owner")
    }

    private fun waitForText(text: String) {
        composeTestRule.waitUntil(TIMEOUT_MILLIS) {
            composeTestRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitForDocument(path: String) {
        composeTestRule.waitUntil(TIMEOUT_MILLIS) { status("GET", path) == 200 }
    }

    /**
     * Writes a fixture as a trusted writer would, bypassing the emulator's rules.
     *
     * @param path Document path.
     * @param data Fields to save.
     */
    private fun seed(path: String, data: Map<String, Any>) {
        val fields = JSONObject()
        data.forEach { (key, value) -> fields.put(key, firestoreValue(value)) }
        request("PATCH", path, JSONObject().put("fields", fields))
    }

    private fun firestoreValue(value: Any): JSONObject = when (value) {
        is String -> JSONObject().put("stringValue", value)
        is Boolean -> JSONObject().put("booleanValue", value)
        is Long -> JSONObject().put("integerValue", value.toString())
        is Instant -> JSONObject().put("timestampValue", value.toString())
        is List<*> -> JSONObject().put(
            "arrayValue",
            JSONObject().put("values", JSONArray(value.map { firestoreValue(checkNotNull(it)) }))
        )
        else -> error("Unsupported fixture value $value")
    }

    private fun request(method: String, path: String, body: JSONObject? = null): String {
        val connection = open(method, path, body)
        try {
            assertEquals(200, connection.responseCode)
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun status(method: String, path: String): Int {
        val connection = open(method, path, null)
        try {
            return connection.responseCode
        } finally {
            connection.disconnect()
        }
    }

    private fun open(method: String, path: String, body: JSONObject?): HttpURLConnection {
        // The emulators run under the app's own project ID, since MainActivity uses the default app.
        val projectId = checkNotNull(FirebaseApp.getInstance().options.projectId)
        val root = "projects/$projectId/databases/(default)/documents"
        val connection = URI("http://127.0.0.1:8082/v1/$root/$path").toURL()
            .openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.setRequestProperty("Authorization", "Bearer owner")
        connection.setRequestProperty("Content-Type", "application/json")
        connection.connectTimeout = 5_000
        connection.readTimeout = 5_000
        if (body != null) {
            connection.doOutput = true
            connection.outputStream.use { it.write(body.toString().toByteArray()) }
        }
        return connection
    }
}
