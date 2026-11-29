package com.example.zephyrcampsites

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.zephyrcampsites.ui.theme.ZephyrCampsitesTheme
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

    @Test
    fun entrantCanSelectCheckoutBoundaryAndConfirmReservation() {
        val availability = LotteryBookingAvailability(
            bookingStartMillis = day(10),
            bookingEndMillis = day(18),
            bookedPeriods = listOf(BookedReservationPeriod(day(12), day(14)))
        )
        var confirmedStay: Pair<Long, Long>? = null

        composeTestRule.setContent {
            ZephyrCampsitesTheme {
                ReservationDateSelectionContent(
                    availability = availability,
                    timeZone = utc,
                    nowMillis = day(1),
                    onConfirm = { checkIn, checkout ->
                        confirmedStay = checkIn to checkout
                    },
                    onDecline = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("ReservationDate_${day(10)}").performClick()
        composeTestRule.onNodeWithText("Choose a check-out date.", substring = true)
            .assertIsDisplayed()
        composeTestRule.onNodeWithTag("ReservationDate_${day(12)}").performClick()
        composeTestRule.onNodeWithTag("ConfirmReservation").performClick()

        composeTestRule.runOnIdle {
            assertEquals(day(10) to day(12), confirmedStay)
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
                    onConfirm = { _, _ -> error("No reservation should be available") },
                    onDecline = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("NoAvailableReservationDates").assertIsDisplayed()
        composeTestRule.onNodeWithText("Decline").assertIsDisplayed()
    }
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

}
