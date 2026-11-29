// Formats confirmed reservation details for export and notification.
package com.example.zephyrcampsites

import java.io.IOException
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** Details shown to the entrant after their reservation is confirmed. */
internal class ReservationReceipt(
    private val reservation: ReservedUser,
    campsite: Campsite?,
    timeZone: TimeZone = TimeZone.getDefault()
) {
    val id = reservation.id
    private val name = campsite?.name?.takeIf { it.isNotBlank() }.orEmpty()
    private val location = campsite?.location?.takeIf { it.isNotBlank() }.orEmpty()
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.CANADA).apply {
        this.timeZone = timeZone
    }
    private val checkIn = reservation.bookedPeriodStart?.let(dateFormat::format).orEmpty()
    private val checkout = reservation.bookedPeriodEnd?.let(dateFormat::format).orEmpty()
    private val guests = reservation.numberOfGuests?.toString().orEmpty()
    private val total = price(reservation.totalPaid)
    private val nightly = price(campsite?.pricePerNight)
    val filename = "reservation-${id.replace(Regex("[^A-Za-z0-9_-]"), "_").take(80)}.csv"

    /** Returns a CSV with UTF-8 text, escaped fields and CRLF record endings. */
    fun csv(): String {
        val headers = "Reservation ID,Campsite Name,Location,Check-in,Check-out,Guests," +
            "Total Paid (CAD),Listed Nightly Price (CAD)"
        val fields = listOf(id, name, location, checkIn, checkout, guests, total, nightly)
        return "$headers\r\n${fields.joinToString(",") { csvField(it) }}\r\n"
    }

    /** Returns the details for the expanded Android notification. */
    fun notificationText(): String = listOf(
        "${name.ifEmpty { "Campsite unavailable" }} · ${location.ifEmpty { "Location unavailable" }}",
        "$checkIn to $checkout",
        "Guests: ${guests.ifEmpty { "Not recorded" }}",
        "Total paid: ${total.ifEmpty { "Not recorded" }}",
        "Listed nightly price: ${nightly.ifEmpty { "Unavailable" }}",
        "Reservation ID: $id"
    ).joinToString("\n")

    private fun price(amount: Double?): String =
        amount?.takeIf { it.isFinite() && it >= 0 }
            ?.let { String.format(Locale.ROOT, "%.2f", it) }.orEmpty()

    private fun csvField(value: String): String {
        // Guard spreadsheet formula prefixes in owner-supplied text.
        val safe = if (value.startsWith('\t') || value.startsWith('\r') ||
            value.startsWith('\n') || value.trimStart().firstOrNull() in listOf('=', '+', '-', '@')
        ) {
            "'$value"
        } else {
            value
        }
        return "\"${safe.replace("\"", "\"\"")}\""
    }
}

/** Returns whether this saved reservation can be exported. */
internal fun ReservedUser.canDownloadReceipt(): Boolean {
    return id.isNotBlank() && !cancelled &&
        bookedPeriodStart != null && bookedPeriodEnd != null &&
        bookedPeriodStart.before(bookedPeriodEnd)
}

/** Writes and closes the stream, propagating failures so the UI can report them. */
internal fun writeReservationCsv(csv: String, openOutput: () -> OutputStream?) {
    val output = openOutput() ?: throw IOException("No output stream for the CSV.")
    output.use { it.write(csv.toByteArray(Charsets.UTF_8)) }
}

