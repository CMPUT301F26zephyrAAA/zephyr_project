// Checks cancellation receipts against a saved reservation and server timestamp.
package com.example.zephyrcampsites

import java.time.Instant
import java.util.Date
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// AI Citation [AI-57]
// OpenAI, Codex, US 01.07.02, 2026-11-29. Tests the saved dates, UTC time, and CSV escaping.
// See Bhav's entry in the team's AI Documentation Google Doc.
class CancellationReceiptTest {
    private val reservation = ReservedUser(
        id = "stay-42",
        campsiteId = "12",
        bookedPeriodStart = Date(1796284800000L),
        bookedPeriodEnd = Date(1796371200000L),
        cancelled = true
    )
    private val cancelledAt = Date(1795975200123L)

    @Test
    fun cancellationCsvUsesTheOriginalDatesAndTheConfirmedCancellationTime() {
        val campsite = Campsite("12").apply { name = "Pine Lake, \"West Loop\"" }
        val receipt = requireNotNull(
            CancellationReceipt.from(reservation, campsite, cancelledAt, TimeZone.getTimeZone("UTC"))
        )

        assertEquals("cancellation-stay-42.csv", receipt.filename)
        assertEquals(
            "Reservation ID,Campsite Name,Check-in,Check-out,Cancellation Time (UTC)\r\n" +
                "\"stay-42\",\"Pine Lake, \"\"West Loop\"\"\",\"2026-12-03\"," +
                "\"2026-12-04\",\"2026-11-29T18:00:00.123Z\"\r\n",
            receipt.csv()
        )
    }

    @Test
    fun cancellationCsvEscapesCampsiteNamesThatCouldBeSpreadsheetFormulas() {
        val campsite = Campsite("12").apply { name = " =1+2" }
        val receipt = requireNotNull(CancellationReceipt.from(reservation, campsite, cancelledAt))

        assertEquals("\"' =1+2\"", receipt.csv().substringAfter("\"stay-42\",").substringBefore(","))
    }

    @Test
    fun stayDatesUseTheSavedZoneAndLegacyBookingsUseTheDeviceZone() {
        val booking = reservation.copy(
            bookedPeriodStart = Date.from(Instant.parse("2026-12-03T04:30:00Z")),
            bookedPeriodEnd = Date.from(Instant.parse("2026-12-04T04:30:00Z"))
        )
        val deviceZone = TimeZone.getTimeZone("Asia/Tokyo")
        val savedZoneReceipt = requireNotNull(
            CancellationReceipt.from(
                booking.copy(bookingTimeZone = "America/Edmonton"), null, cancelledAt, deviceZone
            )
        )
        val legacyReceipt = requireNotNull(
            CancellationReceipt.from(booking, null, cancelledAt, deviceZone)
        )

        assertEquals("2026-12-02", savedZoneReceipt.checkIn)
        assertEquals("2026-12-03", savedZoneReceipt.checkout)
        assertTrue(savedZoneReceipt.notificationText().contains("2026-12-02 to 2026-12-03"))
        assertTrue(savedZoneReceipt.csv().contains("\"2026-12-02\",\"2026-12-03\""))
        assertEquals("2026-12-03", legacyReceipt.checkIn)
        assertEquals("2026-12-04", legacyReceipt.checkout)
    }

    @Test
    fun bookingWithoutDatesDoesNotProduceAReceipt() {
        assertNull(
            CancellationReceipt.from(reservation.copy(bookedPeriodEnd = null), null, cancelledAt)
        )
    }

    // AI Citation [AI-57]
    // OpenAI, Codex, US 01.07.02, 2026-11-29. Verifies historical campsite names and receipt eligibility.
    // See Bhav's entry in the team's AI Documentation Google Doc.
    @Test
    fun savedCampsiteNameSurvivesRenameAndRemoval() {
        val cancelled = reservation.copy(
            accountId = "auth_entrant",
            cancelledBy = "auth_entrant",
            cancelledAt = cancelledAt,
            bookedCampsiteName = "Pine Lake"
        )
        val renamed = Campsite("12").apply { name = "Pine Lake West" }
        assertEquals("Pine Lake", CancellationReceipt.fromSavedCancellation(cancelled, renamed)?.campsiteName)
        assertEquals("Pine Lake", CancellationReceipt.fromSavedCancellation(cancelled, null)?.campsiteName)
        val legacy = cancelled.copy(bookedCampsiteName = null)
        assertEquals("Pine Lake West", CancellationReceipt.fromSavedCancellation(legacy, renamed)?.campsiteName)
    }

    @Test
    fun savedReceiptRequiresAnEntrantCancellationWithATimestamp() {
        val cancelled = reservation.copy(
            accountId = "auth_entrant",
            cancelledBy = "auth_entrant",
            cancelledAt = cancelledAt
        )
        assertEquals(cancelledAt, cancelled.entrantCancellationTime("auth_entrant"))
        assertNull(cancelled.entrantCancellationTime("auth_other"))
        assertNull(CancellationReceipt.fromSavedCancellation(cancelled.copy(cancelledAt = null), null))
        assertNull(CancellationReceipt.fromSavedCancellation(cancelled.copy(cancelledBy = "auth_owner"), null))
        assertNull(CancellationReceipt.fromSavedCancellation(cancelled.copy(status = "rejected"), null))
    }
}
