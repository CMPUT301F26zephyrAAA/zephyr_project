// Loads reservations and submits authenticated cancellation and rejection requests.
package com.example.zephyrcampsites

import com.google.firebase.Firebase
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.firestore
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.functions.FirebaseFunctions
import java.util.Date

/**
 * A confirmed or cancelled booking returned for a campsite owned by the caller.
 * @property rulesAcknowledged Whether Firebase has an acknowledgment for the booking.
 * @property cancelledBy Account that cancelled or rejected the booking, if Firebase recorded one.
 * @property cancelledByRole Role recorded with the cancellation, if Firebase recorded one.
 * @property cancelledAtMillis Firebase cancellation time in milliseconds, if Firebase recorded one.
 * @property cancellationReason Optional reason provided when the booking was rejected or cancelled.
 */
internal data class OwnerReservation(
    val id: String,
    val campsiteName: String,
    val entrantName: String,
    val startMillis: Long,
    val endMillis: Long,
    val cancelled: Boolean,
    val entrantAccountId: String = "",
    val campsiteId: String = "",
    val rulesAcknowledged: Boolean = false,
    val status: String = "confirmed",
    val cancelledBy: String? = null,
    val cancelledByRole: String? = null,
    val cancelledAtMillis: Long? = null,
    val cancellationReason: String? = null
) {
    /**
     * Maps a confirmed owner booking to the shared chat's reservation format.
     * @return The booking, or null if it lacks the participant or campsite required by chat.
     */
    fun toChatReservation(): ReservedUser? {
        if (cancelled || status == "pending" || !entrantAccountId.startsWith("auth_") || campsiteId.isBlank()) {
            return null
        }
        return ReservedUser(id, entrantAccountId, campsiteId, Date(startMillis), Date(endMillis))
    }

    /** Returns the persisted or derived status used on owner reservation screens. */
    fun displayStatus(currentTimeMillis: Long): String {
        return when {
            status == "rejected" -> "Rejected"
            cancelled || status == "cancelled" -> "Cancelled"
            status == "pending" -> "Pending"
            endMillis <= currentTimeMillis -> "Completed"
            startMillis <= currentTimeMillis -> "In Progress"
            else -> "Confirmed"
        }
    }

    /** Returns whether this reservation is closed by a cancellation or rejection. */
    fun isCancelled(): Boolean {
        return cancelled || status == "cancelled" || status == "rejected"
    }

    /** Returns the persisted cancellation role without exposing account identifiers. */
    fun cancellationActorLabel(): String {
        return when (cancelledByRole) {
            "entrant" -> "Entrant"
            "owner" -> "Owner"
            "administrator" -> "Administrator"
            else -> "Unknown"
        }
    }

    /** Returns whether this pending or confirmed reservation is still rejectable. */
    fun canBeRejected(currentTimeMillis: Long): Boolean {
        return !cancelled && status != "rejected" && status != "cancelled" &&
            startMillis < endMillis && currentTimeMillis < startMillis
    }
}

internal data class OwnerReservationList(val serverMillis: Long, val reservations: List<OwnerReservation>)

/**
 * Outcome returned after Firebase records an owner reservation rejection.
 * @property status Saved reservation status after the rejection.
 * @property entrantNotified Whether the entrant accepted the in-app notification.
 */
internal data class OwnerReservationRejectionResult(
    val status: String,
    val entrantNotified: Boolean
)

/**
 * Model in charge of retrieving reservation records from Firestore
 */
class ReservationsModel(private val firestore: FirebaseFirestore = Firebase.firestore) {
    private val reservations = firestore.collection("reservation")

    // AI Citation [AI-39] (Bhav Saluja). OpenAI, Codex, owner reservations and server-time cancellation.
    // AI Citation [AI-43] (Bhav Saluja)
    // OpenAI, Codex, November 27, 2026. Added owner-scoped reservation loading for chat.
    // AI Citation [AI-55] (Bhav Saluja). Reads the acknowledgment status for owners.
    // See the team AI Documentation Google Doc.
    /**
     * Loads owned bookings and the server time used by the owner screen.
     * @param onSuccess Receives the bookings and current server time.
     * @param onError Called when the server cannot load the bookings.
     * @param campsiteId Limits the request to one campsite for reservation chat when supplied.
     */
    internal fun getOwnerReservations(
        onSuccess: (OwnerReservationList) -> Unit,
        onError: (Exception) -> Unit,
        campsiteId: String? = null
    ) {
        val request = campsiteId?.let { mapOf("campsiteId" to it) }
        FirebaseFunctions.getInstance().getHttpsCallable("listOwnerReservations").call(request)
            .addOnSuccessListener { response ->
                try {
                    val data = response.data as Map<*, *>
                    val rows = (data["reservations"] as List<*>).map { value ->
                        val row = value as Map<*, *>
                        OwnerReservation(
                            row["id"] as String,
                            row["campsiteName"] as? String ?: "",
                            row["entrantName"] as? String ?: "",
                            (row["startMillis"] as Number).toLong(),
                            (row["endMillis"] as Number).toLong(),
                            row["cancelled"] as Boolean,
                            row["entrantAccountId"] as? String ?: "",
                            row["campsiteId"] as? String ?: campsiteId.orEmpty(),
                            rulesAcknowledged = row["rulesAcknowledged"] == true,
                            status = row["status"] as? String
                                ?: if (row["cancelled"] == true) "cancelled" else "confirmed",
                            cancelledBy = row["cancelledBy"] as? String,
                            cancelledByRole = row["cancelledByRole"] as? String,
                            cancelledAtMillis = (row["cancelledAtMillis"] as? Number)?.toLong(),
                            cancellationReason = row["cancellationReason"] as? String
                        )
                    }
                    onSuccess(OwnerReservationList((data["serverMillis"] as Number).toLong(), rows))
                } catch (exception: Exception) {
                    onError(exception)
                }
            }
            .addOnFailureListener(onError)
    }

