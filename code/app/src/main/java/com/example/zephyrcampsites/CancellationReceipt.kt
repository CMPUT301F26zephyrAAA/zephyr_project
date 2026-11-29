// Formats the server-confirmed cancellation for display, notification, and CSV export.
package com.example.zephyrcampsites

import java.io.Serializable
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

// AI Citation [AI-57]
// OpenAI, Codex, US 01.07.02, 2026-11-29. Formats the cancellation receipt from committed data.
// See Bhav's entry in the team's AI Documentation Google Doc.
/**
 * Receipt for an entrant's completed cancellation.
 *
 * @property reservationId ID of the cancelled booking.
 * @property campsiteName Name of the booked campsite.
 * @property checkIn Formatted check-in date.
 * @property checkout Formatted checkout date.
 * @property cancelledAtMillis Server-confirmed cancellation time in epoch milliseconds.
 */
internal data class CancellationReceipt(
    val reservationId: String,
    val campsiteName: String,
    val checkIn: String,
    val checkout: String,
    val cancelledAtMillis: Long
) : Serializable {
    val filename = reservationCsvFilename("cancellation", reservationId)

    /** Returns the saved cancellation time in the device's current time zone. */
    fun displayCancellationTime(): String {
        return SimpleDateFormat("MMM d, yyyy 'at' HH:mm z", Locale.CANADA)
            .format(Date(cancelledAtMillis))
    }

    /** Returns a CSV row with the original booking dates and a UTC cancellation time. */
    fun csv(): String {
        val utcFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val cancelledAtUtc = utcFormat.format(Date(cancelledAtMillis))
        return reservationCsv(
            headers = "Reservation ID,Campsite Name,Check-in,Check-out,Cancellation Time (UTC)",
            fields = listOf(reservationId, campsiteName, checkIn, checkout, cancelledAtUtc)
        )
    }

    /** Returns the booking and cancellation details for the expanded notification. */
    fun notificationText(): String {
        return "$campsiteName\n$checkIn to $checkout\n" +
            "Cancelled on ${displayCancellationTime()}\nReservation ID: $reservationId"
    }

    companion object {
        /** Builds a receipt only for a saved cancellation by the reservation's entrant. */
        fun fromSavedCancellation(reservation: ReservedUser, campsite: Campsite?): CancellationReceipt? {
            val cancelledAt = reservation.entrantCancellationTime(reservation.accountId) ?: return null
            return from(reservation, campsite, cancelledAt)
        }

        /**
         * Builds the receipt from a booking and the cancellation time returned by Firebase.
         *
         * @param reservation Booking whose cancellation was confirmed.
         * @param campsite Current campsite details, if available.
         * @param cancelledAt Server-confirmed cancellation time.
         * @param deviceTimeZone Fallback for older bookings without a saved time zone.
         * @return Receipt with the original booking dates, or null for an incomplete booking.
         */
        fun from(
            reservation: ReservedUser,
            campsite: Campsite?,
            cancelledAt: Date,
            deviceTimeZone: TimeZone = TimeZone.getDefault()
        ): CancellationReceipt? {
            val start = reservation.bookedPeriodStart ?: return null
            val end = reservation.bookedPeriodEnd ?: return null
            if (reservation.id.isBlank() || !start.before(end)) {
                return null
            }

            val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.CANADA).apply {
                timeZone = reservation.bookingTimeZone?.let(TimeZone::getTimeZone) ?: deviceTimeZone
            }
            return CancellationReceipt(
                reservationId = reservation.id,
                campsiteName = reservation.bookedCampsiteName?.takeIf(String::isNotBlank)
                    ?: campsite?.name?.takeIf(String::isNotBlank) ?: "Campsite unavailable",
                checkIn = dateFormat.format(start),
                checkout = dateFormat.format(end),
                cancelledAtMillis = cancelledAt.time
            )
        }
    }
}
