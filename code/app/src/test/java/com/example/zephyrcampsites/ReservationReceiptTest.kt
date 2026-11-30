// Hiral - [AI-013] OpenAI ChatGPT Implementing Entrant lottery list viewing, Available dates, Reserve notifications and Reservations CSV Downloadable
// Tests receipt formatting, eligibility, output failures and notification opt-in.
package com.example.zephyrcampsites

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.Calendar
import java.util.Date
import java.util.TimeZone
import org.junit.Assert.*
import org.junit.Test

class ReservationReceiptTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private val booking = ReservedUser(
        id = "confirmation-42",
        campsiteId = "8",
        bookedPeriodStart = Date(1785542400000L),
        bookedPeriodEnd = Date(1785628800000L),
        numberOfGuests = 3,
        totalPaid = 42.5
    )
    private val campsite = Campsite("8").apply {
        name = "Kânanaskis, \"North\""
        location = "Alberta\nCanada"
        pricePerNight = 42.5
    }

    @Test
    fun csvHasExpectedHeadersAndEscapesTheCompleteReservation() {
        val csv = ReservationReceipt(booking, campsite, utc).csv()
        assertEquals(
            "Reservation ID,Campsite Name,Location,Check-in,Check-out,Guests," +
                "Total Paid (CAD),Listed Nightly Price (CAD)\r\n" +
                "\"confirmation-42\",\"Kânanaskis, \"\"North\"\"\",\"Alberta\nCanada\"," +
                "\"2026-08-01\",\"2026-08-02\",\"3\",\"42.50\",\"42.50\"\r\n",
            csv
        )
    }

    @Test
    fun missingLegacyFieldsStayBlankAndAreNotReplacedByCapacityOrRate() {
        val legacy = booking.copy(numberOfGuests = null, totalPaid = null)
        campsite.maxOccupancy = 8
        val csv = ReservationReceipt(legacy, campsite, utc).csv()
        assertTrue(csv.endsWith(",\"\",\"\",\"42.50\"\r\n"))
        assertTrue(ReservationReceipt(legacy, null, utc).csv().endsWith(",\"\",\"\",\"\"\r\n"))
    }

    @Test
    fun bookedNightlyPriceRemainsStableWhenTheListingChanges() {
        campsite.pricePerNight = 90.0
        val receipt = ReservationReceipt(
            booking.copy(totalPaid = null, bookedNightlyPrice = 42.5), campsite, utc
        )
        assertTrue(receipt.csv().contains("Total Paid (CAD),Booked Nightly Price (CAD)"))
        assertTrue(receipt.csv().endsWith(",\"3\",\"\",\"42.50\"\r\n"))
        assertTrue(receipt.notificationText().contains("Booked Nightly Price: 42.50"))
        assertEquals(42.5, receipt.bookedNightlyPrice ?: error("Missing booked rate"), 0.0)
        assertEquals(42.5, receipt.reservationCost ?: error("Missing cost"), 0.0)
        assertNull(ReservationReceipt(booking, campsite, utc).reservationCost)
    }

    @Test
    fun spreadsheetFormulasAreEscapedAndTheFilenameIsSafe() {
        campsite.name = "  =1+1"
        campsite.location = "\t@SUM(1)"
        val receipt = ReservationReceipt(booking.copy(id = "a/b.csv"), campsite, utc)
        assertTrue(receipt.csv().contains("\"'  =1+1\",\"'\t@SUM(1)\""))
        assertEquals("reservation-a_b_csv.csv", receipt.filename)
    }

    @Test
    fun datesUseTheBookingTimeZoneAcrossDaylightSaving() {
        val zone = TimeZone.getTimeZone("America/Edmonton")
        val calendar = Calendar.getInstance(zone).apply {
            clear()
            set(2026, Calendar.MARCH, 8)
        }
        val start = calendar.time
        calendar.add(Calendar.DAY_OF_MONTH, 1)
        val stay = booking.copy(
            bookedPeriodStart = start,
            bookedPeriodEnd = calendar.time,
            bookedNightlyPrice = 42.5
        )
        val receipt = ReservationReceipt(stay, campsite, zone)
        assertEquals(42.5, receipt.reservationCost ?: error("Missing cost"), 0.0)
        assertTrue(receipt.csv()
            .contains("\"2026-03-08\",\"2026-03-09\""))
    }

    @Test
    fun onlyReservationsWithValidDatesThatWereNotCancelledCanBeExported() {
        assertTrue(booking.canDownloadReceipt())
        assertFalse(booking.copy(id = "").canDownloadReceipt())
        assertFalse(booking.copy(cancelled = true).canDownloadReceipt())
        assertFalse(booking.copy(bookedPeriodStart = null).canDownloadReceipt())
        assertFalse(booking.copy(bookedPeriodEnd = booking.bookedPeriodStart).canDownloadReceipt())
    }

    @Test
    fun writeUsesUtf8AndClosesTheOutput() {
        val csv = ReservationReceipt(booking, campsite, utc).csv()
        val output = object : ByteArrayOutputStream() {
            var closed = false
            override fun close() {
                closed = true
                super.close()
            }
        }
        writeReservationCsv(csv) { output }
        assertArrayEquals(csv.toByteArray(Charsets.UTF_8), output.toByteArray())
        assertTrue(output.closed)
    }

    @Test
    fun missingOutputAndWriteOrCloseFailuresAreReported() {
        assertThrows(IOException::class.java) { writeReservationCsv("data") { null } }
        assertThrows(IOException::class.java) {
            writeReservationCsv("data") {
                object : OutputStream() {
                    override fun write(value: Int) = throw IOException("Disk full")
                }
            }
        }
        assertThrows(IOException::class.java) {
            writeReservationCsv("data") {
                object : ByteArrayOutputStream() {
                    override fun close() = throw IOException("Provider error")
                }
            }
        }
    }

    @Test
    fun notificationIncludesReservationDetailsOnlyWhenEnabled() {
        val receipt = ReservationReceipt(booking, campsite, utc)
        assertNull(reservationConfirmationMessage(false, receipt))
        val message = requireNotNull(reservationConfirmationMessage(true, receipt))
        listOf(
            campsite.name, campsite.location, "2026-08-01 to 2026-08-02",
            "Guests: 3", "Total paid: 42.50", "Reservation ID: confirmation-42"
        ).forEach { assertTrue(message.contains(it)) }
    }
}

