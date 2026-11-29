// Projects saved reservation fields for the confirmation screen and inbox.
// AI Citation [AI-54]
// OpenAI, Codex, US 01.05.01, 2026-11-28.
// See Bhav's entry in the team AI Documentation Google Doc.

/**
 * Reads the saved receipt and current cancellation state.
 * @param {Object} reservation Firestore reservation snapshot.
 * @param {string} fallbackName Name to use for a legacy reservation.
 * @return {Object|null} Receipt fields with timestamps in milliseconds.
 */
function reservationConfirmation(reservation, fallbackName = "Campsite") {
  const start = reservation.get("bookedPeriodStart")?.toMillis?.();
  const end = reservation.get("bookedPeriodEnd")?.toMillis?.();
  const validDates = Number.isSafeInteger(start) && Number.isSafeInteger(end) &&
    start < end;
  if (!validDates) {
    return null;
  }
  return {
    reservationId: reservation.id,
    campsiteName: reservation.get("campsiteName") || fallbackName,
    start,
    end,
    numberOfGuests: reservation.get("numberOfGuests") ?? null,
    totalPriceCents: reservation.get("totalPriceCents") ?? null,
    bookedNightlyPrice: reservation.get("bookedNightlyPrice") ?? null,
    bookingTimeZone: reservation.get("bookingTimeZone") ?? null,
    cancelled: reservation.get("cancelled") === true,
  };
}

module.exports = {reservationConfirmation};
