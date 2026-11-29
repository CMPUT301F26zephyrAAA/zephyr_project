// Exercises date selection, party size, and required rules acknowledgment.
package com.example.zephyrcampsites

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.zephyrcampsites.ui.theme.ZephyrCampsitesTheme
import com.google.firebase.firestore.ListenerRegistration
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Calendar
import java.util.TimeZone

/** UI coverage for selecting and confirming a lottery reservation stay. */
@RunWith(AndroidJUnit4::class)
class LotteryBookingPickerUiTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val utc = TimeZone.getTimeZone("UTC")
    private val december = ReservationBookingMonth(2026, Calendar.DECEMBER)

    private fun day(dayOfMonth: Int): Long {
        return LotteryBookingPickerController.dayStartMillis(december, dayOfMonth, utc)
    }

    // AI Citation [AI-54]
    // OpenAI, Codex, US 01.05.01, 2026-11-28. Tests valid and over-capacity guest selections.
    // See Bhav's entry in the team AI Documentation Google Doc.
    // AI Citation [AI-55] (Bhav Saluja). Verifies re-acknowledgment after a policy edit.
    // See the team AI Documentation Google Doc.
    @Test
    // AI Citation [AI-55] (Bhav Saluja). Verifies re-acknowledgment after a policy edit.
    // See the team AI Documentation Google Doc.
    fun entrantCanSelectCheckoutBoundaryAndConfirmReservation() {
        val availability = mutableStateOf(
            LotteryBookingAvailability(
                bookingStartMillis = day(10),
                bookingEndMillis = day(18),
                bookedPeriods = listOf(BookedReservationPeriod(day(12), day(14))),
                rules = CampsiteBookingRules("No generators.", "v1")
            )
        )
        var confirmedStay: Triple<Long, Long, Int>? = null
        var confirmedVersion: String? = null

        composeTestRule.setContent {
            ZephyrCampsitesTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ReservationDateSelectionContent(
                        availability = availability.value,
                        timeZone = utc,
                        nowMillis = day(1),
                        maxGuests = 4,
                        onConfirm = { checkIn, checkout, guests, version ->
                            confirmedStay = Triple(checkIn, checkout, guests)
                            confirmedVersion = version
                        },
                        onDecline = {}
                    )
                }
            }
        }

        composeTestRule.onNodeWithTag("ReservationDate_${day(10)}").performClick()
        composeTestRule.onNodeWithText("Choose a check-out date.", substring = true)
            .assertIsDisplayed()
        composeTestRule.onNodeWithTag("ReservationDate_${day(12)}").performClick()
        val guests = composeTestRule.onNodeWithTag("ReservationGuestCount")
        guests.performScrollTo().performTextReplacement("5")
        val confirm = composeTestRule.onNodeWithTag("ConfirmReservation")
        val checkbox = composeTestRule.onNodeWithText(
            "I have read and agree to the campsite rules and policies."
        )
        composeTestRule.onNodeWithText("No generators.").performScrollTo().assertIsDisplayed()
        confirm.assertIsNotEnabled()
        checkbox.performScrollTo().assertIsOff().performClick()
        confirm.assertIsNotEnabled()
        guests.performScrollTo().performTextReplacement("3")
        confirm.assertIsEnabled()

        composeTestRule.runOnIdle {
            availability.value = availability.value.copy(
                rules = CampsiteBookingRules("No open fires.", "v2")
            )
        }
        composeTestRule.onNodeWithText("No open fires.").performScrollTo().assertIsDisplayed()
        checkbox.assertIsOff()
        confirm.assertIsNotEnabled()
        checkbox.performScrollTo().performClick()
        confirm.performScrollTo().performClick()

        composeTestRule.runOnIdle {
            assertEquals(Triple(day(10), day(12), 3), confirmedStay)
            assertEquals("v2", confirmedVersion)
        }
    }

    @Test
    fun noAvailableDatesShowsTheDeclineState() {
        val availability = LotteryBookingAvailability(
            bookingStartMillis = day(10),
            bookingEndMillis = day(12),
            bookedPeriods = listOf(BookedReservationPeriod(day(10), day(12)))
        )

        composeTestRule.setContent {
            ZephyrCampsitesTheme {
                ReservationDateSelectionContent(
                    availability = availability,
                    timeZone = utc,
                    nowMillis = day(1),
                    onConfirm = { _, _, _, _ -> error("No reservation should be available") },
                    onDecline = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("NoAvailableReservationDates").assertIsDisplayed()
        composeTestRule.onNodeWithText("Decline").assertIsDisplayed()
    }

    // Hiral - [AI-013] OpenAI ChatGPT Implementing Entrant lottery list viewing, Available dates, Reserve notifications and Reservations CSV Downloadable
    @Test
    fun rulesDialogRequiresAcknowledgmentBeforeConfirming() {
        val campsite = Campsite("1").apply { rules = "Quiet hours begin at 10 PM." }
        var confirmationCount = 0
        composeTestRule.setContent {
            ReservationRulesDialog(
                campsite = campsite,
                confirming = false,
                error = null,
                onDismiss = {},
                onConfirm = { confirmationCount++ }
            )
        }

        composeTestRule.onNodeWithText("Quiet hours begin at 10 PM.").assertIsDisplayed()
        composeTestRule.onNodeWithText("CONFIRM").assertIsNotEnabled()
        composeTestRule.onNodeWithText("I have read and agree to the campsite rules and policies.")
            .performClick()
        composeTestRule.onNodeWithText("CONFIRM").performClick()
        composeTestRule.runOnIdle { assertEquals(1, confirmationCount) }
    }


    // AI Citation [AI-55] (Bhav Saluja). Exercises failures in the real booking dialog.
    // See the team AI Documentation Google Doc.
    @Test
    fun acknowledgmentSaveFailureKeepsTheDialogOpenForASuccessfulRetry() {
        val gateway = BookingGateway()
        val message = "Could not save your reservation and rules acknowledgment. Try again."
        gateway.saveError = message
        var receipt: ReservationConfirmation? = null
        openDialogAndSelectStay(gateway, onConfirmed = { receipt = it })

        val confirm = composeTestRule.onNodeWithTag("ConfirmReservation")
        confirm.performScrollTo().assertIsEnabled().performClick()
        composeTestRule.onNodeWithText(message).performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("ReservationDatePicker").assertIsDisplayed()
        confirm.assertIsEnabled()
        composeTestRule.runOnIdle {
            assertEquals(null, receipt)
            assertEquals(1, gateway.saveAttempts)
            gateway.saveError = null
        }
        confirm.performScrollTo().performClick()
        composeTestRule.runOnIdle {
            assertEquals(2, gateway.saveAttempts)
            assertEquals("saved-reservation", receipt?.reservationId)
        }
    }

    @Test
    fun refreshFailureBlocksConfirmationUntilRetrySucceeds() {
        val gateway = BookingGateway()
        openDialogAndSelectStay(gateway, onConfirmed = { error("No booking should be submitted") })
        val confirm = composeTestRule.onNodeWithTag("ConfirmReservation")
        confirm.assertIsEnabled()

        composeTestRule.runOnIdle {
            gateway.refreshError = "Firebase is unavailable."
            gateway.availabilityChanged()
        }
        composeTestRule.onNodeWithText("Could not refresh dates and campsite rules.", substring = true)
            .performScrollTo().assertIsDisplayed()
        confirm.assertIsNotEnabled()

        composeTestRule.runOnIdle {
            gateway.refreshError = null
            gateway.holdRefresh = true
        }
        val retry = composeTestRule.onNodeWithText("Retry availability")
        retry.performScrollTo().performClick()
        retry.assertIsNotEnabled()
        confirm.assertIsNotEnabled()
        composeTestRule.runOnIdle { gateway.finishRefresh() }
        retry.assertDoesNotExist()
        confirm.assertIsEnabled()

        composeTestRule.runOnIdle {
            gateway.availability = gateway.availability.copy(
                rules = CampsiteBookingRules("No open fires.", "v2")
            )
            gateway.availabilityChanged()
        }
        composeTestRule.onNodeWithText("No open fires.").performScrollTo().assertIsDisplayed()
        confirm.assertIsNotEnabled()
        composeTestRule.onNodeWithText(ACKNOWLEDGMENT).performScrollTo().assertIsOff().performClick()
        confirm.assertIsEnabled()
    }

    private fun openDialogAndSelectStay(
        gateway: BookingGateway,
        onConfirmed: (ReservationConfirmation) -> Unit
    ) {
        composeTestRule.setContent {
            ZephyrCampsitesTheme {
                ReservationDateSelectionDialog(
                    lottery = Lottery("lottery"),
                    campsite = Campsite("1").apply { maxOccupancy = 4 },
                    controller = gateway,
                    otherCampsiteNames = emptyList(),
                    onDismiss = { error("The booking dialog was dismissed") },
                    onConfirmed = onConfirmed
                )
            }
        }
        composeTestRule.onNodeWithTag("ReservationDate_${gateway.checkIn}").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("ReservationDate_${gateway.checkout}").performScrollTo().performClick()
        composeTestRule.onNodeWithText(ACKNOWLEDGMENT).performScrollTo().performClick()
        val confirm = composeTestRule.onNodeWithTag("ConfirmReservation")
        confirm.performScrollTo().assertIsNotEnabled()
        val guests = composeTestRule.onNodeWithTag("ReservationGuestCount")
        guests.performScrollTo().performTextInput("2")
    }

    private class BookingGateway : ReservationBookingGateway {
        private val nextMonth = Calendar.getInstance().apply {
            add(Calendar.MONTH, 1)
        }
        private val month = ReservationBookingMonth(nextMonth.get(Calendar.YEAR), nextMonth.get(Calendar.MONTH))
        private val zone = TimeZone.getDefault()
        val checkIn = LotteryBookingPickerController.dayStartMillis(month, 5, zone)
        val checkout = LotteryBookingPickerController.dayStartMillis(month, 6, zone)
        var availability = LotteryBookingAvailability(
            checkIn,
            LotteryBookingPickerController.dayStartMillis(month, 8, zone),
            emptyList(),
            CampsiteBookingRules("No generators.", "v1")
        )
        var refreshError: String? = null
        var saveError: String? = null
        var saveAttempts = 0
        var holdRefresh = false
        lateinit var availabilityChanged: () -> Unit
        private lateinit var pendingRefresh: () -> Unit

        override fun getBookingAvailability(
            lotteryId: String,
            campsiteId: String,
            onSuccess: (LotteryBookingAvailability) -> Unit,
            onError: (String) -> Unit
        ) {
            val error = refreshError
            if (holdRefresh) {
                pendingRefresh = { onSuccess(availability) }
            } else if (error != null) {
                onError(error)
            } else {
                onSuccess(availability)
            }
        }

        override fun listenForBookingAvailabilityChanges(
            lotteryId: String,
            onChanged: () -> Unit,
            onError: (String) -> Unit
        ): ListenerRegistration? {
            availabilityChanged = onChanged
            return null
        }

        override fun confirmBooking(
            lotteryId: String,
            campsiteId: String,
            start: Long,
            end: Long,
            numberOfGuests: Int,
            bookingTimeZone: String,
            rulesVersion: String,
            onSuccess: (ReservationConfirmation) -> Unit,
            onError: (message: String, rulesChanged: Boolean) -> Unit
        ) {
            saveAttempts++
            val error = saveError
            if (error != null) {
                onError(error, false)
            } else {
                onSuccess(ReservationConfirmation(
                    "saved-reservation", "Whispering Pines", start, end,
                    numberOfGuests, 6525L, bookingTimeZone, cancelled = false
                ))
            }
        }

        fun finishRefresh() {
            holdRefresh = false
            pendingRefresh()
        }
    }

    private companion object {
        const val ACKNOWLEDGMENT = "I have read and agree to the campsite rules and policies."
    }
}
