// Verifies entrant reservation status, tab classification, and cancellation eligibility.
package com.example.zephyrcampsites

import java.io.IOException
import java.util.Date
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock

/** Verifies entrant reservation filtering independently from owner reservation coverage. */
class ReservationsControllerTest {
    private val controller = ReservationsController()
    private val currentTime = Date(100_000L)

    private fun reservation(
        id: String,
        start: Date?,
        end: Date?,
        cancelled: Boolean = false
    ) = ReservedUser(
        id = id,
        accountId = "entrant-1",
        campsiteId = "campsite-1",
        bookedPeriodStart = start,
        bookedPeriodEnd = end,
        cancelled = cancelled
    )

    @Test
    fun activeReservationsIncludeCurrentAndUpcomingReservationsInStartOrder() {
        val current = reservation("current", Date(50_000L), Date(150_000L))
        val upcoming = reservation("upcoming", Date(200_000L), Date(300_000L))
        val completed = reservation("completed", Date(10_000L), Date(50_000L))
        val cancelled = reservation("cancelled", Date(200_000L), Date(300_000L), true)

        val results = controller.filterActiveReservations(
            listOf(upcoming, completed, cancelled, current),
            currentTime
        )

        assertEquals(listOf(current, upcoming), results)
    }

    @Test
    fun activeReservationsExcludeMissingAndInvalidBookingPeriods() {
        val missingStart = reservation("missing-start", null, Date(200_000L))
        val missingEnd = reservation("missing-end", Date(200_000L), null)
        val invalidRange = reservation("invalid-range", Date(300_000L), Date(200_000L))

        val results = controller.filterActiveReservations(
            listOf(missingStart, missingEnd, invalidRange),
            currentTime
        )

        assertTrue(results.isEmpty())
    }

    @Test
    fun pastReservationsIncludeCompletedRecordsInReverseCheckoutOrder() {
        val older = reservation("older", Date(10_000L), Date(30_000L))
        val cancelled = reservation("cancelled", Date(40_000L), Date(60_000L), true)

        val results = controller.filterPastReservations(
            listOf(older, cancelled),
            currentTime
        )

        assertEquals(listOf(cancelled, older), results)
    }

    // AI Citation [AI-56] (Bhav Saluja).
    // OpenAI, Codex, US 01.07.01, 2026-11-29. Covers dated and undated reservation history.
    // See the team AI Documentation Google Doc.
    @Test
    fun pastReservationsUseActualEndTimeAndPlaceUndatedFutureCancellationsLast() {
        val completed = reservation("completed", Date(10_000L), Date(80_000L))
        val cancelled = reservation("cancelled", Date(300_000L), Date(400_000L), cancelled = true)
            .copy(cancelledAt = Date(60_000L))
        val rejected = reservation("rejected", Date(200_000L), Date(250_000L), cancelled = true)
            .copy(rejectedByOwner = true, cancelledAt = Date(90_000L))
        val legacyPast = reservation("legacy-past", Date(40_000L), Date(70_000L), cancelled = true)
        val legacyFuture = reservation("legacy-future", Date(500_000L), Date(600_000L), cancelled = true)

        val results = controller.filterPastReservations(
            listOf(legacyFuture, cancelled, completed, legacyPast, rejected),
            currentTime
        )

        assertEquals(listOf(rejected, completed, legacyPast, cancelled, legacyFuture), results)
    }

    // AI Citation [AI-56] (Bhav Saluja).
    // OpenAI, Codex, US 01.07.01, 2026-11-29. Tests cancellation boundaries and saved states.
    // See the team AI Documentation Google Doc.
    @Test
    fun cancellationClosesExactlyAtCheckIn() {
        val start = Date(200_000L)
        val end = Date(300_000L)
        val upcoming = reservation("upcoming", start, end)

        assertTrue(canCancelReservation(upcoming, Date(start.time - 1)))
        assertFalse(canCancelReservation(upcoming, start))
        assertFalse(canCancelReservation(upcoming, end))
        assertFalse(canCancelReservation(upcoming.copy(cancelled = true), currentTime))
        assertFalse(canCancelReservation(upcoming.copy(bookedPeriodEnd = start), currentTime))
    }

    @Test
    fun cancelledAndRejectedStaysMoveToPastBeforeScheduledCheckIn() {
        val upcoming = reservation("upcoming", Date(200_000L), Date(300_000L))
        val cancelled = upcoming.copy(id = "cancelled", cancelled = true)
        val rejected = upcoming.copy(id = "rejected", status = "rejected", refundStatus = "pending")
        val records = listOf(upcoming, cancelled, rejected)

        assertEquals(listOf(upcoming), controller.filterActiveReservations(records, currentTime))
        assertEquals(listOf(cancelled, rejected), controller.filterPastReservations(records, currentTime))
        assertEquals("Rejected", rejected.displayStatus(currentTime, null))
        assertEquals("Pending", rejected.displayRefundStatus())
        assertEquals("Unavailable", cancelled.displayRefundStatus())
    }

    @Test
    fun legacyOwnerCancellationIsDistinguishedFromEntrantAndAdminCancellations() {
        val booking = reservation("booking", Date(200_000L), Date(300_000L), cancelled = true)
        val ownerId = "owner-1"

        assertEquals("Rejected", booking.copy(cancelledBy = ownerId).displayStatus(currentTime, ownerId))
        assertEquals("Cancelled", booking.copy(cancelledBy = booking.accountId).displayStatus(currentTime, ownerId))
        assertEquals("Cancelled", booking.copy(cancelledBy = "admin-1").displayStatus(currentTime, ownerId))
    }

    // AI Citation [AI-57]
    // OpenAI, Codex, US 01.07.02, 2026-11-29. Checks recovery without submitting a second cancellation.
    // See Bhav's entry in the team's AI Documentation Google Doc.
    @Test
    fun uncertainCancellationReturnsTheSavedBookingFromASingleServerRead() {
        val model = mock(ReservationsModel::class.java)
        val now = System.currentTimeMillis()
        val upcoming = reservation("upcoming", Date(now + 86_400_000L), Date(now + 172_800_000L))
        val saved = upcoming.copy(
            cancelled = true,
            cancelledBy = upcoming.accountId,
            cancelledAt = Date(now)
        )
        val responseLost = IOException("The response was lost.")
        val calls = mutableListOf<String>()
        doAnswer { invocation ->
            calls.add("cancel")
            invocation.getArgument<(Exception) -> Unit>(2)(responseLost)
            null
        }.`when`(model).cancelEntrantReservation(
            eq(upcoming.id) ?: upcoming.id, any<(Date) -> Unit>() ?: {}, any<(Exception) -> Unit>() ?: {}
        )
        doAnswer { invocation ->
            calls.add("read")
            invocation.getArgument<(ReservedUser?) -> Unit>(2)(saved)
            null
        }.`when`(model).getServerCancellation(
            eq(upcoming.id) ?: upcoming.id,
            eq(upcoming.accountId) ?: upcoming.accountId,
            any<(ReservedUser?) -> Unit>() ?: {},
            any<(Exception) -> Unit>() ?: {}
        )
        val results = mutableListOf<ReservedUser>()
        ReservationsController(model).cancelEntrantReservation(
            upcoming,
            upcoming.accountId,
            onSuccess = { results.add(it) },
            onVerificationPending = { error("Expected the server read to confirm the cancellation.") },
            onError = { throw it }
        )

        assertEquals(listOf("cancel", "read"), calls)
        assertEquals(listOf(saved), results)
    }

}
