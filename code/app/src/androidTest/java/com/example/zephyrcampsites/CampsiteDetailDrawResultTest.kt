// AI Citation [AI-44]
// Anthropic, Claude Code assisted with the US 01.03.02 opted-out entrant UI tests.
// AI usage and citation documented in the team AI Documentation.
// Checks that an entrant who opted out of notifications still sees their lottery result.
// Run with -Pandroid.testInstrumentationRunnerArguments.drawResultFirestoreEmulator=true, the
// Firestore emulator from firebase.test.json, and adb reverse tcp:8082 tcp:8082.
// Never points at the live Firebase project.
package com.example.zephyrcampsites

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.zephyrcampsites.ui.theme.ZephyrCampsitesTheme
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.functions.FirebaseFunctions
import java.util.UUID
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Verifies the US 01.03.02 opt-out path on the real campsite details and Notifications screens. */
@RunWith(AndroidJUnit4::class)
class CampsiteDetailDrawResultTest {
    private companion object {
        const val BACKUP_TEXT = "You are on the lottery backup list."
        const val TIMEOUT_MILLIS = 15_000L
    }

    @get:Rule
    val composeTestRule = createComposeRule()

    private val suffix = UUID.randomUUID().toString()
    private val lotteryId = "draw-result-$suffix"
    private val accountId = "entrant-$suffix"
    private var registration: DocumentReference? = null

    // The entrant has joined, so the details page checks their draw result.
    private class JoinedGateway : WaitingListGateway {
        override fun isEntrantJoined(
            lotteryId: String,
            accountId: String,
            onResult: (Boolean) -> Unit,
            onError: (String) -> Unit
        ) {
            onResult(true)
        }

        override fun joinWaitingList(
            lotteryId: String,
            accountId: String,
            onSuccess: () -> Unit,
            onError: (String) -> Unit
        ) {
            onError("Joining is disabled in this test")
        }

        override fun leaveWaitingList(
            lotteryId: String,
            accountId: String,
            onSuccess: () -> Unit,
            onError: (String) -> Unit
        ) {
            onError("Leaving is disabled in this test")
        }
    }

    @Before
    fun saveRegistration() {
        assumeTrue(
            InstrumentationRegistry.getArguments()
                .getString("drawResultFirestoreEmulator") == "true"
        )
        val ref = FirebaseWorkflowFixtures.firestore
            .document("waitingList/${lotteryId}_$accountId")
        await(
            ref.set(
                mapOf(
                    "id" to "${lotteryId}_$accountId",
                    "lotteryId" to lotteryId,
                    "accountId" to accountId,
                    "drawStatus" to "WAITING",
                    "backupPosition" to 0
                )
            )
        )
        registration = ref
    }

    @After
    fun removeRegistration() {
        registration?.let { await(it.delete()) }
    }

    @Test
    fun optedOutEntrantSeesBackupResultWhenDrawFinishesOnOpenPage() {
        val ref = checkNotNull(registration)
        val offerController = ReservationOfferController(
            ReservationOfferModel(
                FirebaseWorkflowFixtures.firestore,
                FirebaseFunctions.getInstance(FirebaseWorkflowFixtures.primary)
            )
        )
        // Holds lotteries the way LotteryModel's listener does. Lottery equality only compares
        // IDs, so the list is replaced rather than holding the lottery in mutableStateOf.
        val lotteries = mutableStateListOf(lotteryWithStatus("PENDING"))

        composeTestRule.setContent {
            ZephyrCampsitesTheme {
                CampsiteDetailView().DetailView(
                    campsite = Campsite("8").apply { name = "Lakeview" },
                    codeGenerator = { _, _ -> ImageBitmap(2, 2) },
                    onBack = {},
                    account = Account(accountId, notificationsEnabled = false),
                    showEntrantActions = true,
                    lottery = lotteries.first(),
                    waitingListController = WaitingListController(JoinedGateway()),
                    reservationOfferController = offerController
                )
            }
        }
        waitForText("Joined")

        // Let the first result check finish, then save the draw result.
        Thread.sleep(2_000)
        await(ref.update(mapOf("drawStatus" to "BACKUP", "backupPosition" to 1)))

        // Without a lottery change the page does not check again, so the result is not shown yet.
        // This also fails if the first check read the saved result instead.
        Thread.sleep(2_000)
        assertTrue(textNodes(BACKUP_TEXT).isEmpty())

        // The lottery listener reports the finished draw while the page stays open.
        composeTestRule.runOnIdle {
            lotteries.clear()
            lotteries.add(lotteryWithStatus("COMPLETED"))
        }
        waitForText(BACKUP_TEXT)
    }

    @Test
    fun optedOutEntrantSeesNotificationsTurnedOff() {
        composeTestRule.setContent {
            ZephyrCampsitesTheme {
                LotteryNotificationsScreen(
                    account = Account(accountId, notificationsEnabled = false),
                    controller = LotteryNotificationController(
                        LotteryNotificationModel(
                            FirebaseFunctions.getInstance(FirebaseWorkflowFixtures.primary)
                        )
                    ),
                    onBack = {}
                )
            }
        }

        composeTestRule.onNodeWithText("Notifications are turned off in Settings.")
            .assertIsDisplayed()
    }

    /**
     * Builds the lottery shown on the details page.
     *
     * @param drawStatus Draw status saved on the lottery.
     * @return Lottery whose registration has ended.
     */
    private fun lotteryWithStatus(drawStatus: String): Lottery {
        val now = System.currentTimeMillis()
        return Lottery(lotteryId).apply {
            campsiteId = "8"
            lotteryName = "Spring Draw"
            registrationStart = now - 2 * 3_600_000L
            registrationEnd = now - 60_000L
            bookingStart = now + 10 * 86_400_000L
            bookingEnd = now + 12 * 86_400_000L
            this.drawStatus = drawStatus
            drawCompleted = drawStatus == "COMPLETED"
        }
    }

    private fun textNodes(text: String) =
        composeTestRule.onAllNodesWithText(text).fetchSemanticsNodes()

    private fun waitForText(text: String) {
        composeTestRule.waitUntil(TIMEOUT_MILLIS) { textNodes(text).isNotEmpty() }
    }

    private fun <T> await(task: Task<T>): T = Tasks.await(task, 20, TimeUnit.SECONDS)
}
