// Books real stays against the local Firebase emulators and verifies both confirmation entry points.
// AI Citation [AI-16-Bhav]
// OpenAI, Codex, US 01.05.01, 2026-11-28. See Bhav's entry in the team AI Documentation.
package com.example.zephyrcampsites

import android.Manifest
import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import com.google.firebase.functions.FirebaseFunctions
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import java.util.UUID
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Requires the demo Firebase project, test rules, and reversed emulator ports. */
@RunWith(AndroidJUnit4::class)
class ReservationConfirmationNavigationTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    // AI Citation [AI-16-Bhav]. Opens an already loaded notice after a real cancellation.
    // See Bhav's entry in the team AI Documentation.
    @Test
    fun showsSavedConfirmationWithAndWithoutNotifications() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val arguments = InstrumentationRegistry.getArguments()
        assumeTrue(arguments.getString("reservationConfirmationEmulator") == "true")
        val portOffset = arguments.getString("reservationConfirmationPortOffset")?.toIntOrNull() ?: 0
        val app = FirebaseApp.getInstance()
        val projectId = requireNotNull(app.options.projectId)
        require(projectId == "demo-zephyr-booking" || projectId == "demo-zephyr-notifications")
        val auth = FirebaseAuth.getInstance(app).apply { useEmulator("127.0.0.1", 9099 + portOffset) }
        val firestore = FirebaseFirestore.getInstance(app).apply { useEmulator("127.0.0.1", 8082 + portOffset) }
        FirebaseFunctions.getInstance(app).useEmulator("127.0.0.1", 5001 + portOffset)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.grantRuntimePermission(
                instrumentation.targetContext.packageName,
                Manifest.permission.POST_NOTIFICATIONS
            )
        }

        val checkIn = nextMonthDay(2)
        val checkout = nextMonthDay(4)
        val dateFormat = DateFormat.getDateInstance(DateFormat.MEDIUM)
        val preference = arguments.getString("confirmationNotifications")?.toBooleanStrict()
        for (enabled in preference?.let { listOf(it) } ?: listOf(true, false)) {
            auth.signOut()
            val user = checkNotNull(await(auth.signInAnonymously()).user)
            val entrant = Account("auth_${user.uid}", notificationsEnabled = enabled)
            val campsite = Campsite((UUID.randomUUID().hashCode() and Int.MAX_VALUE).toString()).apply {
                name = if (enabled) { "Whispering Pines $id" } else { "Spruce Point $id" }
                location = "Jasper, Alberta"
                ownerID = entrant.id
                maxOccupancy = 4
                pricePerNight = 65.25
                rules = "Quiet hours start at 10 pm."
                bookingPeriodStart = Date(nextMonthDay(1))
                bookingPeriodEnd = Date(nextMonthDay(8))
            }
            val lottery = Lottery("confirmation-${UUID.randomUUID()}").apply {
                lotteryName = "${campsite.name} lottery"
                campsiteId = campsite.id
                campsiteIds = listOf(campsite.id)
                registrationStart = futureDay(-3)
                registrationEnd = futureDay(-1)
                bookingStart = nextMonthDay(1)
                bookingEnd = nextMonthDay(8)
                drawCompleted = true
                drawStatus = "COMPLETED"
            }
            val profile = firestore.document("accounts/${entrant.id}")
            val site = firestore.document("campsite/${campsite.id}")
            val draw = firestore.document("lottery/${lottery.id}")
            val result = firestore.document("lotteryDrawResults/${lottery.id}")
            val entry = firestore.document("waitingList/${lottery.id}_${entrant.id}")
            val fixtures = listOf(profile, site, draw, result, entry)
            fun seed(path: String, data: Map<String, Any>) {
                val fields = JSONObject()
                data.forEach { (key, value) -> fields.put(key, firestoreFixtureValue(value)) }
                localFixtureRequest(projectId, portOffset, "PATCH", path, JSONObject().put("fields", fields))
            }
            // AI Citation [AI-22-Bhav]. Only server-owned draw fixtures use the local seed writer.
            // See the team AI Documentation Google Doc.
            await(profile.set(mapOf("id" to entrant.id, "userType" to listOf("entrant", "owner"),
                "notificationsEnabled" to enabled)))
            await(site.set(campsite))
            seed(draw.path, mapOf("id" to lottery.id, "lotteryName" to lottery.lotteryName,
                "campsiteId" to campsite.id, "campsiteIds" to lottery.campsiteIds,
                "registrationStart" to lottery.registrationStart, "registrationEnd" to lottery.registrationEnd,
                "bookingStart" to lottery.bookingStart, "bookingEnd" to lottery.bookingEnd,
                "drawCompleted" to true, "drawStatus" to "COMPLETED"))
            seed(result.path, mapOf("winnerIds" to listOf(entrant.id)))
            seed(entry.path, mapOf("accountId" to entrant.id, "lotteryId" to lottery.id, "drawStatus" to "WINNER"))

            try {
                val scenario = if (enabled) {
                    val destination = LotteryWinDestination(entrant.id, lottery.id)
                    ActivityScenario.launch<MainActivity>(destination.toIntent(instrumentation.targetContext))
                } else {
                    ActivityScenario.launch(MainActivity::class.java)
                }
                scenario.use {
                    if (!enabled) {
                        // AI Citation [AI-25-Bhav]. Wait for the signed-in entrant role to be ready.
                        // See Bhav's entry in the team AI Documentation.
                        val entrantRole = hasText("Entrant") and isEnabled()
                        compose.waitUntil(conditionDescription = "entrant role enabled", timeoutMillis = 20_000) {
                            compose.onAllNodes(entrantRole).fetchSemanticsNodes().isNotEmpty()
                        }
                        compose.onNode(entrantRole).performClick()
                        waitForText("Browse Campsites")
                        compose.onNodeWithText("Browse Campsites").performClick()
                        waitForTag("CampsiteSearch")
                        compose.onNodeWithTag("CampsiteSearch").performTextReplacement(campsite.name)
                        val row = "CampsiteRow${campsite.id}"
                        waitForTag(row)
                        compose.onNodeWithTag(row).performClick()
                        waitForText("View Available Dates")
                        compose.onNodeWithText("View Available Dates").performScrollTo().performClick()
                    }
                    waitForTag("ReservationDate_$checkIn")
                    compose.onNodeWithTag("ReservationDate_$checkIn").performClick()
                    compose.onNodeWithTag("ReservationDate_$checkout").performClick()
                    compose.onNodeWithTag("ReservationGuestCount").performScrollTo()
                        .performTextReplacement("3")
                    val confirm = compose.onNodeWithTag("ConfirmReservation")
                    confirm.assertIsNotEnabled()
                    compose.onNode(
                        hasAnyAncestor(hasTestTag("ReservationDatePicker")) and hasText(campsite.rules)
                    ).performScrollTo().assertIsDisplayed()
                    compose.onNodeWithText("I have read and agree to the campsite rules and policies.")
                        .performScrollTo().performClick()
                    confirm.performScrollTo().performClick()

                    waitForTag("ReservationConfirmation")
                    val receiptLines = listOf(
                        campsite.name,
                        "Check-in: ${dateFormat.format(Date(checkIn))}",
                        "Check-out: ${dateFormat.format(Date(checkout))}",
                        "Guests: 3",
                        "Total price: $130.50"
                    )
                    assertConfirmationText("Reservation confirmed")
                    receiptLines.forEach(::assertConfirmationText)
                    val saved = await(firestore.collection("reservation")
                        .whereEqualTo("accountId", entrant.id).get(Source.SERVER)).documents.single()
                    assertEquals(3L, saved.getLong("numberOfGuests"))
                    assertEquals(13050L, saved.getLong("totalPriceCents"))
                    assertEquals(entrant.id, saved.getString("rulesAcknowledgment.entrantId"))
                    assertEquals(saved.id, saved.getString("rulesAcknowledgment.reservationId"))
                    assertEquals(campsite.rules, saved.getString("rulesAcknowledgment.rulesText"))
                    assertTrue(saved.getString("rulesAcknowledgment.rulesVersion").orEmpty().isNotBlank())
                    checkNotNull(saved.getTimestamp("rulesAcknowledgment.acknowledgedAt"))
                    compose.onNodeWithText("Done").performScrollTo().performClick()
                    compose.onNodeWithTag("ReservationConfirmation").assertDoesNotExist()

                    if (enabled) {
                        compose.onNodeWithText("Back").performClick()
                        waitForText("Notifications")
                        compose.onNodeWithText("Notifications").performClick()
                        val notice = "Your reservation at ${campsite.name} is confirmed."
                        waitForText(notice)
                        val cancellation = TaskCompletionSource<Unit>()
                        ReservationsModel(firestore).rejectOwnerReservation(
                            saved.id,
                            "Fixture cancellation",
                            onSuccess = { cancellation.setResult(Unit) },
                            onError = { cancellation.setException(it) }
                        )
                        await(cancellation.task)
                        compose.onNodeWithText(notice).performClick()
                        waitForTag("ReservationConfirmation")
                        assertConfirmationText("Reservation cancelled")
                        receiptLines.forEach(::assertConfirmationText)
                        pressBack()
                        compose.onNodeWithTag("ReservationConfirmation").assertDoesNotExist()
                        compose.onNodeWithText(notice).assertIsDisplayed()
                    } else {
                        assertTrue(await(LotteryNotificationModel().loadReceived(entrant.id)).isEmpty())
                    }
                }
            } finally {
                val reservations = await(firestore.collection("reservation")
                    .whereEqualTo("accountId", entrant.id).get(Source.SERVER))
                (fixtures + reservations.documents.map { it.reference }).forEach {
                    localFixtureRequest(projectId, portOffset, "DELETE", it.path)
                }
                await(user.delete())
                auth.signOut()
            }
        }
    }

    private fun futureDay(offset: Int): Long {
        return localMidnight().apply { add(Calendar.DAY_OF_MONTH, offset) }.timeInMillis
    }

    private fun nextMonthDay(day: Int): Long {
        return localMidnight().apply {
            set(Calendar.DAY_OF_MONTH, day)
            add(Calendar.MONTH, 1)
        }.timeInMillis
    }

    private fun localMidnight(): Calendar {
        return Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
    }

    private fun waitForText(text: String) {
        compose.waitUntil(20_000) {
            compose.onAllNodes(hasText(text)).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
    }

    private fun waitForTag(tag: String) {
        compose.waitUntil(20_000) {
            compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
    }

    private fun assertConfirmationText(text: String) {
        compose.onNode(hasText(text) and hasAnyAncestor(hasTestTag("ReservationConfirmation")))
            .assertIsDisplayed()
    }

    private fun <T> await(task: Task<T>): T = Tasks.await(task, 15, TimeUnit.SECONDS)
}
