// Hiral - [AI-013] OpenAI ChatGPT Implementing Entrant lottery list viewing, Available dates, Reserve notifications and Reservations CSV Downloadable
// Formats confirmed reservation details for export and notification.
package com.example.zephyrcampsites

import java.io.IOException
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/** Details shown to the entrant after their reservation is confirmed. */
internal class ReservationReceipt(
    private val reservation: ReservedUser,
    campsite: Campsite?,
    timeZone: TimeZone = reservation.bookingTimeZone?.let(TimeZone::getTimeZone)
        ?: TimeZone.getDefault(),
    savedCampsiteName: String? = null
) {
    val id = reservation.id
    val campsiteName = savedCampsiteName ?: campsite?.name?.takeIf { it.isNotBlank() }.orEmpty()
    private val location = campsite?.location?.takeIf { it.isNotBlank() }.orEmpty()
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.CANADA).apply {
        this.timeZone = timeZone
    }
    private val confirmationDates = SimpleDateFormat("MM/dd/yy", Locale.CANADA).apply {
        this.timeZone = timeZone
    }
    val confirmationCheckIn = reservation.bookedPeriodStart?.let(confirmationDates::format).orEmpty()
    val confirmationCheckout = reservation.bookedPeriodEnd?.let(confirmationDates::format).orEmpty()
    val guestCount = reservation.numberOfGuests
    val bookedNightlyPrice = reservation.bookedNightlyPrice?.takeIf { it.isFinite() && it >= 0 }
    val reservationCost: Double? = bookedNightlyPrice?.let { rate ->
        val start = reservation.bookedPeriodStart
        val end = reservation.bookedPeriodEnd
        if (start != null && end != null) {
            val calendarDays = calendarDateMillis(end, timeZone) - calendarDateMillis(start, timeZone)
            val nights = TimeUnit.MILLISECONDS.toDays(calendarDays)
            (rate * nights).takeIf { nights > 0 && it.isFinite() }
        } else {
            null
        }
    }
    private val checkIn = reservation.bookedPeriodStart?.let(dateFormat::format).orEmpty()
    private val checkout = reservation.bookedPeriodEnd?.let(dateFormat::format).orEmpty()
    private val guests = reservation.numberOfGuests?.toString().orEmpty()
    private val priceLabel = if (reservation.totalPaid == null && reservation.totalPriceCents != null) {
        "Reservation Cost"
    } else {
        "Total Paid"
    }
    private val total = price(reservation.totalPaid ?: reservation.totalPriceCents?.div(100.0))
    private val nightly = price(reservation.bookedNightlyPrice ?: campsite?.pricePerNight)
    private val nightlyLabel = if (reservation.bookedNightlyPrice != null) {
        "Booked Nightly Price"
    } else {
        "Listed Nightly Price"
    }
    val filename = reservationCsvFilename("reservation", id)

    /** Returns a CSV with UTF-8 text, escaped fields and CRLF record endings. */
    fun csv(): String {
        val headers = "Reservation ID,Campsite Name,Location,Check-in,Check-out,Guests," +
            "$priceLabel (CAD),$nightlyLabel (CAD)"
        val fields = listOf(id, campsiteName, location, checkIn, checkout, guests, total, nightly)
        return reservationCsv(headers, fields)
    }

    /** Returns the details for the expanded Android notification. */
    fun notificationText(): String = listOf(
        "${campsiteName.ifEmpty { "Campsite unavailable" }} · ${location.ifEmpty { "Location unavailable" }}",
        "$checkIn to $checkout",
        "Guests: ${guests.ifEmpty { "Not recorded" }}",
        "${if (priceLabel == "Total Paid") "Total paid" else "Reservation cost"}: " +
            total.ifEmpty { "Not recorded" },
        "$nightlyLabel: ${nightly.ifEmpty { "Unavailable" }}",
        "Reservation ID: $id"
    ).joinToString("\n")

    /** Maps a booking's local date to UTC midnight so clock changes do not change the night count. */
    private fun calendarDateMillis(date: Date, timeZone: TimeZone): Long {
        val local = Calendar.getInstance(timeZone).apply { time = date }
        return Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(local.get(Calendar.YEAR), local.get(Calendar.MONTH), local.get(Calendar.DAY_OF_MONTH))
        }.timeInMillis
    }

    private fun price(amount: Double?): String =
        amount?.takeIf { it.isFinite() && it >= 0 }
            ?.let { String.format(Locale.ROOT, "%.2f", it) }.orEmpty()
}

// AI Citation [AI-54]. Uses the saved details for export and device notifications.
// See Bhav's entry in the team AI Documentation Google Doc.
/** Builds the export and device notification from the saved confirmation. */
internal fun ReservationConfirmation.toReceipt(campsite: Campsite?): ReservationReceipt {
    return ReservationReceipt(
        ReservedUser(
            id = reservationId,
            campsiteId = campsite?.id.orEmpty(),
            bookedPeriodStart = Date(startMillis),
            bookedPeriodEnd = Date(endMillis),
            cancelled = cancelled,
            numberOfGuests = numberOfGuests,
            bookedNightlyPrice = bookedNightlyPrice,
            totalPriceCents = totalPriceCents,
            bookingTimeZone = bookingTimeZone
        ),
        campsite,
        savedCampsiteName = campsiteName
    )
}

/** Returns whether this saved reservation can be exported. */
internal fun ReservedUser.canDownloadReceipt(): Boolean {
    return id.isNotBlank() && !cancelled &&
        bookedPeriodStart != null && bookedPeriodEnd != null &&
        bookedPeriodStart.before(bookedPeriodEnd)
}

// AI Citation [AI-57]
// OpenAI, Codex, US 01.07.02, 2026-11-29. Shares CSV filename and field handling between receipts.
// See Bhav's entry in the team's AI Documentation Google Doc.
/** Builds a filename from the receipt type and a sanitized reservation ID. */
internal fun reservationCsvFilename(prefix: String, id: String): String {
    return "$prefix-${id.replace(Regex("[^A-Za-z0-9_-]"), "_").take(80)}.csv"
}

/** Formats a single receipt row with CRLF record endings and escaped values. */
internal fun reservationCsv(headers: String, fields: List<String>): String {
    return "$headers\r\n${fields.joinToString(",", transform = ::csvField)}\r\n"
}

private fun csvField(value: String): String {
    /*
     * A campsite name is owner-supplied. Prefix values that spreadsheet apps
     * could otherwise interpret as formulas.
     */
    val safe = if (value.startsWith('\t') || value.startsWith('\r') ||
        value.startsWith('\n') || value.trimStart().firstOrNull() in listOf('=', '+', '-', '@')
    ) {
        "'$value"
    } else {
        value
    }
    return "\"${safe.replace("\"", "\"\"")}\""
}

/** Writes and closes the stream, propagating failures so the UI can report them. */
internal fun writeReservationCsv(csv: String, openOutput: () -> OutputStream?) {
    val output = openOutput() ?: throw IOException("No output stream for the CSV.")
    output.use { it.write(csv.toByteArray(Charsets.UTF_8)) }
}

