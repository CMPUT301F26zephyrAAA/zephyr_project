// AI Citation [AI-45]
// Anthropic, Claude Code assisted with the US 01.04.02 multi-campsite win UI tests.
// AI usage and citation documented in the team AI Documentation.
// Checks that a multi-campsite winner sees every campsite, books one, and cannot book a second.
// Uses firebase.notifications.test.json with --project demo-zephyr-notifications, the
// winChoiceEmulator=true runner argument, and adb reverse for ports 8082, 9099, and 5001.
// Never points at the live Firebase project.
package com.example.zephyrcampsites

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.zephyrcampsites.ui.theme.ZephyrCampsitesTheme
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.functions.FirebaseFunctionsException
import java.net.HttpURLConnection
import java.net.URI
import java.time.Instant
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Verifies US 01.04.02 on the real chooser, calendar, and confirmLotteryBooking. */
@RunWith(AndroidJUnit4::class)
class LotteryWinChoiceTest {
    private companion object {
        const val PROJECT_ID = "demo-zephyr-notifications"
        const val DAY = 86_400_000L
        const val TIMEOUT_MILLIS = 20_000L
    }

    @get:Rule
    val composeTestRule = createComposeRule()

    private val suffix = UUID.randomUUID().toString().take(8)
    private val lotteryId = "win-choice-$suffix"
    private val names = listOf("Lakeview $suffix", "Pine Ridge $suffix", "Aspen Grove $suffix")
    private val policies = names.map { "Quiet hours at $it start at 10 pm." }
    private val siteIds = names.map { (UUID.randomUUID().hashCode() and Int.MAX_VALUE).toString() }
    private val timeZone = TimeZone.getDefault()
    private val seeded = mutableListOf<String>()

    private lateinit var app: FirebaseApp
    private lateinit var firestore: FirebaseFirestore
    private lateinit var functions: FirebaseFunctions
    private lateinit var winnerId: String
    private var bookingStart = 0L
    private var bookingEnd = 0L
    private var portOffset = 0
    private var projectId = PROJECT_ID

    @Before
    fun seedWin() {
        val arguments = InstrumentationRegistry.getArguments()
        assumeTrue(arguments.getString("winChoiceEmulator") == "true")
        portOffset = arguments.getString("reservationConfirmationPortOffset")?.toIntOrNull() ?: 0
        projectId = arguments.getString("winChoiceProjectId") ?: PROJECT_ID
        require(projectId.startsWith("demo-"))
        val options = FirebaseOptions.Builder()
            .setProjectId(projectId)
            .setApplicationId("1:123456789:android:0123456789abcdef")
            .setApiKey("AIza" + "x".repeat(35))
            .build()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        app = FirebaseApp.initializeApp(context, options, "win-choice-$suffix")
        val auth = FirebaseAuth.getInstance(app).apply { useEmulator("127.0.0.1", 9099 + portOffset) }
        firestore = FirebaseFirestore.getInstance(app).apply { useEmulator("127.0.0.1", 8082 + portOffset) }
        functions = FirebaseFunctions.getInstance(app).apply { useEmulator("127.0.0.1", 5001 + portOffset) }
        winnerId = "auth_${checkNotNull(await(auth.signInAnonymously()).user).uid}"
        await(
            firestore.document("accounts/$winnerId").set(
                mapOf(
                    "id" to winnerId,
                    "userType" to listOf("entrant", "owner"),
                    "notificationsEnabled" to true
                )
            )
        )
        seeded.add("accounts/$winnerId")

        // The emulator's clock can be a day off, so dates start after the later clock.
        val serverNow = Instant.parse(
            seed("campsite/${siteIds[0]}", mapOf("name" to names[0]))
        ).toEpochMilli()
        val base = maxOf(serverNow, System.currentTimeMillis())
        bookingStart = LotteryBookingPickerController.dayStartMillis(base + 2 * DAY, timeZone)
        bookingEnd = bookingStart + 6 * DAY

        siteIds.forEachIndexed { index, id ->
            seed(
                "campsite/$id",
                mapOf(
                    "id" to id,
                    "name" to names[index],
                    "ownerID" to "auth_owner-$suffix",
                    "rules" to policies[index],
                    "maxOccupancy" to 4,
                    "pricePerNight" to 51.25,
                    "bookingPeriodStart" to Instant.ofEpochMilli(bookingStart - DAY),
                    "bookingPeriodEnd" to Instant.ofEpochMilli(bookingEnd + DAY)
                )
            )
        }
        seed(
            "lottery/$lotteryId",
            mapOf(
                "id" to lotteryId,
                "lotteryName" to "Summer Draw $suffix",
                "campsiteId" to siteIds[0],
                "campsiteIds" to siteIds,
                "registrationStart" to serverNow - 3 * DAY,
                "registrationEnd" to serverNow - DAY,
                "bookingStart" to bookingStart,
                "bookingEnd" to bookingEnd,
                "numberOfWinners" to 1L,
                "drawCompleted" to true,
                "drawStatus" to "COMPLETED"
            )
        )
        seed(
            "waitingList/${lotteryId}_$winnerId",
            mapOf("accountId" to winnerId, "lotteryId" to lotteryId, "drawStatus" to "WINNER")
        )
        seed(
            "lotteryDrawResults/$lotteryId",
            mapOf("lotteryId" to lotteryId, "winnerIds" to listOf(winnerId))
        )
    }

