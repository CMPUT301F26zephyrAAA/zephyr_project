// Reads lottery offers and confirms winning reservations through Firebase.
package com.example.zephyrcampsites

import com.google.firebase.Firebase
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.firestore
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.functions.FirebaseFunctionsException
import java.io.Serializable
import java.util.TimeZone

private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L
private const val MAX_FIRESTORE_MILLIS = 253_402_300_799_999L

// AI Citation [AI-54]
// OpenAI, Codex, US 01.05.01, 2026-11-28. Decodes the saved confirmation.
// See Bhav's entry in the team AI Documentation Google Doc.
/**
 * Details returned by Firebase after a reservation is saved.
 *
 * @property reservationId Saved reservation document ID.
 * @property campsiteName Campsite name at booking time.
 * @property startMillis Check-in timestamp.
 * @property endMillis Checkout timestamp.
 * @property numberOfGuests Saved guest count, if recorded.
 * @property totalPriceCents Saved total in Canadian cents, if a price was available.
 * @property bookingTimeZone Time zone used by the booking calendar, if recorded.
 * @property cancelled Current cancellation state of the saved reservation.
 * @property bookedNightlyPrice Saved nightly rate in CAD, if recorded.
 */
data class ReservationConfirmation(
    val reservationId: String,
    val campsiteName: String,
    val startMillis: Long,
    val endMillis: Long,
    val numberOfGuests: Int?,
    val totalPriceCents: Long?,
    val bookingTimeZone: String?,
    val cancelled: Boolean,
    val bookedNightlyPrice: Double? = null
) : Serializable {
    companion object {
        /** Reads the confirmation returned by a booking or inbox callable. */
        fun fromResponse(response: Any?): ReservationConfirmation? {
            val data = response as? Map<*, *> ?: return null
            val id = data["reservationId"] as? String ?: return null
            val name = data["campsiteName"] as? String ?: return null
            val start = wholeNumber(data["start"], 0L..MAX_FIRESTORE_MILLIS) ?: return null
            val end = wholeNumber(data["end"], 0L..MAX_FIRESTORE_MILLIS) ?: return null
            if (id.isBlank() || name.isBlank() || start >= end) {
                return null
            }
            val rawGuests = data["numberOfGuests"]
            val guests = wholeNumber(rawGuests, 1L..Int.MAX_VALUE.toLong())
            val rawPrice = data["totalPriceCents"]
            val price = wholeNumber(rawPrice, 0L..MAX_SAFE_INTEGER)
            if ((rawGuests != null && guests == null) || (rawPrice != null && price == null)) {
                return null
            }
            val zone = data["bookingTimeZone"]?.let { value ->
                val zoneId = value as? String ?: return null
                if (zoneId != "GMT" && TimeZone.getTimeZone(zoneId).id == "GMT") {
                    return null
                }
                zoneId
            }
            val cancelled = data["cancelled"] ?: false
            if (cancelled !is Boolean) {
                return null
            }
            val rawRate = data["bookedNightlyPrice"]
            val rate = (rawRate as? Number)?.toDouble()?.takeIf { it.isFinite() && it >= 0 }
            if (rawRate != null && rate == null) {
                return null
            }
            return ReservationConfirmation(
                id, name, start, end, guests?.toInt(), price, zone, cancelled, rate
            )
        }

        private fun wholeNumber(value: Any?, range: LongRange): Long? {
            val number = value as? Number ?: return null
            val integer = number.toLong()
            return integer.takeIf { it in range && it.toDouble() == number.toDouble() }
        }
    }
}

/** A confirmed campsite stay that makes its occupied dates unavailable. */
data class BookedReservationPeriod(
    val startMillis: Long,
    val endMillis: Long
)

// AI Citation [AI-55] (Bhav Saluja). Binds the displayed rules to the booking request.
// See the team AI Documentation Google Doc.
// Hiral - [AI-013] OpenAI ChatGPT Implementing Entrant lottery list viewing, Available dates, Reserve notifications and Reservations CSV Downloadable
/**
 * Policy returned for the selected campsite.
 * @property text Rules and cancellation policy to show to the entrant.
 * @property version Version the server checks when confirming the stay.
 */
data class CampsiteBookingRules(val text: String, val version: String)

/**
 * The date range and occupied stays that a winning entrant may use to book.
 *
 * @property bookingStartMillis Inclusive start of the usable booking period.
 * @property bookingEndMillis Exclusive end of the usable booking period.
 * @property bookedPeriods Confirmed, non-cancelled stays at the campsite.
 * @property rules Campsite policy that must be acknowledged to book.
 */
