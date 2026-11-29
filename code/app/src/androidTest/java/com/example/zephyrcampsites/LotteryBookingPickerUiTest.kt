// Exercises date selection and required rules acknowledgment in the booking UI.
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
        var confirmedStay: Triple<Long, Long, String>? = null

        composeTestRule.setContent {
            ZephyrCampsitesTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ReservationDateSelectionContent(
                        availability = availability.value,
                        timeZone = utc,
                        nowMillis = day(1),
                        onConfirm = { checkIn, checkout, version ->
                            confirmedStay = Triple(checkIn, checkout, version)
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
        val confirm = composeTestRule.onNodeWithTag("ConfirmReservation")
        val checkbox = composeTestRule.onNodeWithText(
            "I have read and agree to the campsite rules and policies."
        )
        composeTestRule.onNodeWithText("No generators.").performScrollTo().assertIsDisplayed()
        confirm.assertIsNotEnabled()
        checkbox.performScrollTo().assertIsOff().performClick()
        confirm.assertIsEnabled()

        composeTestRule.runOnIdle {
            availability.value = availability.value.copy(
                rules = CampsiteBookingRules("No open fires.", "v2")
            )
        }
        composeTestRule.onNodeWithText("No open fires.").performScrollTo().assertIsDisplayed()
        checkbox.assertIsOff()
        confirm.assertIsNotEnabled()
        checkbox.performClick()
        confirm.performScrollTo().performClick()

        composeTestRule.runOnIdle {
            assertEquals(Triple(day(10), day(12), "v2"), confirmedStay)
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
                    onConfirm = { _, _, _ -> error("No reservation should be available") },
                    onDecline = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("NoAvailableReservationDates").assertIsDisplayed()
        composeTestRule.onNodeWithText("Decline").assertIsDisplayed()
    }
}
