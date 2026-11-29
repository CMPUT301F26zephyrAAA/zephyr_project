// Holds a reservation and its saved booking and cancellation details.
package com.example.zephyrcampsites

import java.util.Date

/**
 * Holds a confirmed reservation used to verify that an entrant has stayed at a campsite.
 * New lottery reservations retain their originating lottery ID.
 *
 * @property id Reservation document ID.
 * @property accountId Account that reserved the campsite.
 * @property campsiteId Reserved campsite ID.
 * @property bookedPeriodStart Start of the stay, or null if not recorded.
 * @property bookedPeriodEnd End of the stay, or null if not recorded.
 * @property cancelled Whether the reservation was cancelled or rejected.
 * @property lotteryId ID of the lottery that produced the reservation, if recorded.
 * @property numberOfGuests Saved party size, if supplied by the booking flow.
 * @property totalPaid Saved payment amount in CAD, if available.
 * @property bookedNightlyPrice Nightly CAD rate saved at confirmation, if available.
 * @property totalPriceCents Price in Canadian cents saved at confirmation, if available.
 * @property bookingTimeZone Time zone used for the saved booking dates, if recorded.
 * @property status Reservation status saved by Firebase, if available.
 * @property cancelledBy Account that cancelled or rejected the reservation.
 * @property cancelledAt Server timestamp of the cancellation, if recorded.
 * @property rejectedByOwner Whether the owner rejection writer explicitly marked this booking.
 * @property refundStatus Refund state saved by Firebase, if available.
 * @property bookedPolicy The rules and cancellation policy acknowledged at booking, if saved.
 * @property bookedCampsiteName The campsite name saved when the reservation was booked.
 */
data class ReservedUser(
    override val id: String = "",
    val accountId: String = "",
    val campsiteId: String = "",
    val bookedPeriodStart: Date? = null,
    val bookedPeriodEnd: Date? = null,
    val cancelled: Boolean = false,
    val lotteryId: String? = null,
    // Hiral - [AI-013] OpenAI ChatGPT Implementing Entrant lottery list viewing, Available dates, Reserve notifications and Reservations CSV Downloadable
    val numberOfGuests: Int? = null,
    val totalPaid: Double? = null,
    val bookedNightlyPrice: Double? = null,
    val totalPriceCents: Long? = null,
    val bookingTimeZone: String? = null,
    val status: String? = null,
    val cancelledBy: String? = null,
    val cancelledAt: Date? = null,
    val rejectedByOwner: Boolean = false,
    val refundStatus: String? = null,
    val bookedPolicy: String? = null,
    val bookedCampsiteName: String? = null
) : DataHolder(id)

// AI Citation [AI-57]
// OpenAI, Codex, US 01.07.02, 2026-11-29. Identifies saved entrant cancellations.
// See Bhav's entry in the team's AI Documentation Google Doc.
/** Returns the saved cancellation time when this entrant cancelled their own reservation. */
internal fun ReservedUser.entrantCancellationTime(entrantId: String): Date? {
    return cancelledAt?.takeIf {
        entrantId.isNotBlank() && accountId == entrantId && cancelledBy == entrantId &&
            (cancelled || status == "cancelled") && !rejectedByOwner && status != "rejected"
    }
}

// AI Citation [AI-56] (Bhav Saluja).
// OpenAI, Codex, US 01.07.01, 2026-11-29. Maps entrant cancellation and rejection states.
// See the team AI Documentation Google Doc.
/** Returns whether the record represents a cancelled or rejected stay. */
internal fun ReservedUser.isClosed(): Boolean {
    return cancelled || rejectedByOwner || status == "cancelled" || status == "rejected"
}

/**
 * Detects owner rejection, including older confirmed stays saved as cancelled by the owner.
 * @param campsiteOwnerId Current owner ID, used only for older records without a rejection marker.
 * @return Whether the reservation was rejected by the owner.
 */
internal fun ReservedUser.isOwnerRejected(campsiteOwnerId: String?): Boolean {
    return rejectedByOwner || status == "rejected" ||
        (isClosed() && !cancelledBy.isNullOrBlank() && cancelledBy != accountId &&
            cancelledBy == campsiteOwnerId)
}

/** Returns the entrant-facing state at the same cutoff used for the Trips tabs. */
internal fun ReservedUser.displayStatus(now: Date, campsiteOwnerId: String?): String {
    return when {
        isOwnerRejected(campsiteOwnerId) -> "Rejected"
        isClosed() -> "Cancelled"
        bookedPeriodStart == null || bookedPeriodEnd == null -> "Unavailable"
        !bookedPeriodEnd.after(now) -> "Completed"
        bookedPeriodStart.after(now) -> "Upcoming"
        else -> "Ongoing"
    }
}

/** Returns the recorded refund status for an owner-rejected reservation. */
internal fun ReservedUser.displayRefundStatus(): String {
    return when (refundStatus) {
        "not_applicable" -> "Not applicable"
        "not_processed" -> "Not processed"
        "pending" -> "Pending"
        "refunded" -> "Refunded"
        "failed" -> "Failed"
        else -> "Unavailable"
    }
}

/** Matches an explicit offer link or an overlapping stay from a legacy reservation. */
internal fun ReservedUser.usesLotteryOffer(lottery: Lottery): Boolean {
    if (!lotteryId.isNullOrEmpty()) {
        return lotteryId == lottery.id
    }
    val start = bookedPeriodStart?.time ?: return false
    val end = bookedPeriodEnd?.time ?: return false
    return !cancelled && campsiteId == lottery.campsiteId &&
        start < end && start < lottery.bookingEnd && lottery.bookingStart < end
}