    @After
    fun removeSeededRecords() {
        if (!::app.isInitialized) {
            return
        }
        val reservations = await(
            firestore.collection("reservation").whereEqualTo("accountId", winnerId).get()
        )
        reservations.documents.forEach { request("DELETE", "reservation/${it.id}") }
        seeded.forEach { request("DELETE", it) }
        request("DELETE", "lotteryBookingLocks/${siteIds[1]}")
        request("DELETE", "lotteryBookingLocks/${siteIds[0]}")
    }

    @Test
    fun winnerSeesEveryCampsiteThenBooksDatesAtTheChosenOne() {
        showChooser()

        waitForText("Choose a campsite to view its reservation dates.")
        names.forEach { composeTestRule.onNodeWithText(it).assertIsDisplayed() }

        composeTestRule.onNodeWithText(names[1]).performClick()
        composeTestRule.onNodeWithTag("ReservationDatePicker").assertIsDisplayed()

        // A calendar day is one night, so this books one night at Pine Ridge.
        val checkIn = bookingStart
        val checkout = bookingStart + DAY
        selectDay(checkIn)
        selectDay(checkout)
        // AI Citation [AI-54] [AI-55]. Confirms the rules for the selected campsite.
        // See Bhav's entry in the team AI Documentation Google Doc.
        val confirm = composeTestRule.onNodeWithTag("ConfirmReservation")
        confirm.assertIsNotEnabled()
        composeTestRule.onNodeWithText(policies[1]).performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("I have read and agree to the campsite rules and policies.")
            .performScrollTo().performClick()
        confirm.performScrollTo().assertIsNotEnabled()
        composeTestRule.onNodeWithTag("ReservationGuestCount").performScrollTo().performTextInput("2")
        confirm.performScrollTo().performClick()
        waitForText("Reservation confirmed")
        val receipt = hasAnyAncestor(hasTestTag("ReservationConfirmation"))
        composeTestRule.onNode(receipt and hasText(names[1])).assertIsDisplayed()
        composeTestRule.onNode(receipt and hasText("Total price: $51.25")).assertIsDisplayed()
        composeTestRule.onNodeWithTag("downloadReservationCsv").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Check your notifications for a copy of this confirmation.")
            .assertDoesNotExist()
        composeTestRule.onNodeWithText("Done").performScrollTo().performClick()
        waitForText("Reservation confirmed at ${names[1]}. View it in My Trips.")

        val saved = await(
            firestore.collection("reservation").whereEqualTo("accountId", winnerId).get()
        ).documents
        assertEquals(1, saved.size)
        assertEquals(siteIds[1], saved.single().getString("campsiteId"))
        assertEquals(2L, saved.single().getLong("numberOfGuests"))
        assertEquals(51.25, saved.single().getDouble("bookedNightlyPrice"))
        assertEquals(checkIn, saved.single().getTimestamp("bookedPeriodStart")?.toDate()?.time)
        assertEquals(checkout, saved.single().getTimestamp("bookedPeriodEnd")?.toDate()?.time)
        assertEquals(policies[1], saved.single().getString("rulesAcknowledgment.rulesText"))
    }

    @Test
    fun usedOfferCannotBookAnotherCampsite() {
        book(siteIds[0])

        val error = runCatching { book(siteIds[2]) }.exceptionOrNull()
        val cause = (error as? ExecutionException)?.cause as? FirebaseFunctionsException
        assertEquals(FirebaseFunctionsException.Code.ALREADY_EXISTS, cause?.code)

        showChooser()
        waitForText("This lottery offer has already been used. See My Trips.")
        assertTrue(
            composeTestRule.onAllNodesWithText(names[2]).fetchSemanticsNodes().isEmpty()
        )
    }