    /** Rejects an owner reservation through the authenticated server-side transaction. */
    internal fun rejectOwnerReservation(
        reservationId: String,
        reason: String,
        onSuccess: (OwnerReservationRejectionResult) -> Unit,
        onError: (Exception) -> Unit
    ) {
        val data = mutableMapOf<String, Any>("reservationId" to reservationId)
        if (reason.isNotBlank()) {
            data["reason"] = reason
        }
        FirebaseFunctions.getInstance().getHttpsCallable("rejectOwnerReservation").call(data)
            .addOnSuccessListener { response ->
                try {
                    val result = response.data as Map<*, *>
                    onSuccess(
                        OwnerReservationRejectionResult(
                            status = result["status"] as String,
                            entrantNotified = (result["delivered"] as Number).toInt() > 0
                        )
                    )
                } catch (exception: Exception) {
                    onError(exception)
                }
            }
            .addOnFailureListener(onError)
    }

    // AI Citation [AI-56] (Bhav Saluja).
    // OpenAI, Codex, US 01.07.01, 2026-11-29. Submits cancellations and reads the saved time.
    // See the team AI Documentation Google Doc.
    /**
     * Cancels the signed-in entrant's reservation through Firebase.
     * @param reservationId Reservation document ID.
     * @param onSuccess Receives the cancellation time committed by Firebase.
     * @param onError Called if Firebase cannot cancel the reservation.
     */
    internal fun cancelEntrantReservation(
        reservationId: String,
        onSuccess: (Date) -> Unit,
        onError: (Exception) -> Unit
    ) {
        FirebaseFunctions.getInstance().getHttpsCallable("cancelEntrantReservation")
            .call(mapOf("reservationId" to reservationId))
            .addOnSuccessListener { response ->
                val millis = ((response.data as? Map<*, *>)?.get("cancelledAtMillis") as? Number)
                    ?.toLong()
                if (millis == null) {
                    onError(IllegalStateException("Unable to read the cancellation time."))
                } else {
                    onSuccess(Date(millis))
                }
            }
            .addOnFailureListener(onError)
    }

    // AI Citation [AI-57]
    // OpenAI, Codex, US 01.07.02, 2026-11-29. Checks the server after an uncertain response.
    // See Bhav's entry in the team's AI Documentation Google Doc.
    /**
     * Reads the specific reservation and confirms a committed cancellation by the entrant.
     * @param reservationId Reservation document ID that was submitted for cancellation.
     * @param entrantId Signed-in entrant who submitted the cancellation.
     * @param onSuccess Receives the saved cancellation, or null if it was not confirmed.
     * @param onError Called when the server read fails.
     */
    internal fun getServerCancellation(
        reservationId: String,
        entrantId: String,
        onSuccess: (ReservedUser?) -> Unit,
        onError: (Exception) -> Unit
    ) {
        reservations.document(reservationId).get(Source.SERVER)
            .addOnSuccessListener { snapshot ->
                val saved = if (snapshot.metadata.hasPendingWrites()) {
                    null
                } else {
                    parseReservation(snapshot)?.takeIf { it.entrantCancellationTime(entrantId) != null }
                }
                onSuccess(saved)
            }
            .addOnFailureListener(onError)
    }