data class LotteryBookingAvailability(
    val bookingStartMillis: Long,
    val bookingEndMillis: Long,
    val bookedPeriods: List<BookedReservationPeriod>,
    val rules: CampsiteBookingRules? = null
)
// **AI Citation** [AI-23], [AI-29], [AI-33]
// OpenAI, ChatGPT assisted with Firestore reservation
// offer transactions, backup promotion, and validation.
// AI usage and citations documented in the GitHub Wiki.
/**
 * Manages reservation offers generated by completed lottery draws.
 *
 * Retrieves entrant statuses, processes declined offers, promotes
 * eligible backups, and maintains consistent Firestore draw results.
 *
 * @param firestore Firestore instance used for database operations.
 * @param functions Callable endpoints for verified offer changes.
 */
class ReservationOfferModel(
    private val firestore: FirebaseFirestore = Firebase.firestore,
    private val functions: FirebaseFunctions = FirebaseFunctions.getInstance()
) {
    private val waitingList = firestore.collection("waitingList")

    /**
     * Loads the selected campsite's usable period and booked stays for a winner.
     *
     * The callable verifies the winner before returning date ranges and the
     * selected campsite's policy. Booked ranges omit other entrants' details.
     *
     * @param lotteryId Lottery that produced the winning offer.
     * @param campsiteId Campsite whose dates are being displayed.
     * @param onSuccess Receives the current availability projection.
     * @param onError Receives a user-visible failure message.
     */
    fun getBookingAvailability(
        lotteryId: String,
        campsiteId: String,
        onSuccess: (LotteryBookingAvailability) -> Unit,
        onError: (String) -> Unit
    ) {
        if (lotteryId.isBlank() || campsiteId.isBlank()) {
            onError("Lottery or campsite ID is missing.")
            return
        }

        functions.getHttpsCallable("listLotteryBookingAvailability")
            .call(mapOf("lotteryId" to lotteryId, "campsiteId" to campsiteId))
            .addOnSuccessListener { response ->
                try {
                    val data = response.data as Map<*, *>
                    val bookingStart = (data["bookingStart"] as? Number)?.toLong()
                        ?: error("Availability start is missing.")
                    val bookingEnd = (data["bookingEnd"] as? Number)?.toLong()
                        ?: error("Availability end is missing.")
                    val bookedPeriods = (data["bookedPeriods"] as? List<*>)
                        .orEmpty()
                        .mapNotNull { value ->
                            val period = value as? Map<*, *> ?: return@mapNotNull null
                            val start = (period["start"] as? Number)?.toLong()
                            val end = (period["end"] as? Number)?.toLong()
                            if (start != null && end != null && start < end) {
                                BookedReservationPeriod(start, end)
                            } else {
                                null
                            }
                        }
                    val rules = data["rules"] as? Map<*, *>
                    val rulesText = rules?.get("text") as? String
                    val rulesVersion = (rules?.get("version") as? String)?.takeIf { it.isNotBlank() }
                    if (rulesText == null || rulesVersion == null) {
                        onError("Could not load the campsite rules. Try again.")
                        return@addOnSuccessListener
                    }
                    onSuccess(
                        LotteryBookingAvailability(
                            bookingStart, bookingEnd, bookedPeriods,
                            CampsiteBookingRules(rulesText, rulesVersion)
                        )
                    )
                } catch (exception: Exception) {
                    onError(exception.message ?: "Could not read campsite availability.")
                }
            }
            .addOnFailureListener { error ->
                onError(error.message ?: "Could not read campsite availability.")
            }
    }

    /**
     * Listens for reservation confirmations that change a lottery's availability.
     *
     * @param lotteryId Lottery whose availability version is observed.
     * @param onChanged Invoked when Firebase reports an availability change.
     * @param onError Receives listener failures.
     * @return A registration that callers must remove when the screen closes.
     */
    fun listenForBookingAvailabilityChanges(
        lotteryId: String,
        onChanged: () -> Unit,
        onError: (String) -> Unit
    ): ListenerRegistration? {
        if (lotteryId.isBlank()) {
            onError("Lottery ID is missing.")
            return null
        }

        return firestore.collection("lottery").document(lotteryId)
            .addSnapshotListener { _, exception ->
                if (exception == null) {
                    onChanged()
                } else {
                    onError(exception.message ?: "Could not watch campsite availability.")
                }
            }
    }

    // Hiral - [AI-08] OpenAI ChatGPT Implement US-02.04.02
    // AI Citation [AI-54] [AI-55] (Bhav Saluja).
    // OpenAI, Codex, US 01.05.01, 2026-11-28. Returns the saved reservation details.
    // See Bhav's entry in the team AI Documentation Google Doc.
    /**
     * Confirms the winner's chosen stay and saves the acknowledgment with it.
     *
     * @param lotteryId Lottery that produced the winning offer.
     * @param campsiteId Selected campsite.
     * @param start Check-in timestamp.
     * @param end Checkout timestamp.
     * @param numberOfGuests Selected guest count.
     * @param bookingTimeZone Time zone used by the date picker.
     * @param rulesVersion Rules version displayed and accepted by the entrant.
     * @param onSuccess Receives the saved confirmation.
     * @param onError Receives a message and whether the rules need to be reviewed again.
     */
    internal fun confirmBooking(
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
        functions.getHttpsCallable("confirmLotteryBooking")
            .call(
                mapOf(
                    "lotteryId" to lotteryId,
                    "campsiteId" to campsiteId,
                    "start" to start,
                    "end" to end,
                    "numberOfGuests" to numberOfGuests,
                    "bookingTimeZone" to bookingTimeZone,
                    "rulesAccepted" to true,
                    "rulesVersion" to rulesVersion
                )
            )
            .addOnSuccessListener { result ->
                val confirmation = ReservationConfirmation.fromResponse(result.data)
                if (confirmation == null) {
                    onError("Could not load the confirmation. Check My Trips for your reservation.", false)
                } else {
                    onSuccess(confirmation)
                }
            }
            .addOnFailureListener { exception ->
                val error = exception as? FirebaseFunctionsException
                val message = when (error?.code) {
                    FirebaseFunctionsException.Code.ALREADY_EXISTS,
                    FirebaseFunctionsException.Code.FAILED_PRECONDITION,
                    FirebaseFunctionsException.Code.INVALID_ARGUMENT,
                    FirebaseFunctionsException.Code.PERMISSION_DENIED,
                    FirebaseFunctionsException.Code.UNAUTHENTICATED -> error.message
                    else -> null
                } ?: "Could not save your reservation and rules acknowledgment. Try again."
                onError(message, error?.details == "rules-changed")
            }
    }

    /**
     * Retrieves the entrant's current lottery draw status from Firestore.
     *
     * Returns null when no registration exists and defaults to WAITING
     * when the registration has no recorded draw status.
     *
     * @param lotteryId Unique identifier of the lottery.
     * @param accountId Unique identifier of the entrant's account.
     * @param onResult Callback receiving the entrant's status or null.
     * @param onError Callback receiving an error message.
     */
    fun getEntrantDrawStatus(
        lotteryId: String,
        accountId: String,
        onResult: (String?) -> Unit,
        onError: (String) -> Unit
    ) {
        if (lotteryId.isBlank() || accountId.isBlank()) {
            onError("Lottery or account ID is missing")
            return
        }

        val registrationId = "${lotteryId}_${accountId}"

        waitingList.document(registrationId)
            .get(Source.SERVER)
            .addOnSuccessListener { document ->
                if (!document.exists()) {
                    onResult(null)
                    return@addOnSuccessListener
                }

                if (document.getString("lotteryId") != lotteryId ||
                    document.getString("accountId") != accountId
                ) {
                    onError("Registration information is invalid")
                    return@addOnSuccessListener
                }

                val status = document.getString("drawStatus")
                    ?: "WAITING"

                onResult(status)
            }
            .addOnFailureListener { exception ->
                onError(
                    exception.message ?: "Failed to load lottery result"
                )
            }
    }


    /**
     * Declines a winning reservation opportunity and promotes the next
     * eligible backup when one is available.
     *
     * Checks for an existing non-cancelled reservation for the same
     * entrant and campsite before starting the decline transaction.
     *
     * @param lotteryId Unique identifier of the lottery.
     * @param accountId Account ID of the declining entrant.
     * @param onSuccess Callback invoked after a successful transaction.
     * @param onError Callback receiving a validation or transaction error.
     */
    fun declineReservationOffer(
        lotteryId: String,
        accountId: String,
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) {
        functions.getHttpsCallable("declineLotteryOffer")
            .call(mapOf("lotteryId" to lotteryId, "accountId" to accountId))
            .addOnSuccessListener { onSuccess() }
            .addOnFailureListener { error -> onError(error.message ?: "Could not decline the offer.") }
    }

    /**
     * Retrieves the account IDs of entrants who declined winning offers.
     *
     * Returns an empty list when no draw result or declined list exists.
     *
     * @param lotteryId Unique identifier of the lottery.
     * @param onSuccess Callback receiving the declined entrant IDs.
     * @param onError Callback receiving an error message.
     */
    fun getDeclinedEntrants(
        lotteryId: String,
        onSuccess: (List<String>) -> Unit,
        onError: (String) -> Unit
    ) {
        if (lotteryId.isBlank() || lotteryId.contains("/")) {
            onError("Invalid lottery ID")
            return
        }

        firestore.collection("lotteryDrawResults")
            .document(lotteryId)
            .get(Source.SERVER)
            .addOnSuccessListener { document ->
                if (!document.exists()) {
                    onSuccess(emptyList())
                    return@addOnSuccessListener
                }

                val declinedIds = document.get("declinedIds") as? List<*>

                if (declinedIds == null) {
                    onSuccess(emptyList())
                } else {
                    onSuccess(declinedIds.filterIsInstance<String>())
                }
            }
            .addOnFailureListener { exception ->
                onError(
                    exception.message ?: "Failed to load declined entrants"
                )
            }
    }

}
