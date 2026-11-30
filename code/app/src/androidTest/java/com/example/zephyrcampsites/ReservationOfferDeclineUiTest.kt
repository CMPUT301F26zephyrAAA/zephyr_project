// AI Citation [AI-31]
// OpenAI, ChatGPT assisted with generating Jetpack Compose
// UI tests for reservation offer decline functionality,
// including winner status, confirmation dialogs, cancellation,
// declined status, and entrant role restrictions.
// AI usage and citation documented in the GitHub Wiki.
package com.example.zephyrcampsites

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.zephyrcampsites.ui.theme.ZephyrCampsitesTheme
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.functions.FirebaseFunctions
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * UI tests for US 01.04.03 — Decline a Reservation Offer.
 *
 * Tests the existing CampsiteDetailView without changing
 * production UI code.
 *
 * Seeds an isolated signed-in entrant and their draw status in a named local emulator.
 */
@RunWith(AndroidJUnit4::class)
class ReservationOfferDeclineUiTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    // AI Citation [AI-22-Bhav]. See the team AI Documentation Google Doc.
    private val projectId = "demo-zephyr-booking"
    private val fixtures = mutableListOf<String>()
    private var session: FirebaseApp? = null

    @After
    fun clearFixtures() {
        fixtures.forEach { localFixtureRequest(projectId, 0, "DELETE", it) }
        session?.let { app ->
            FirebaseAuth.getInstance(app).currentUser?.let { user ->
                Tasks.await(user.delete(), 15, TimeUnit.SECONDS)
            }
            app.delete()
        }
    }

    /** Displays details using real reservation and membership reads for this entrant. */
    private fun showScreen(status: String = "WINNER", reserved: Boolean = false, entrantMode: Boolean = true) {
        assumeTrue(InstrumentationRegistry.getArguments().getString("reservationConfirmationEmulator") == "true")
        val suffix = UUID.randomUUID().toString()
        val lotteryId = "decline-$suffix"
        val options = FirebaseOptions.Builder().setProjectId(projectId)
            .setApplicationId("1:123456789:android:0123456789abcdef")
            .setApiKey("AIza" + suffix.replace("-", "") + "000") // Isolate the Auth SDK’s emulator routing cache.
            .build()
        val app = FirebaseApp.initializeApp(InstrumentationRegistry.getInstrumentation().targetContext, options, lotteryId)
        session = app
        val auth = FirebaseAuth.getInstance(app).apply { useEmulator("127.0.0.1", 9099) }
        val db = FirebaseFirestore.getInstance(app).apply { useEmulator("127.0.0.1", 8082) }
        val functions = FirebaseFunctions.getInstance(app).apply { useEmulator("127.0.0.1", 5001) }
        val accountId = "auth_" + checkNotNull(Tasks.await(auth.signInAnonymously(), 15, TimeUnit.SECONDS).user).uid
        fun seed(path: String, data: Map<String, Any>) {
            val fields = JSONObject()
            data.forEach { (key, value) -> fields.put(key, firestoreFixtureValue(value)) }
            localFixtureRequest(projectId, 0, "PATCH", path, JSONObject().put("fields", fields))
            fixtures.add(path)
        }
        seed("waitingList/${lotteryId}_$accountId", mapOf(
            "accountId" to accountId, "lotteryId" to lotteryId, "drawStatus" to status
        ))
        if (reserved) {
            val arrival = Instant.now().plusSeconds(86400)
            seed("reservation/$lotteryId", mapOf("accountId" to accountId, "lotteryId" to lotteryId,
                "campsiteId" to "8", "bookedPeriodStart" to arrival,
                "bookedPeriodEnd" to arrival.plusSeconds(86400), "cancelled" to false))
        }
        val campsite = Campsite("8").apply {
            name = "Pine Lake"
            location = "Edmonton"
        }

        val lottery = Lottery(lotteryId).apply {
            campsiteId = "8"
            lotteryName = "lottery draw"
            drawCompleted = true
            drawStatus = "COMPLETED"
        }

        val waitingListController =
            WaitingListController(WaitingListModel(db))

        val offerController =
            ReservationOfferController(ReservationOfferModel(db, functions))

        composeTestRule.setContent {
            ZephyrCampsitesTheme {
                CampsiteDetailView().DetailView(
                    campsite = campsite,
                    account = Account(accountId),
                    showEntrantActions = entrantMode,
                    lottery = lottery,
                    waitingListController = waitingListController,
                    reservationOfferController = offerController,
                    reservationsModel = ReservationsModel(db),
                    codeGenerator = { _, _ ->
                        error("QR generation not used in this test")
                    },
                    onBack = {}
                )
            }
        }
    }

    /**
     * Waits for an asynchronous Firestore result to
     * appear in the Compose UI.
     */
    private fun waitForText(text: String) {
        composeTestRule.waitUntil(15000) {
            composeTestRule
                .onAllNodesWithText(text)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
    }

    @Test
    fun winnerSeesWinningMessage() {
        showScreen()

        waitForText(
            "Congratulations! You won the lottery."
        )

        composeTestRule
            .onNodeWithText(
                "Congratulations! You won the lottery."
            )
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun winnerCanOpenDeclineConfirmation() {
        showScreen()

        waitForText("Decline Reservation")

        composeTestRule
            .onNodeWithText("Decline Reservation")
            .performScrollTo()
            .performClick()

        composeTestRule
            .onNodeWithText("Decline reservation?")
            .assertIsDisplayed()

        composeTestRule
            .onNodeWithText("Yes, Decline")
            .assertIsDisplayed()

        composeTestRule
            .onNodeWithText("Cancel")
            .assertIsDisplayed()
    }

    @Test
    fun cancellingDeclineKeepsOfferAvailable() {
        showScreen()

        waitForText("Decline Reservation")

        composeTestRule
            .onNodeWithText("Decline Reservation")
            .performScrollTo()
            .performClick()

        composeTestRule
            .onNodeWithText("Cancel")
            .performClick()

        composeTestRule.waitForIdle()

        composeTestRule
            .onNodeWithText("Decline reservation?")
            .assertDoesNotExist()

        composeTestRule
            .onNodeWithText("Decline Reservation")
            .assertIsDisplayed()
    }

    @Test
    fun declinedEntrantSeesDeclinedMessage() {
        showScreen(status = "DECLINED")

        waitForText(
            "You have declined this reservation opportunity."
        )

        composeTestRule
            .onNodeWithText(
                "You have declined this reservation opportunity."
            )
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun declinedEntrantCannotDeclineAgain() {
        showScreen(status = "DECLINED")

        waitForText(
            "You have declined this reservation opportunity."
        )

        composeTestRule
            .onNodeWithText("Decline Reservation")
            .assertDoesNotExist()
    }

    @Test
    fun nonEntrantCannotSeeDeclineButton() {
        showScreen(entrantMode = false)

        composeTestRule.waitForIdle()

        composeTestRule
            .onNodeWithText("Decline Reservation")
            .assertDoesNotExist()
    }


    @Test
    fun winnerWithExistingReservationCannotDecline() {
        showScreen(reserved = true)

        waitForText(
            "This lottery offer has already been used. See My Trips."
        )

        composeTestRule
            .onNodeWithText("This lottery offer has already been used. See My Trips.")
            .performScrollTo().assertIsDisplayed()

        composeTestRule
            .onNodeWithText("Decline Reservation")
            .assertDoesNotExist()
    }

}
