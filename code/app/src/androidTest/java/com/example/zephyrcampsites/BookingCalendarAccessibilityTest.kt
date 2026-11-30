// Checks non-color status cues on the entrant and owner booking calendars.
package com.example.zephyrcampsites

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.zephyrcampsites.ui.theme.ZephyrCampsitesTheme
import java.util.Calendar
import java.util.TimeZone
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// AI Citation [AI-58]
// OpenAI, Codex, US WF.01.01, 2026-11-29. Verifies readable date states and selection.
// See Bhav's entry in the team AI Documentation Google Doc.
@RunWith(AndroidJUnit4::class)
class BookingCalendarAccessibilityTest {
    @get:Rule
    val compose = createComposeRule()

    private val timeZone = TimeZone.getTimeZone("UTC")
    private val month = ReservationBookingMonth(2026, Calendar.DECEMBER)

    @Test
    fun entrantCalendarAnnouncesAvailabilityAndSelectionInTheDefaultPalette() {
        showEntrantCalendar()

        assertDayStatus("ReservationDate", 9, "Unavailable")
        assertDayStatus("ReservationDate", 10, "Available")
        assertDayStatus("ReservationDate", 12, "Booked")
        compose.onNodeWithTag("ReservationDate_${day(10)}").performScrollTo().performClick()
        assertDayStatus("ReservationDate", 10, "Selected")
        compose.onNodeWithTag("ReservationDate_${day(10)}").assertIsSelected()
        compose.onNodeWithText("Selected").performScrollTo().assertIsDisplayed()
    }

    // AI Citation [AI-58]
    // OpenAI, Codex, US WF.01.01 follow-up, 2026-11-29. Verifies checkout cues across a booked period.
    // See Bhav's entry in the team AI Documentation Google Doc.
    @Test
    fun entrantCalendarShowsAvailabilityForTheCurrentStep() {
        showEntrantCalendar()

        val checkIn = compose.onNodeWithTag("ReservationDate_${day(10)}")
        val bookedBoundary = compose.onNodeWithTag("ReservationDate_${day(12)}")
        val afterBooking = compose.onNodeWithTag("ReservationDate_${day(14)}")

        afterBooking.assertIsEnabled()
        assertDayStatus("ReservationDate", 14, "Available")
        checkIn.performScrollTo().performClick()

        assertDayStatus("ReservationDate", 10, "Selected")
        checkIn.assertIsSelected()
        bookedBoundary.assertIsEnabled()
        assertDayStatus("ReservationDate", 12, "Available")
        afterBooking.assertIsNotEnabled()
        assertDayStatus("ReservationDate", 14, "Unavailable")

        bookedBoundary.performScrollTo().performClick()
        bookedBoundary.assertIsSelected()
        assertDayStatus("ReservationDate", 12, "Selected")
    }

    @Test
    fun ownerCalendarAnnouncesStatusAndSelectionInAccessibilityMode() {
        compose.setContent {
            ZephyrCampsitesTheme(darkTheme = true, accessibilityMode = true) {
                OwnerBookingCalendarView(
                    campsiteName = "Whispering Pines",
                    visibleMonth = BookingCalendarMonth(2026, Calendar.DECEMBER),
                    selectedDayMillis = day(12),
                    bookedDayStarts = setOf(day(12)),
                    bookableDayStarts = setOf(day(10), day(12)),
                    hasLoadedBookings = true,
                    isRefreshing = false,
                    errorMessage = null,
                    timeZone = timeZone,
                    onPreviousMonth = {},
                    onNextMonth = {},
                    onSelectDay = {},
                    onRefresh = {},
                    onBack = {},
                    availableDayCount = 1
                )
            }
        }

        assertDayStatus("BookingCalendarDay", 9, "Unavailable")
        assertDayStatus("BookingCalendarDay", 10, "Available")
        assertDayStatus("BookingCalendarDay", 12, "Booked")
        compose.onNodeWithTag("BookingCalendarDay_${day(12)}").assertIsSelected()
        compose.onNodeWithText("Booked").performScrollTo().assertIsDisplayed()
    }

    private fun showEntrantCalendar() {
        compose.setContent {
            ZephyrCampsitesTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ReservationDateSelectionContent(
                        availability = LotteryBookingAvailability(
                            bookingStartMillis = day(10),
                            bookingEndMillis = day(18),
                            bookedPeriods = listOf(BookedReservationPeriod(day(12), day(14)))
                        ),
                        timeZone = timeZone,
                        nowMillis = day(1),
                        onConfirm = { _, _, _, _ -> },
                        onDecline = null
                    )
                }
            }
        }
    }

    private fun day(dayOfMonth: Int): Long =
        LotteryBookingPickerController.dayStartMillis(month, dayOfMonth, timeZone)

    private fun assertDayStatus(tag: String, dayOfMonth: Int, expectedStatus: String) {
        compose.onNodeWithTag("${tag}_${day(dayOfMonth)}")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expectedStatus))
    }
}
