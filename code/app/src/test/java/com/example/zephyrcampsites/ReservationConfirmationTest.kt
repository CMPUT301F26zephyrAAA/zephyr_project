// Verifies receipt decoding for new and historical Firebase callable responses.
// AI Citation [AI-54]. See Bhav's entry in the team AI Documentation Google Doc.
package com.example.zephyrcampsites

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks that malformed response fields cannot appear as saved receipt data. */
class ReservationConfirmationTest {
    private val valid = mapOf(
        "reservationId" to "jasper-reservation",
        "campsiteName" to "Whispering Pines",
        "start" to 1_800_000_000_000L,
        "end" to 1_800_086_400_000.0,
        "numberOfGuests" to 3.0,
        "totalPriceCents" to 6525L,
        "bookingTimeZone" to "America/Edmonton",
        "cancelled" to true
    )

    @Test
    fun decodesConfirmedAndCancelledReceiptDetails() {
        val saved = checkNotNull(ReservationConfirmation.fromResponse(valid))
        assertEquals("jasper-reservation", saved.reservationId)
        assertEquals("Whispering Pines", saved.campsiteName)
        assertEquals(1_800_000_000_000L, saved.startMillis)
        assertEquals(1_800_086_400_000L, saved.endMillis)
        assertEquals(3, saved.numberOfGuests)
        assertEquals(6525L, saved.totalPriceCents)
        assertEquals("America/Edmonton", saved.bookingTimeZone)
        assertTrue(saved.cancelled)

        val free = checkNotNull(ReservationConfirmation.fromResponse(
            valid + mapOf("totalPriceCents" to 0, "cancelled" to false, "bookingTimeZone" to "GMT")
        ))
        assertEquals(0L, free.totalPriceCents)
        assertFalse(free.cancelled)
    }

    @Test
    fun rejectsMissingRequiredFieldsAndAllowsHistoricalReceiptFieldsToBeMissing() {
        for (field in listOf("reservationId", "campsiteName", "start", "end")) {
            assertNull(field, ReservationConfirmation.fromResponse(valid - field))
        }
        val history = valid - setOf("numberOfGuests", "totalPriceCents", "bookingTimeZone", "cancelled")
        val saved = checkNotNull(ReservationConfirmation.fromResponse(history))
        assertNull(saved.numberOfGuests)
        assertNull(saved.totalPriceCents)
        assertNull(saved.bookingTimeZone)
        assertFalse(saved.cancelled)
    }

    @Test
    fun rejectsMalformedFields() {
        assertNull(ReservationConfirmation.fromResponse(listOf(valid)))
        val malformed = listOf(
            "reservationId" to " ",
            "campsiteName" to 42,
            "start" to Double.NaN,
            "start" to 1_800_000_000_000.5,
            "end" to valid.getValue("start"),
            "end" to "1800086400000",
            "numberOfGuests" to 0,
            "numberOfGuests" to Int.MAX_VALUE.toLong() + 1,
            "totalPriceCents" to -1,
            "totalPriceCents" to 12.5,
            "totalPriceCents" to Double.POSITIVE_INFINITY,
            "bookingTimeZone" to "Invalid/Zone",
            "cancelled" to "false"
        )
        for ((field, value) in malformed) {
            assertNull("$field = $value", ReservationConfirmation.fromResponse(valid + (field to value)))
        }
    }
}
