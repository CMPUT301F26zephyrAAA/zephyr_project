// Tests date selection and calendar-day boundaries in the booking picker.
package com.example.zephyrcampsites

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/** Verifies calendar-day availability for winning entrants. */
class LotteryBookingPickerControllerTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private val december = ReservationBookingMonth(2026, Calendar.DECEMBER)

    private fun day(dayOfMonth: Int): Long {
        return LotteryBookingPickerController.dayStartMillis(december, dayOfMonth, utc)
    }

    // AI Citation [AI-16-Bhav]. Covers daylight-saving changes at local midnight.
    // See Bhav's entry in the team AI Documentation.
    @Test
    fun repeatedMidnightUsesTheFirstInstantOfTheDay() {
        val havana = TimeZone.getTimeZone("America/Havana")
        val november = ReservationBookingMonth(2021, Calendar.NOVEMBER)
        val previousDay = utcMillis(Calendar.NOVEMBER, 6, 4)
        val firstMidnight = utcMillis(Calendar.NOVEMBER, 7, 4)
        val secondMidnight = utcMillis(Calendar.NOVEMBER, 7, 5)
        val nextDay = utcMillis(Calendar.NOVEMBER, 8, 5)
        val availability = LotteryBookingAvailability(previousDay, nextDay, emptyList())
        val now = utcMillis(Calendar.NOVEMBER, 5, 4)

        assertEquals(firstMidnight, LotteryBookingPickerController.dayStartMillis(november, 7, havana))
        assertEquals(firstMidnight, LotteryBookingPickerController.dayStartMillis(secondMidnight, havana))
        assertEquals(
            setOf(previousDay, firstMidnight),
            LotteryBookingPickerController.availableDayStarts(november, availability, havana, now)
        )
        assertEquals(
            setOf(firstMidnight, nextDay),
            LotteryBookingPickerController.availableCheckoutDayStarts(
                november, previousDay, availability, havana, now
            )
        )
        assertFalse(
            LotteryBookingPickerController.isAvailableStay(
                secondMidnight, nextDay, availability, havana, now
            )
        )
    }

    @Test
    fun aSkippedMidnightDoesNotShiftTheNextDayStart() {
        val havana = TimeZone.getTimeZone("America/Havana")
        val march = ReservationBookingMonth(2021, Calendar.MARCH)
        val checkIn = utcMillis(Calendar.MARCH, 14, 5)
        val checkout = utcMillis(Calendar.MARCH, 15, 4)
        val availability = LotteryBookingAvailability(checkIn, checkout, emptyList())
        val now = utcMillis(Calendar.MARCH, 13, 5)

        assertEquals(checkIn, LotteryBookingPickerController.dayStartMillis(march, 14, havana))
        assertEquals(
            setOf(checkIn),
            LotteryBookingPickerController.availableDayStarts(march, availability, havana, now)
        )
        assertTrue(LotteryBookingPickerController.isAvailableStay(
            checkIn, checkout, availability, havana, now
        ))
    }

    // AI Citation [AI-26-Bhav]. Both Havana midnight transitions occurred in 2021.
    // See Bhav's entry in the team AI Documentation.
    private fun utcMillis(month: Int, day: Int, hour: Int): Long {
        return Calendar.getInstance(utc).apply {
            clear()
            set(2021, month, day, hour, 0, 0)
        }.timeInMillis
    }

    @Test
    fun bookedAndOwnerBlockedDatesCannotStartAStay() {
        val availability = LotteryBookingAvailability(
            bookingStartMillis = day(10),
            bookingEndMillis = day(20),
            bookedPeriods = listOf(BookedReservationPeriod(day(12), day(15)))
        )

        val availableDays = LotteryBookingPickerController.availableDayStarts(
            month = december,
            availability = availability,
            timeZone = utc,
            nowMillis = day(1)
        )

        assertFalse(day(9) in availableDays)
        assertTrue(day(10) in availableDays)
        assertFalse(day(12) in availableDays)
        assertFalse(day(14) in availableDays)
        assertTrue(day(15) in availableDays)
        assertFalse(day(20) in availableDays)
    }

    @Test
    fun selectedStayMustBeContinuousAndUnbooked() {
        val availability = LotteryBookingAvailability(
            bookingStartMillis = day(10),
            bookingEndMillis = day(20),
            bookedPeriods = listOf(BookedReservationPeriod(day(13), day(15)))
        )

        assertTrue(
            LotteryBookingPickerController.isAvailableStay(
                day(10), day(13), availability, utc, day(1)
            )
        )
        assertFalse(
            LotteryBookingPickerController.isAvailableStay(
                day(10), day(16), availability, utc, day(1)
            )
        )
    }

    @Test
    fun checkoutCanBeBookedWhenTheStayEndsBeforeIt() {
        val availability = LotteryBookingAvailability(
            bookingStartMillis = day(10),
            bookingEndMillis = day(18),
            bookedPeriods = listOf(BookedReservationPeriod(day(12), day(14)))
        )

        val checkInDays = LotteryBookingPickerController.availableDayStarts(
            december, availability, utc, day(1)
        )
        val checkoutDays = LotteryBookingPickerController.availableCheckoutDayStarts(
            december, day(10), availability, utc, day(1)
        )

        assertFalse(day(12) in checkInDays)
        assertTrue(day(12) in checkoutDays)
        assertFalse(day(13) in checkoutDays)
    }

    @Test
    fun todayCannotStartAStayAndAnInvalidPeriodHasNoDates() {
        val futureAvailability = LotteryBookingAvailability(
            bookingStartMillis = day(10),
            bookingEndMillis = day(13),
            bookedPeriods = emptyList()
        )
        val invalidAvailability = LotteryBookingAvailability(
            bookingStartMillis = day(20),
            bookingEndMillis = day(10),
            bookedPeriods = emptyList()
        )

        val availableDays = LotteryBookingPickerController.availableDayStarts(
            december, futureAvailability, utc, day(10)
        )

        assertFalse(day(10) in availableDays)
        assertTrue(day(11) in availableDays)
        assertFalse(
            LotteryBookingPickerController.hasAnyAvailableCheckIn(
                invalidAvailability, utc, day(1)
            )
        )
    }
}
