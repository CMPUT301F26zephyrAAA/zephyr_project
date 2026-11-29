// Checks the Android push tap and reservation calendar against local Firebase.
// AI Citation [AI-53]
// OpenAI, Codex, US 01.03.01, 2026-11-28. See the team AI Documentation Google Doc.
package com.example.zephyrcampsites

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.os.Build
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import com.google.firebase.functions.FirebaseFunctions
import java.util.Calendar
import java.util.Date
import java.util.UUID
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Requires the demo app configuration and reversed local Firebase emulator ports. */
@RunWith(AndroidJUnit4::class)
class LotteryWinPushNavigationTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun opensTheWinningLotteryFromColdAndWarmTaps() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(InstrumentationRegistry.getArguments().getString("winnerPushEmulator") == "true")
        val app = FirebaseApp.getInstance()
        assertEquals("demo-zephyr-notifications", app.options.projectId)
        val auth = FirebaseAuth.getInstance(app)
        auth.useEmulator("127.0.0.1", 9099)
        val firestore = FirebaseFirestore.getInstance(app)
        firestore.useEmulator("127.0.0.1", 8082)
        val functions = FirebaseFunctions.getInstance(app)
        functions.useEmulator("127.0.0.1", 5001)

        auth.signOut()
        val user = checkNotNull(await(auth.signInAnonymously()).user)
        val account = Account("auth_${user.uid}", notificationsEnabled = false)
        val context = instrumentation.targetContext
        val manager = context.getSystemService(NotificationManager::class.java)
        val suffix = UUID.randomUUID().toString().take(8)
        val now = System.currentTimeMillis()
        val day = TimeUnit.DAYS.toMillis(1)
        val checkIn = Calendar.getInstance().apply {
            add(Calendar.DAY_OF_MONTH, 2)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val checkout = (checkIn.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, 1) }
        val rules = "Quiet hours start at 10 pm."
        val campsite = Campsite((UUID.randomUUID().hashCode() and Int.MAX_VALUE).toString()).apply {
            name = "Whispering Pines"
            ownerID = account.id
            maxOccupancy = 4
            pricePerNight = 65.25
            this.rules = rules
            bookingPeriodStart = Date(now)
            bookingPeriodEnd = Date(now + 10 * day)
        }
        val lottery = Lottery("winning-$suffix").apply {
            lotteryName = "Autumn Pines Draw"
            campsiteId = campsite.id
            drawCompleted = true
            drawStatus = "COMPLETED"
            bookingStart = checkIn.timeInMillis
            bookingEnd = now + 7 * day
        }
        val landing = LotteryWinDestination(account.id, lottery.id)
        val profile = firestore.document("accounts/${account.id}")
        val site = firestore.document("campsite/${campsite.id}")
        val draw = firestore.document("lottery/${lottery.id}")
        val result = firestore.document("lotteryDrawResults/${lottery.id}")
        val entry = firestore.document("waitingList/${lottery.id}_${account.id}")
        val lock = firestore.document("lotteryBookingLocks/${campsite.id}")
        val fixtures = listOf(profile, site, draw, result, entry, lock)
        val bookings = firestore.collection("reservation").whereEqualTo("lotteryId", lottery.id)
        val pushTag = "${account.id}:${lottery.id}"
        val secondLotteryId = "second-$suffix"
        val secondPushTag = "${account.id}:$secondLotteryId"
        val body = "You won a reservation opportunity at Whispering Pines."

        try {
            await(firestore.batch()
                .set(profile, account)
                .set(site, campsite)
                .set(draw, lottery)
                .set(result, mapOf("winnerIds" to listOf(account.id), "completedAt" to now))
                .set(entry, mapOf(
                    "accountId" to account.id,
                    "lotteryId" to lottery.id,
                    "drawStatus" to "WINNER"
                ))
                .commit())
            await(functions.getHttpsCallable("listLotteryBookingAvailability")
                .call(mapOf("lotteryId" to lottery.id, "campsiteId" to campsite.id)))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                instrumentation.uiAutomation.grantRuntimePermission(
                    context.packageName, Manifest.permission.POST_NOTIFICATIONS
                )
            }

            ActivityScenario.launch<MainActivity>(landing.toIntent(context)).use {
                assertCalendar()
                compose.onNodeWithText("‹ Back").performClick()
                waitForText("Browse Campsites")
                compose.onNodeWithText("Browse Campsites").performClick()
                val campsiteRow = "CampsiteRow${campsite.id}"
                compose.waitUntil(20_000) {
                    compose.onAllNodes(hasTestTag(campsiteRow)).fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithTag(campsiteRow).performClick()
                waitForText("Congratulations! You won the lottery.")

                val data = mapOf(
                    "type" to "lottery_win",
                    "lotteryId" to lottery.id,
                    "body" to body,
                    "accountId" to account.id,
                    "deliveryId" to now.toString(),
                    "expiresAt" to (now + day).toString()
                )
                LotteryWinPush.post(context, data)
                assertTrue(manager.activeNotifications.none { it.tag == pushTag })
                LotteryWinPush.updatePreference(context, account.copy(notificationsEnabled = true))
                LotteryWinPush.post(context, data + ("accountId" to "auth_other"))
                assertTrue(manager.activeNotifications.none { it.tag == "auth_other:${lottery.id}" })

                LotteryWinPush.post(context, data)
                compose.waitUntil(5_000) { manager.activeNotifications.any { it.tag == pushTag } }
                val notification = manager.activeNotifications.single { it.tag == pushTag }.notification
                assertEquals(body, notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
                notification.contentIntent.send()
                assertCalendar()
                compose.onNodeWithText("‹ Back").performClick()
                waitForText("Congratulations! You won the lottery.")

                manager.cancel(pushTag, 0)
                compose.waitUntil(5_000) { manager.activeNotifications.none { it.tag == pushTag } }
                LotteryWinPush.post(context, data)
                LotteryWinPush.post(context, data + ("lotteryId" to secondLotteryId))
                compose.waitUntil(5_000) { manager.activeNotifications.any { it.tag == secondPushTag } }
                assertTrue(manager.activeNotifications.none { it.tag == pushTag })

                // AI Citation [AI-55] (Bhav Saluja). Books through campsite details.
                // See the team AI Documentation Google Doc.
                compose.onNodeWithText("View Available Dates").performScrollTo().performClick()
                assertCalendar()
                compose.onNodeWithTag("ReservationDate_${checkIn.timeInMillis}").performScrollTo().performClick()
                compose.onNodeWithTag("ReservationDate_${checkout.timeInMillis}").performScrollTo().performClick()
                val confirm = compose.onNodeWithTag("ConfirmReservation")
                confirm.performScrollTo().assertIsNotEnabled()
                compose.onNode(hasAnyAncestor(hasTestTag("ReservationDatePicker")) and hasText(rules))
                    .performScrollTo().assertExists()
                compose.onNodeWithText("I have read and agree to the campsite rules and policies.")
                    .performScrollTo().performClick()
                compose.onNodeWithTag("ReservationGuestCount").performScrollTo().performTextInput("2")
                confirm.performScrollTo().performClick()
                waitForText("Reservation confirmed")
                compose.onNodeWithText("Done").performScrollTo().performClick()
                waitForText("Reservation confirmed. View it in My Trips.")
                val booking = await(bookings.get(Source.SERVER)).documents.single()
                assertEquals(account.id, booking.getString("rulesAcknowledgment.entrantId"))
                assertEquals(booking.id, booking.getString("rulesAcknowledgment.reservationId"))
                assertEquals(rules, booking.getString("rulesAcknowledgment.rulesText"))
                checkNotNull(booking.getTimestamp("rulesAcknowledgment.acknowledgedAt"))
            }
        } finally {
            manager.cancel(pushTag, 0)
            manager.cancel(secondPushTag, 0)
            val bookedRecords = await(bookings.get(Source.SERVER)).documents.map { it.reference }
            await(firestore.batch().apply { (fixtures + bookedRecords).forEach { delete(it) } }.commit())
            await(user.delete())
            auth.signOut()
        }
    }

    private fun assertCalendar() {
        waitForText("Select Reservation Dates")
        compose.onNode(hasAnyAncestor(hasTestTag("ReservationDatePicker")) and hasText("Whispering Pines"))
            .assertExists()
        waitForText("Choose a check-in date. Booked and owner-blocked dates are unavailable.")
    }

    private fun waitForText(text: String) {
        try {
            compose.waitUntil(20_000) {
                compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()
            }
        } catch (error: ComposeTimeoutException) {
            throw AssertionError("Could not find '$text'.", error)
        }
    }

    private fun <T> await(task: Task<T>): T = Tasks.await(task, 15, TimeUnit.SECONDS)
}