    @Test
    fun multiCampsiteWinOnDetailsOpensTheChooser() {
        var openedLotteryId: String? = null
        composeTestRule.setContent {
            ZephyrCampsitesTheme {
                CampsiteDetailView().DetailView(
                    campsite = Campsite(siteIds[0]).apply { name = names[0] },
                    codeGenerator = { _, _ -> ImageBitmap(2, 2) },
                    onBack = {},
                    account = Account(winnerId),
                    showEntrantActions = true,
                    lottery = winningLottery(),
                    waitingListController = WaitingListController(JoinedGateway()),
                    reservationOfferController = offerController(),
                    onChooseWinningCampsite = { openedLotteryId = it },
                    reservationsModel = ReservationsModel(firestore)
                )
            }
        }

        waitForText("Choose Campsite and Dates")
        assertTrue(
            composeTestRule.onAllNodesWithText("View Available Dates")
                .fetchSemanticsNodes().isEmpty()
        )
        composeTestRule.onNodeWithText("Choose Campsite and Dates").performScrollTo().performClick()
        composeTestRule.runOnIdle { assertEquals(lotteryId, openedLotteryId) }
    }

    // AI Citation [AI-45]
    // Anthropic, Claude Code assisted with the US 01.04.02 decline and cancellation tests.
    // AI usage and citation documented in the team AI Documentation.
    @Test
    fun winnerCanDeclineFromTheCampsiteList() {
        showChooser()
        waitForText("Choose a campsite to view its reservation dates.")

        composeTestRule.onNodeWithText("Decline Reservation").performScrollTo().performClick()
        waitForText("Decline reservation?")
        composeTestRule.onNodeWithText("Yes, Decline").performClick()

        waitForText("You have declined this reservation opportunity.")
        assertEquals("DECLINED", savedDrawStatus())
        assertTrue(textNodes(names[0]).isEmpty())
    }

    @Test
    fun winnerCanDeclineFromTheDatePicker() {
        showChooser()
        waitForText(names[1])
        composeTestRule.onNodeWithText(names[1]).performClick()

        // The picker's own Decline appears once availability has loaded.
        waitForText("Decline")
        composeTestRule.onNodeWithText("Decline").performScrollTo().performClick()
        waitForText("Decline reservation?")
        composeTestRule.onNodeWithText("Yes, Decline").performClick()

        waitForText("You have declined this reservation opportunity.")
        assertTrue(
            composeTestRule.onAllNodesWithTag("ReservationDatePicker")
                .fetchSemanticsNodes().isEmpty()
        )
        assertEquals("DECLINED", savedDrawStatus())
    }

    @Test
    fun cancellationClosesTheOfferWhileTheScreenIsOpen() {
        val lotteries = mutableStateListOf(winningLottery())
        showChooser(lotteries)
        waitForText(names[1])
        composeTestRule.onNodeWithText(names[1]).performClick()
        composeTestRule.waitUntil(TIMEOUT_MILLIS) {
            composeTestRule.onAllNodesWithTag("ReservationDatePicker")
                .fetchSemanticsNodes().isNotEmpty()
        }

        // The lottery listener reports that the owner's removal cancelled the lottery.
        composeTestRule.runOnIdle {
            lotteries.clear()
            lotteries.add(winningLottery().apply { drawStatus = "CANCELLED" })
        }

        waitForText("This lottery was cancelled, so its reservation offer is closed.")
        assertTrue(
            composeTestRule.onAllNodesWithTag("ReservationDatePicker")
                .fetchSemanticsNodes().isEmpty()
        )
        assertTrue(textNodes("Decline Reservation").isEmpty())
    }

    private fun savedDrawStatus(): String? = await(
        firestore.document("waitingList/${lotteryId}_$winnerId").get(Source.SERVER)
    ).getString("drawStatus")

    private fun textNodes(text: String) =
        composeTestRule.onAllNodesWithText(text).fetchSemanticsNodes()

    // The details page only checks the result for an entrant who joined.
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

