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

    // AI Citation [AI-54]
    // OpenAI, Codex, US 01.05.01, 2026-11-28. Tests valid and over-capacity guest selections.
    // See Bhav's entry in the team AI Documentation Google Doc.
    // AI Citation [AI-55] (Bhav Saluja). Verifies re-acknowledgment after a policy edit.
    // See the team AI Documentation Google Doc.
    @Test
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
}
