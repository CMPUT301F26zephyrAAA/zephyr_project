// Coordinates loading and filtering reservations for entrant and owner screens.
package com.example.zephyrcampsites

import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.functions.FirebaseFunctionsException
import java.util.Date

// AI Citation [AI-15], [AI-16]
// OpenAI, ChatGPT assisted with reservation filtering,
// sorting, date validation, and testability improvements.
// AI usage and citations documented in the GitHub Wiki.
/**
 * Controller responsible for retrieving and organizing an entrant's
 * active and past campsite reservations.
 *
 * Uses ReservationsModel to retrieve reservation records from Firestore
 * and applies filtering and sorting based on reservation dates and
 * cancellation status.
 *
 * US 01.06.01 - Active Reservations
 * US 01.06.02 - Past Reservations
 *
 * @param reservationsModel Optional model used to retrieve reservation records.
 */
class ReservationsController(
    private val reservationsModel: ReservationsModel? = null
) {

    /**
     * Initializes the Firebase-backed model only when reservation
     * retrieval is needed. Filtering tests do not initialize Firebase.
     */
    private val model: ReservationsModel by lazy {
        reservationsModel ?: ReservationsModel()
    }

    internal fun loadOwnerReservations(
        onSuccess: (OwnerReservationList) -> Unit, onError: (Exception) -> Unit
    ) = model.getOwnerReservations(onSuccess, onError)

    /** Validates the active role before Firebase rechecks ownership and rejects the booking. */
    internal fun rejectOwnerReservation(
        reservation: OwnerReservation,
        owner: Account,
        reason: String,
        onSuccess: (OwnerReservationRejectionResult) -> Unit,
        onError: (Exception) -> Unit
    ) {
        if (OWNER !in owner.userType || owner.id.isBlank()) {
            onError(IllegalArgumentException("Only the campsite owner can reject this reservation."))
            return
        }
        model.rejectOwnerReservation(reservation.id, reason, onSuccess, onError)
    }

    /**
     * Filters the owner-scoped reservations returned by the callable to active stays.
     *
     * @param reservations Reservations already scoped to the signed-in owner's campsites.
     * @param currentTimeMillis Server-aligned current time in milliseconds.
     * @return Pending or confirmed reservations whose checkout has not passed.
     */
    internal fun filterActiveOwnerReservations(
        reservations: List<OwnerReservation>,
        currentTimeMillis: Long
    ): List<OwnerReservation> {
        return reservations
            .filter { reservation ->
                !reservation.isCancelled() &&
                    reservation.startMillis < reservation.endMillis &&
                    reservation.endMillis > currentTimeMillis
            }
            .sortedBy { it.startMillis }
    }

    /**
     * Filters the owner-scoped reservations returned by the callable to completed stays.
     *
     * @param reservations Reservations already scoped to the signed-in owner's campsites.
     * @param currentTimeMillis Server-aligned current time in milliseconds.
     * @return Completed, non-cancelled reservations, newest checkout first.
     */
    internal fun filterPastOwnerReservations(
        reservations: List<OwnerReservation>,
        currentTimeMillis: Long
    ): List<OwnerReservation> {
        return reservations
            .filter { reservation ->
                reservation.startMillis < reservation.endMillis &&
                    !reservation.isCancelled() &&
                    reservation.endMillis <= currentTimeMillis
            }
            .sortedByDescending { it.endMillis }
    }

    /**
     * Filters the owner-scoped reservations returned by the callable to cancellations.
     *
     * @param reservations Reservations already scoped to the signed-in owner's campsites.
     * @return Cancelled or rejected reservations ordered by their cancellation time, newest first.
     */
    internal fun filterCancelledOwnerReservations(
        reservations: List<OwnerReservation>
    ): List<OwnerReservation> {
        return reservations
            .filter { reservation ->
                reservation.startMillis < reservation.endMillis && reservation.isCancelled()
            }
            .sortedWith(
                compareByDescending<OwnerReservation> { it.cancelledAtMillis ?: Long.MIN_VALUE }
                    .thenByDescending { it.endMillis }
            )
    }

    /**
     * Retrieves all reservations for an entrant in a single request.
     * The caller can then classify active and past reservations
     * using the same cutoff time.
     */
    fun getReservations(
        accountId: String,
        onSuccess: (List<ReservedUser>) -> Unit,
        onError: (Exception) -> Unit
    ) {
        model.getEntrantReservations(
            accountId = accountId,
            onSuccess = onSuccess,
            onError = onError
        )
    }

    /** Observes server changes to the signed-in entrant's reservations. */
    internal fun observeReservations(
        accountId: String,
        onSuccess: (List<ReservedUser>) -> Unit,
        onError: (Exception) -> Unit
    ): ListenerRegistration? = model.observeEntrantReservations(accountId, onSuccess, onError)

    // AI Citation [AI-56] (Bhav Saluja).
    // OpenAI, Codex, US 01.07.01, 2026-11-29. Validates cancellation and returns the saved booking.
    // See the team AI Documentation Google Doc.
    /** Requests cancellation of the entrant's upcoming reservation. */
    internal fun cancelEntrantReservation(
        reservation: ReservedUser,
        accountId: String,
        onSuccess: (ReservedUser) -> Unit,
        onVerificationPending: () -> Unit,
        onError: (Exception) -> Unit
    ) {
        if (reservation.accountId != accountId || !canCancelReservation(reservation, Date())) {
            onError(IllegalArgumentException("This reservation can no longer be cancelled."))
            return
        }
        model.cancelEntrantReservation(
            reservationId = reservation.id,
            onSuccess = { cancelledAt ->
                onSuccess(
                    reservation.copy(
                        cancelled = true,
                        status = "cancelled",
                        cancelledBy = accountId,
                        cancelledAt = cancelledAt
                    )
                )
            },
            onError = { error ->
                reconcileCancellation(
                    reservation.id, accountId, error, onSuccess, onVerificationPending, onError
                )
            }
        )
    }

    // AI Citation [AI-57]
    // OpenAI, Codex, US 01.07.02, 2026-11-29. Recovers a committed cancellation with a lost response.
    // See Bhav's entry in the team's AI Documentation Google Doc.
    /** Verifies transport and response failures without repeating the cancellation write. */
    private fun reconcileCancellation(
        reservationId: String,
        accountId: String,
        error: Exception,
        onSuccess: (ReservedUser) -> Unit,
        onVerificationPending: () -> Unit,
        onError: (Exception) -> Unit
    ) {
        when ((error as? FirebaseFunctionsException)?.code) {
            FirebaseFunctionsException.Code.INVALID_ARGUMENT,
            FirebaseFunctionsException.Code.UNAUTHENTICATED,
            FirebaseFunctionsException.Code.PERMISSION_DENIED,
            FirebaseFunctionsException.Code.FAILED_PRECONDITION -> onError(error)
            else -> model.getServerCancellation(
                reservationId,
                accountId,
                onSuccess = { saved ->
                    if (saved != null) {
                        onSuccess(saved)
                    } else {
                        onError(error)
                    }
                },
                onError = { onVerificationPending() }
            )
        }
    }

    /**
     * Loads uncancelled bookings at the selected campsite for the owner's chat list.
     * @param owner Current owner account.
     * @param campsiteId The campsite selected in owner mode.
     * @param onSuccess Receives the bookings, including completed stays.
     * @param onError Called when the bookings cannot be loaded for this owner.
     */
    internal fun getCampsiteReservations(
        owner: Account,
        campsiteId: String,
        onSuccess: (List<OwnerReservation>) -> Unit,
        onError: (Exception) -> Unit
    ) {
        if (OWNER !in owner.userType || owner.id.isBlank()) {
            onError(IllegalArgumentException("Only the campsite owner can open these reservations."))
            return
        }
        model.getOwnerReservations(
            onSuccess = { bookings ->
                val chatBookings = bookings.reservations
                    .filter { !it.cancelled && it.entrantAccountId.isNotBlank() }
                    .sortedBy { it.startMillis }
                onSuccess(chatBookings)
            },
            onError = onError,
            campsiteId = campsiteId
        )
    }

    /**
     * Loads the confirmed bookings for one campsite's owner calendar.
     *
     * The callable verifies ownership on the server. Cancelled and malformed
     * records are excluded so calendar availability is never blocked by an
     * inactive booking.
     *
     * @param owner Current owner account.
     * @param campsiteId The campsite selected in owner mode.
     * @param onSuccess Receives confirmed bookings in check-in order.
     * @param onError Called when booking information cannot be loaded.
     */
    internal fun getCampsiteBookingCalendar(
        owner: Account,
        campsiteId: String,
        onSuccess: (List<OwnerReservation>) -> Unit,
        onError: (Exception) -> Unit
    ) {
        if (OWNER !in owner.userType || owner.id.isBlank() || campsiteId.isBlank()) {
            onError(IllegalArgumentException("Only the campsite owner can open this booking calendar."))
            return
        }

        model.getOwnerReservations(
            onSuccess = { bookings ->
                onSuccess(
                    bookings.reservations
                        .filter { reservation ->
                            !reservation.cancelled &&
                                reservation.startMillis < reservation.endMillis
                        }
                        .sortedBy { it.startMillis }
                )
            },
            onError = onError,
            campsiteId = campsiteId
        )
    }

    /**
     * Retrieves the entrant's active and upcoming reservations.
     *
     * A reservation is active or upcoming if it has not been cancelled,
     * has valid booking dates, and its end date is later than the
     * current time.
     *
     * @param accountId Current entrant's device-linked account ID.
     * @param onSuccess Called with active reservations sorted by start date.
     * @param onError Called if reservation retrieval fails.
     */
    fun getActiveReservations(
        accountId: String,
        onSuccess: (List<ReservedUser>) -> Unit,
        onError: (Exception) -> Unit
    ) {
        model.getEntrantReservations(
            accountId = accountId,
            onSuccess = { reservations ->
                onSuccess(filterActiveReservations(reservations))
            },
            onError = onError
        )
    }

    /**
     * Retrieves the entrant's past reservations.
     *
     * A reservation is considered past when its end date is at or
     * before the current time and it has not been cancelled.
     *
     * @param accountId Current entrant's device-linked account ID.
     * @param onSuccess Called with past reservations sorted by end date.
     * @param onError Called if reservation retrieval fails.
     */
    fun getPastReservations(
        accountId: String,
        onSuccess: (List<ReservedUser>) -> Unit,
        onError: (Exception) -> Unit
    ) {
        model.getEntrantReservations(
            accountId = accountId,
            onSuccess = { reservations ->
                onSuccess(filterPastReservations(reservations))
            },
            onError = onError
        )
    }

    /**
     * Filters active and upcoming reservations.
     *
     * A reservation is active or upcoming when it has not been cancelled,
     * has a valid booking period, and its checkout date is in the future.
     *
     * @param reservations Reservations to filter.
     * @param currentTime Time used to determine whether a reservation is active.
     * @return Active reservations sorted by start date, earliest first.
     */
    fun filterActiveReservations(
        reservations: List<ReservedUser>,
        currentTime: Date = Date()
    ): List<ReservedUser> {
        return reservations
            .filter { reservation ->
                val start = reservation.bookedPeriodStart
                val end = reservation.bookedPeriodEnd

                !reservation.isClosed() &&
                        start != null &&
                        end != null &&
                        start.before(end) &&
                        end.after(currentTime)
            }
            .sortedBy { it.bookedPeriodStart }
    }

    /**
     * Filters active reservations belonging to campsites
     * owned by the specified owner.
     *
     * @param reservations Reservations to filter.
     * @param campsites Available campsites.
     * @param ownerId Current owner's account ID.
     * @param currentTime Time used to determine active reservations.
     * @return Active reservations belonging to the owner.
     */
    fun filterOwnerActiveReservations(
        reservations: List<ReservedUser>,
        campsites: List<Campsite>,
        ownerId: String,
        currentTime: Date = Date()
    ): List<ReservedUser> {

        val ownerCampsiteIds = filterOwnerCampsites(
            campsites,
            ownerId
        ).map { it.id }.toSet()

        val ownerReservations = reservations.filter {
            it.campsiteId in ownerCampsiteIds
        }

        return filterActiveReservations(
            ownerReservations,
            currentTime
        )
    }

    // AI Citation [AI-56] (Bhav Saluja).
    // OpenAI, Codex, US 01.07.01, 2026-11-29. Sorts reservation history by the actual end time.
    // See the team AI Documentation Google Doc.
    /**
     * Filters completed, cancelled, and rejected reservations for Past Reservations.
     * @param reservations Reservations to filter.
     * @param currentTime Time used to determine whether a reservation is past.
     * @return Past reservations ordered by cancellation or checkout time, newest first.
     * Closed reservations with no cancellation time and a future checkout appear last.
     */
    fun filterPastReservations(
        reservations: List<ReservedUser>,
        currentTime: Date = Date()
    ): List<ReservedUser> {
        return reservations
            .filter { reservation ->
                val start = reservation.bookedPeriodStart
                val end = reservation.bookedPeriodEnd

                start != null &&
                        end != null &&
                        start.before(end) &&
                        (reservation.isClosed() || !end.after(currentTime))
            }
            .sortedByDescending { reservation ->
                val pastCheckout = reservation.bookedPeriodEnd?.takeUnless { it.after(currentTime) }
                if (reservation.isClosed()) {
                    reservation.cancelledAt ?: pastCheckout
                } else {
                    pastCheckout
                }
            }
    }
}

// AI Citation [AI-56] (Bhav Saluja).
// OpenAI, Codex, US 01.07.01, 2026-11-29. Keeps the action within the check-in cutoff.
// See the team AI Documentation Google Doc.
/** Checks whether a valid, upcoming reservation can offer entrant cancellation. */
internal fun canCancelReservation(reservation: ReservedUser, currentTime: Date): Boolean {
    val start = reservation.bookedPeriodStart ?: return false
    val end = reservation.bookedPeriodEnd ?: return false
    return reservation.id.isNotBlank() && !reservation.isClosed() &&
        start.before(end) && currentTime.before(start)
}
