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
    val bookingTimeZone: String? = null
) : DataHolder(id)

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
