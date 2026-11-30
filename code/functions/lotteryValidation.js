// AI Citation [AI-21-Bhav]
// OpenAI, Codex, 2026-11-29. Shares capacity checks across lottery saves.
// See Bhav's entry in the team AI Documentation Google Doc.
// Validates capacity for the current lottery writer and legacy callables.
const {HttpsError} = require("firebase-functions/v2/https");

/**
 * Checks a nullable maximum capacity and enforces the current waitlist size.
 * @param {?number} capacity New limit, or null for unlimited.
 * @param {?number} previous Saved limit.
 * @param {number} entrantCount Current number of entrants.
 * @param {boolean} started Whether registration has opened.
 */
function validateCapacity(capacity, previous = null, entrantCount = 0,
    started = false) {
  if (capacity !== null && (!Number.isInteger(capacity) ||
      capacity < 1 || capacity > 2147483647)) {
    throw new HttpsError("invalid-argument",
        "Waitlist capacity must be positive.");
  }
  if (capacity === previous) return;
  if (capacity !== null && capacity < entrantCount) {
    throw new HttpsError("failed-precondition",
        "Capacity cannot be less than the current entrant count.");
  }
  if (started && (capacity === null || previous === null ||
      capacity <= previous)) {
    throw new HttpsError("failed-precondition",
        "Capacity can only be increased after registration starts.");
  }
}

module.exports = {validateCapacity};