    /**
     * Converts a Firestore reservation document into a
     * ReservedUser using consistent field and date validation
     * for both entrant and owner reservation features.
     *
     * @param document Firestore reservation document.
     * @return Valid reservation or null if required fields
     * are missing or invalid.
     */
    private fun parseReservation(
        document: DocumentSnapshot
    ): ReservedUser? {

        val accountId = document.get("accountId") as? String
            ?: return null

        val campsiteId = document.get("campsiteId") as? String
            ?: return null

        if (accountId.isBlank() || campsiteId.isBlank()) {
            return null
        }

        val start = document.get("bookedPeriodStart") as? Timestamp
            ?: return null

        val end = document.get("bookedPeriodEnd") as? Timestamp
            ?: return null

        if (!start.toDate().before(end.toDate())) {
            return null
        }

        val cancelled = document.get("cancelled") as? Boolean
            ?: return null
        val status = document.get("status") as? String
        val rejectedByOwner = document.get("rejectedByOwner") == true
        val acknowledgment = document.get("rulesAcknowledgment") as? Map<*, *>
        // Hiral - [AI-013] OpenAI ChatGPT Implementing Entrant lottery list viewing, Available dates, Reserve notifications and Reservations CSV Downloadable
        return ReservedUser(
            id = document.id,
            accountId = accountId,
            campsiteId = campsiteId,
            bookedPeriodStart = start.toDate(),
            bookedPeriodEnd = end.toDate(),
            cancelled = cancelled || rejectedByOwner || status == "rejected" ||
                status == "cancelled",
            lotteryId = document.get("lotteryId") as? String,
            numberOfGuests = (document.get("numberOfGuests") as? Number)?.toDouble()
                ?.takeIf { it in 1.0..Int.MAX_VALUE.toDouble() && it % 1 == 0.0 }?.toInt(),
            totalPaid = (document.get("totalPaid") as? Number)?.toDouble()
                ?.takeIf { it.isFinite() && it >= 0 },
            bookedNightlyPrice = (document.get("bookedNightlyPrice") as? Number)?.toDouble()
                ?.takeIf { it.isFinite() && it >= 0 },
            totalPriceCents = (document.get("totalPriceCents") as? Number)?.toLong()
                ?.takeIf { it in 0..9_007_199_254_740_991L },
            bookingTimeZone = document.get("bookingTimeZone") as? String,
            status = status,
            cancelledBy = document.get("cancelledBy") as? String,
            cancelledAt = (document.get("cancelledAt") as? Timestamp)?.toDate(),
            rejectedByOwner = rejectedByOwner,
            refundStatus = document.get("refundStatus") as? String,
            bookedPolicy = acknowledgment?.get("rulesText") as? String,
            bookedCampsiteName = document.get("campsiteName") as? String
        )
    }

    /**
     * Retrieve reservations belonging to specified entrant
     * @param accountId Current entrant's Firebase Auth profile ID.
     * @param onSuccess called with the entrants reservations
     * @param onError called if retrieval or data validation fails
     */
    // AI Citation [AI-14]
    // OpenAI, ChatGPT was used to review Firestore reservation retrieval, validation, and error handling.
    // AI usage and citation documented in the GitHub Wiki.
    fun getEntrantReservations(
        accountId: String,
        onSuccess: (List<ReservedUser>) -> Unit,
        onError: (Exception) -> Unit
    ) {
        val query = entrantReservations(accountId, onError) ?: return
        query.get(Source.SERVER)
            .addOnSuccessListener { snapshot ->
                try {

                    val results = snapshot.documents.mapNotNull { document ->
                        parseReservation(document)
                    }
                    onSuccess(results)
                } catch (exception: Exception) {
                    onError(exception)
                }
            }
            .addOnFailureListener { exception ->
                onError(exception)
            }
    }

    // AI Citation [AI-56] (Bhav Saluja).
    // OpenAI, Codex, US 01.07.01, 2026-11-29. Keeps My Trips current after owner rejection.
    // See the team AI Documentation Google Doc.
    /**
     * Observes the entrant's reservations using server-confirmed snapshots.
     * @param accountId Current entrant's Firebase Auth profile ID.
     * @param onSuccess Receives the updated reservations.
     * @param onError Called if Firebase cannot load the reservations.
     * @return Listener to remove when leaving My Trips, or null for an invalid account ID.
     */
    internal fun observeEntrantReservations(
        accountId: String,
        onSuccess: (List<ReservedUser>) -> Unit,
        onError: (Exception) -> Unit
    ): ListenerRegistration? {
        val query = entrantReservations(accountId, onError) ?: return null
        return query.addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
            if (error != null) {
                onError(error)
            } else if (snapshot != null && !snapshot.metadata.isFromCache &&
                !snapshot.metadata.hasPendingWrites()
            ) {
                onSuccess(snapshot.documents.mapNotNull(::parseReservation))
            }
        }
    }

    /** Returns the entrant-scoped query or reports an invalid account ID. */
    private fun entrantReservations(accountId: String, onError: (Exception) -> Unit): Query? {
        if (accountId.isBlank() || accountId.contains("/") || accountId == "." || accountId == "..") {
            onError(IllegalArgumentException("Invalid account ID."))
            return null
        }
        return reservations.whereEqualTo("accountId", accountId)
    }
}