    /**
     * Shows the campsite choice for the seeded win.
     *
     * @param lotteries Holds the lottery the way LotteryModel's listener does, so a test can
     * replace it. Lottery equality only compares IDs, so mutableStateOf would ignore an update.
     */
    private fun showChooser(
        lotteries: SnapshotStateList<Lottery> = mutableStateListOf(winningLottery())
    ) {
        composeTestRule.setContent {
            ZephyrCampsitesTheme {
                LotteryWinReservationScreen(
                    accountId = winnerId,
                    notificationsEnabled = false,
                    lottery = lotteries.first(),
                    campsites = siteIds.mapIndexed { index, id ->
                        Campsite(id).apply {
                            name = names[index]
                            maxOccupancy = 4
                            pricePerNight = 51.25
                        }
                    },
                    controller = offerController(),
                    onBack = {},
                    reservations = ReservationsModel(firestore)
                )
            }
        }
    }

    private fun offerController() =
        ReservationOfferController(ReservationOfferModel(firestore, functions))

    private fun winningLottery() = Lottery(lotteryId).apply {
        lotteryName = "Summer Draw $suffix"
        campsiteId = siteIds[0]
        campsiteIds = siteIds
        bookingStart = this@LotteryWinChoiceTest.bookingStart
        bookingEnd = this@LotteryWinChoiceTest.bookingEnd
        drawCompleted = true
        drawStatus = "COMPLETED"
    }

    /**
     * Confirms a one-night stay through the real callable.
     *
     * @param campsiteId Campsite to book.
     */
    private fun book(campsiteId: String) {
        val selectedSite = mapOf("lotteryId" to lotteryId, "campsiteId" to campsiteId)
        val availability = await(
            functions.getHttpsCallable("listLotteryBookingAvailability").call(selectedSite)
        ).data as Map<*, *>
        val rules = availability["rules"] as Map<*, *>
        await(
            functions.getHttpsCallable("confirmLotteryBooking").call(
                selectedSite + mapOf(
                    "start" to bookingStart,
                    "end" to bookingStart + DAY,
                    "numberOfGuests" to 2,
                    "bookingTimeZone" to timeZone.id,
                    "rulesAccepted" to true,
                    "rulesVersion" to (rules["version"] as String)
                )
            )
        )
    }

    /**
     * Taps a calendar day, moving to the next month if the day is there.
     *
     * @param dayStart Start of the day in the device time zone.
     */
    private fun selectDay(dayStart: Long) {
        val tag = "ReservationDate_$dayStart"
        composeTestRule.waitUntil(TIMEOUT_MILLIS) {
            composeTestRule.onAllNodesWithText(">").fetchSemanticsNodes().isNotEmpty()
        }
        if (composeTestRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty()) {
            composeTestRule.onNodeWithText(">").performScrollTo().performClick()
        }
        composeTestRule.onNodeWithTag(tag).performScrollTo().performClick()
    }

    private fun waitForText(text: String) {
        composeTestRule.waitUntil(TIMEOUT_MILLIS) {
            composeTestRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    /**
     * Writes a fixture as a trusted writer would, bypassing the emulator's rules.
     *
     * @param path Document path.
     * @param data Fields to save.
     * @return The document's server update time.
     */
    private fun seed(path: String, data: Map<String, Any>): String {
        seeded.add(path)
        val fields = JSONObject()
        data.forEach { (key, value) -> fields.put(key, firestoreValue(value)) }
        val body = request("PATCH", path, JSONObject().put("fields", fields))
        return JSONObject(body).getString("updateTime")
    }

    private fun firestoreValue(value: Any): JSONObject = when (value) {
        is String -> JSONObject().put("stringValue", value)
        is Boolean -> JSONObject().put("booleanValue", value)
        is Int, is Long -> JSONObject().put("integerValue", value.toString())
        is Double -> JSONObject().put("doubleValue", value)
        is Instant -> JSONObject().put("timestampValue", value.toString())
        is List<*> -> JSONObject().put(
            "arrayValue",
            JSONObject().put("values", JSONArray(value.map { firestoreValue(checkNotNull(it)) }))
        )
        else -> error("Unsupported fixture value $value")
    }

    private fun request(method: String, path: String, body: JSONObject? = null): String {
        val root = "projects/$projectId/databases/(default)/documents"
        val connection = URI("http://127.0.0.1:${8082 + portOffset}/v1/$root/$path").toURL()
            .openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.setRequestProperty("Authorization", "Bearer owner")
            connection.setRequestProperty("Content-Type", "application/json")
            connection.connectTimeout = 5_000
            connection.readTimeout = 5_000
            if (body != null) {
                connection.doOutput = true
                connection.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            assertEquals(200, connection.responseCode)
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun <T> await(task: Task<T>): T = Tasks.await(task, 20, TimeUnit.SECONDS)
}
