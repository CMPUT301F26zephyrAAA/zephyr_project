// Coordinates entrant actions on reservation offers from completed draws.
package com.example.zephyrcampsites

import com.google.firebase.firestore.ListenerRegistration

/** Loads and confirms a winning entrant's reservation from the booking screen. */
interface ReservationBookingGateway {
    /** Loads available dates and the current rules for the selected campsite. */
    fun getBookingAvailability(
        lotteryId: String,
        campsiteId: String,
        onSuccess: (LotteryBookingAvailability) -> Unit,
        onError: (String) -> Unit
    )

    /** Observes changes that may require reloading dates. Remove the listener when done. */
    fun listenForBookingAvailabilityChanges(
        lotteryId: String,
        onChanged: () -> Unit,
        onError: (String) -> Unit
    ): ListenerRegistration?

    /** Saves a booking with the rules version acknowledged by the entrant. */
    fun confirmBooking(
        lotteryId: String,
        campsiteId: String,
        start: Long,
        end: Long,
        numberOfGuests: Int,
        bookingTimeZone: String,
        rulesVersion: String,
        onSuccess: (ReservationConfirmation) -> Unit,
        onError: (message: String, rulesChanged: Boolean) -> Unit
    )
}

// AI Citation [AI-24]
// OpenAI, ChatGPT assisted with the MVC controller
// and callback-based model delegation.
// AI usage and citation documented in the GitHub Wiki.

/**
 * Controller for entrant reservation-offer actions.
 */
class ReservationOfferController(private val reservationOfferModel: ReservationOfferModel) :
    ReservationBookingGateway {
    /** Requests the current bookable dates for a winning entrant and campsite. */
    override fun getBookingAvailability(
        lotteryId: String,
        campsiteId: String,
        onSuccess: (LotteryBookingAvailability) -> Unit,
        onError: (String) -> Unit
    ) {
        reservationOfferModel.getBookingAvailability(
            lotteryId = lotteryId,
            campsiteId = campsiteId,
            onSuccess = onSuccess,
            onError = onError
        )
    }

    /** Starts the Firestore listener that refreshes a winning entrant's dates. */
    override fun listenForBookingAvailabilityChanges(
        lotteryId: String,
        onChanged: () -> Unit,
        onError: (String) -> Unit
    ): ListenerRegistration? {
        return reservationOfferModel.listenForBookingAvailabilityChanges(
            lotteryId = lotteryId,
            onChanged = onChanged,
            onError = onError
        )
    }

    // Hiral - [AI-08] OpenAI ChatGPT Implement US-02.04.02
    // AI Citation [AI-54] [AI-55] (Bhav Saluja). Passes the accepted rules and returns the receipt.
    // See the team AI Documentation Google Doc.
    /** Saves the selected stay with its acknowledgment and returns the confirmation. */
    override fun confirmBooking(
        lotteryId: String,
        campsiteId: String,
        start: Long,
        end: Long,
        numberOfGuests: Int,
        bookingTimeZone: String,
        rulesVersion: String,
        onSuccess: (ReservationConfirmation) -> Unit,
        onError: (message: String, rulesChanged: Boolean) -> Unit
    ) {
        reservationOfferModel.confirmBooking(
            lotteryId, campsiteId, start, end, numberOfGuests, bookingTimeZone,
            rulesVersion, onSuccess, onError
        )
    }

    fun getEntrantDrawStatus(
        lotteryId: String,
        accountId: String,
        onResult: (String?) -> Unit,
        onError: (String) -> Unit
    ) {
        reservationOfferModel.getEntrantDrawStatus(
            lotteryId = lotteryId,
            accountId = accountId,
            onResult = onResult,
            onError = onError
        )
    }

    fun declineReservationOffer(
        lotteryId: String,
        accountId: String,
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) {
        if (lotteryId.isBlank() || accountId.isBlank()) {
            onError("Lottery or account ID is missing")
            return
        }

        reservationOfferModel.declineReservationOffer(
            lotteryId = lotteryId,
            accountId = accountId,
            onSuccess = onSuccess,
            onError = onError
        )
    }


    fun getDeclinedEntrants(
        lotteryId: String,
        onSuccess: (List<String>) -> Unit,
        onError: (String) -> Unit
    ) {
        reservationOfferModel.getDeclinedEntrants(
            lotteryId = lotteryId,
            onSuccess = onSuccess,
            onError = onError
        )
    }

}
