// Hiral - [AI-08] OpenAI ChatGPT Implement US-02.04.02
// Hiral - [AI-09] OpenAI ChatGPT Implement lottery list edits
// Saves lottery periods and winning reservations in server transactions.
// OpenAI, Codex, US 02.04.02 lottery and booking transactions, 2026-11-27.
// Hiral - [AI-10] OpenAI ChatGPT Add admin owner removal flow
// Hiral - [AI-013] OpenAI ChatGPT Implementing Entrant lottery list viewing
// available dates, reserve notifications, and downloadable reservations CSV.
// Hiral - [AI-15] OpenAI ChatGPT Implement cross-owner shared campsite lottery
const {createHash} = require("node:crypto");

const validId = (value) => typeof value === "string" &&
  /^[^/]{1,128}$/.test(value) && !/^(__.*__|\.{1,2})$/.test(value);
const overlaps = (start, end, otherStart, otherEnd) =>
  start < otherEnd && otherStart < end;
/** Checks offer links and infers legacy links within the lottery period.
 * @param {Object} booking Reservation snapshot.
 * @param {string} lotteryId Lottery document ID.
 * @param {Object} lottery Lottery data.
 * @return {boolean} Whether the reservation uses this offer.
 */
function usesLotteryOffer(booking, lotteryId, lottery) {
  const bookedLotteryId = booking.get("lotteryId");
  if (bookedLotteryId) {
    return bookedLotteryId === lotteryId;
  }
  const start = booking.get("bookedPeriodStart")?.toMillis?.();
  const end = booking.get("bookedPeriodEnd")?.toMillis?.();
  return sitesFor(lottery).includes(booking.get("campsiteId")) &&
    booking.get("cancelled") !== true && start < end &&
    overlaps(start, end, lottery.bookingStart, lottery.bookingEnd);
}

const sitesFor = (lottery) => lottery.campsiteIds?.length ?
  lottery.campsiteIds : [lottery.campsiteId];

// AI Citation [AI-55] (Bhav Saluja)
// OpenAI, Codex, US 02.11.01, 2026-11-28. Versions the rules shown at booking.
// See the team AI Documentation Google Doc.
/**
 * Versions the displayed policy text, including entries on older campsites.
 * @param {Object} site Selected campsite snapshot.
 * @return {{text: string, version: string}} Current campsite policy.
 */
function bookingRules(site) {
  const legacy = site.get("rulesPolicies");
  const entries = [site.get("rules"), ...(Array.isArray(legacy) ? legacy : [])];
  const text = [...new Set(entries.filter((entry) =>
    typeof entry === "string" && entry.trim() !== ""))].join("\n");
  const version = createHash("sha256")
      .update(JSON.stringify([site.id, text])).digest("hex");
  return {text, version};
}
/**
 * Builds the shared lottery handlers.
 * @param {Object} db Firestore database.
 * @param {Object} dependencies Clock and Firebase dependencies.
 * @return {Object} Shared lottery handlers.
 */
function sharedLotteryHandlers(db, {
  now = Date.now,
  HttpsError = require("firebase-functions/v2/https").HttpsError,
  Timestamp = require("firebase-admin/firestore").Timestamp,
  FieldValue = require("firebase-admin/firestore").FieldValue,
} = {}) {
  const fail = (code, message, details) => {
    throw new HttpsError(code, message, details);
  };
  const lotteries = db.collection("lottery");
  const campsites = db.collection("campsite");
  const reservations = db.collection("reservation");
  const invitations = db.collection("sharedLotteryInvitations"); // Server-only.
  const revokedOwners = db.collection("revokedCampsiteOwners");

  /** Checks owner eligibility in the same transaction as the write.
   * @param {Object} transaction Active Firestore transaction.
   * @param {string} ownerId Owner of the selected campsite.
   * @return {Promise<boolean>} Whether owner privileges are unavailable.
   */
  async function ownerRevoked(transaction, ownerId) {
    return !validId(ownerId) ||
      (await transaction.get(revokedOwners.doc(ownerId))).exists;
  }

  /** Resolves the signed-in, active account.
   * @param {Object} transaction Active Firestore transaction.
   * @param {Object} request Firebase callable request.
   * @return {Promise<string>} Verified account ID.
   */
  async function verifyAccount(transaction, request) {
    if (!request.auth) {
      fail("unauthenticated", "Sign in to continue.");
    }
    const accountId = "auth_" + request.auth.uid;
    const account = await transaction.get(
        db.collection("accounts").doc(accountId),
    );
    if (!account.exists || account.get("deletionPending") === true) {
      fail("permission-denied", "This account cannot perform this action.");
    }
    return accountId;
  }

  /** Serializes overlapping writes even when the overlap query is empty.
   * @param {Object} transaction Active Firestore transaction.
   * @param {string[]} ids Campsite IDs to lock.
   * @return {Promise<Object[]>} Lock references in sorted order.
   */
  async function lockSites(transaction, ids) {
    const refs = [...ids].sort().map((id) =>
      db.collection("lotteryBookingLocks").doc(id));
    await transaction.getAll(...refs);
    return refs;
  }

  /** Updates lock records after validation completes.
   * @param {Object} transaction Active Firestore transaction.
   * @param {Object[]} refs Lock document references.
   */
  function touchLocks(transaction, refs) {
    for (const ref of refs) {
      transaction.set(ref, {updatedAt: FieldValue.serverTimestamp()});
    }
  }

  // OpenAI Codex, US 02.04.08 invitations, 2026-11-29.

  /** Lists invitations addressed to the signed-in campsite owner.
   * @param {Object} request Firebase callable request.
   * @return {Promise<Object[]>} Invitations and response statuses.
   */
  async function listSharedLotteryInvitations(request) {
    return db.runTransaction(async (transaction) => {
      const accountId = await verifyAccount(transaction, request);
      const result = await transaction.get(
          invitations.where("inviteeId", "==", accountId),
      );
      const ids = [...new Set(result.docs.map((doc) => doc.get("lotteryId")))];
      if (!ids.length) return [];
      const records = await transaction.getAll(
          ...ids.map((id) => lotteries.doc(id)),
      );
      const byId = new Map(records.map((doc) => [doc.id, doc.data()]));
      return result.docs.flatMap((doc) => {
        const lottery = byId.get(doc.get("lotteryId"));
        if (!lottery) return [];
        const {registrationStart, bookingStart, bookingEnd, lotteryName} =
          lottery;
        const status = doc.get("status");
        return [{
          invitationId: doc.id, campsiteId: doc.get("campsiteId"),
          lotteryName, bookingStart, bookingEnd, registrationStart,
          status: status === "PENDING" && now() >= registrationStart ?
            "EXPIRED" : status,
        }];
      });
    });
  }

  /** Checks that every campsite covers the entire lottery booking period.
   * @param {Object[]} sites Campsite snapshots.
   * @param {number} start Booking start in milliseconds.
   * @param {number} end Booking end in milliseconds.
   */
  function requireAvailability(sites, start, end) {
    for (const site of sites) {
      const availableStart = site.get("bookingPeriodStart")?.toMillis?.();
      const availableEnd = site.get("bookingPeriodEnd")?.toMillis?.();
      if (!Number.isFinite(availableStart) || !Number.isFinite(availableEnd) ||
          start < availableStart || end > availableEnd) {
        fail("failed-precondition",
            "Booking must fit each selected campsite's availability.");
      }
    }
  }

  /** Checks for existing lotteries on selected campsites.
   * @param {Object} transaction Active Firestore transaction.
   * @param {string} lotteryId Lottery to exclude from the check.
   * @param {string[]} ids Selected campsite IDs.
   * @param {number} start Booking start in milliseconds.
   * @param {number} end Booking end in milliseconds.
   */
  async function requireNoLotteryOverlap(
      transaction, lotteryId, ids, start, end) {
    const candidates = await transaction.get(
        lotteries.where("bookingEnd", ">=", start),
    );
    if (candidates.docs.some((other) => {
      const period = other.data();
      return other.id !== lotteryId && period.bookingStart <= end &&
        sitesFor(period).some((id) => ids.includes(id));
    })) {
      fail("already-exists",
          "A participating campsite already has a lottery in that period.");
    }
  }

  /** Checks that no active reservation overlaps the selected period.
   * @param {Object} transaction Active Firestore transaction.
   * @param {string[]} ids Selected campsite IDs.
   * @param {number} start Booking start in milliseconds.
   * @param {number} end Booking end in milliseconds.
   */
  async function requireNoReservations(transaction, ids, start, end) {
    for (const id of ids) {
      const bookings = await transaction.get(
          reservations.where("campsiteId", "==", id),
      );
      if (bookings.docs.some((booking) => booking.get("cancelled") !== true &&
          overlaps(start, end, booking.get("bookedPeriodStart")?.toMillis?.(),
              booking.get("bookedPeriodEnd")?.toMillis?.()))) {
        fail("failed-precondition", "A selected campsite is already booked.");
      }
    }
  }

  /** Saves an invitee's decision and adds accepted campsites atomically.
   * @param {Object} request Firebase callable request.
   * @return {Promise<Object>} Saved decision.
   */
  async function respondToSharedLotteryInvitation(request) {
    const {invitationId, accept} = request.data || {};
    if (!validId(invitationId) || typeof accept !== "boolean") {
      fail("invalid-argument", "Select a valid invitation and response.");
    }
    return db.runTransaction(async (transaction) => {
      const accountId = await verifyAccount(transaction, request);
      const invitationRef = invitations.doc(invitationId);
      const invitation = await transaction.get(invitationRef);
      if (invitation.get("inviteeId") !== accountId) {
        fail("permission-denied", "Only the invited owner can respond.");
      }
      const decision = accept ? "ACCEPTED" : "DECLINED";
      if (invitation.get("status") === decision) return {status: decision};
      if (invitation.get("status") !== "PENDING") {
        fail("failed-precondition",
            "This invitation has already been answered.");
      }
      const campsiteId = invitation.get("campsiteId");
      const lotteryId = invitation.get("lotteryId");
      const lotteryRef = lotteries.doc(lotteryId);
      const [lotteryDoc, site] = await transaction.getAll(
          lotteryRef, campsites.doc(campsiteId),
      );
      const lottery = lotteryDoc.data();
      if (!lottery?.crossOwner || lottery.drawCompleted ||
          lottery.drawStatus !== "PENDING" ||
          now() >= lottery.registrationStart) {
        fail("failed-precondition", "This invitation has expired.");
      }
      if (site.get("ownerID") !== accountId ||
          await ownerRevoked(transaction, accountId)) {
        fail("permission-denied", "You must own the invited campsite.");
      }

      if (accept) {
        const {bookingStart, bookingEnd} = lottery;
        requireAvailability([site], bookingStart, bookingEnd);
        const locks = await lockSites(transaction, [campsiteId]);
        await requireNoLotteryOverlap(
            transaction, lotteryId, [campsiteId], bookingStart, bookingEnd,
        );
        await requireNoReservations(
            transaction, [campsiteId], bookingStart, bookingEnd,
        );
        if (now() >= lottery.registrationStart) {
          fail("failed-precondition", "This invitation has expired.");
        }
        touchLocks(transaction, locks);
        transaction.update(lotteryRef, {
          campsiteIds: [...new Set([...sitesFor(lottery), campsiteId])],
        });
      }
      transaction.update(invitationRef, {
        status: decision, respondedAt: FieldValue.serverTimestamp(),
      });
      return {status: decision};
    });
  }

  /** Creates or edits a shared lottery.
   * @param {Object} request Firebase callable request.
   * @return {Promise<Object>} Saved lottery ID.
   */
  async function saveLotterySettings(request) {
    const data = request.data || {};
    const {lotteryId, registrationStart, registrationEnd, bookingStart,
      bookingEnd, numberOfWinners, waitlistCapacity = null} = data;
    const lotteryName = typeof data.lotteryName === "string" ?
      data.lotteryName.trim() : "";
    const dates = [
      registrationStart, registrationEnd, bookingStart, bookingEnd,
    ];
    if (!validId(lotteryId) || !lotteryName || lotteryName.length > 200 ||
        !dates.every((value) => Number.isSafeInteger(value) && value > 0 &&
          value <= 253402300799999) ||
        !(registrationStart < registrationEnd &&
          registrationEnd < bookingStart &&
          bookingStart < bookingEnd) ||
        !Number.isInteger(numberOfWinners) || numberOfWinners < 1 ||
        numberOfWinners > 2147483647 ||
        (waitlistCapacity !== null &&
          (!Number.isInteger(waitlistCapacity) || waitlistCapacity < 1 ||
            waitlistCapacity > 2147483647))) {
      fail("invalid-argument", "Check the lottery name, dates, and capacity.");
    }
    const invitedIds = data.invitedCampsiteIds ?? [];
    if (!Array.isArray(invitedIds) || invitedIds.length > 100 ||
        !invitedIds.every(validId) ||
        new Set(invitedIds).size !== invitedIds.length ||
        (data.create !== true && invitedIds.length > 0)) {
      fail("invalid-argument", "Select distinct campsites to invite.");
    }
    const settings = {lotteryName, registrationStart, registrationEnd,
      bookingStart, bookingEnd, numberOfWinners, waitlistCapacity};

    return db.runTransaction(async (transaction) => {
      const accountId = await verifyAccount(transaction, request);
      const ref = lotteries.doc(lotteryId);
      const saved = await transaction.get(ref);
      const current = saved.data();
      if (data.create !== true && !current) {
        fail("not-found", "Lottery not found.");
      }
      if (current?.crossOwner && data.create !== true) {
        fail("failed-precondition", "Cross-owner lottery settings are fixed.");
      }
      const previousIds = current ? sitesFor(current) : [];
      const ids = data.create === true ? data.campsiteIds :
        data.campsiteIds ?? previousIds;
      if (!Array.isArray(ids) || !ids.length || !ids.every(validId) ||
          new Set(ids).size !== ids.length ||
          ids.length + invitedIds.length > 100 ||
          invitedIds.some((id) => ids.includes(id))) {
        fail("invalid-argument", "Select up to 100 distinct campsites.");
      }
      if (data.create === true && current &&
          (current.crossOwner || invitedIds.length)) {
        fail("already-exists", "This shared lottery already exists.");
      }
      const affectedIds = [...new Set([...previousIds, ...ids])];
      if (!affectedIds.every(validId)) {
        fail("failed-precondition", "The lottery has an invalid campsite.");
      }
      const sites = await transaction.getAll(
          ...affectedIds.map((id) => campsites.doc(id)),
      );
      if (sites.some((site) => site.get("ownerID") !== accountId) ||
          await ownerRevoked(transaction, accountId)) {
        fail("permission-denied", "You must own every participating campsite.");
      }

      if (data.create === true && current) {
        const sameSites =
          JSON.stringify(ids) === JSON.stringify(sitesFor(current));
        if (sameSites &&
            Object.keys(settings).every(
                (key) => settings[key] === current[key],
            )) {
          return {lotteryId};
        }
        fail("already-exists", "This lottery already exists.");
      }

      const sitesChanged = ids.length !== previousIds.length ||
        ids.some((id) => !previousIds.includes(id));
      if (current) {
        if (now() >= current.registrationEnd) {
          fail("failed-precondition",
              "Lottery has already finished. Cannot edit details.");
        }
        if (current.drawCompleted ||
            !["PENDING", undefined].includes(current.drawStatus)) {
          fail("failed-precondition", "The draw has already started.");
        }
        const started = now() >= current.registrationStart;
        const datesChanged = [
          "registrationStart", "registrationEnd", "bookingStart", "bookingEnd",
        ].some((key) => current[key] !== settings[key]);
        const savedWinners = current.numberOfWinners ?? 1;
        const winnersChanged = savedWinners !== numberOfWinners;
        const oldCapacity = current.waitlistCapacity ?? null;
        if (started && (datesChanged || winnersChanged ||
          sitesChanged || oldCapacity !== waitlistCapacity)) {
          fail("failed-precondition",
              "Lottery settings are locked after registration opens.");
        }
        if (started) {
          transaction.update(ref, {lotteryName});
          return {lotteryId};
        }
        if (oldCapacity !== waitlistCapacity &&
            waitlistCapacity !== null &&
            waitlistCapacity < (current.entrantCount ?? 0)) {
          fail("failed-precondition",
              "The waitlist capacity cannot be changed to that value.");
        }
      }
      if (registrationStart !== current?.registrationStart &&
          registrationStart <= now()) {
        fail("invalid-argument", "Registration must start in the future.");
      }

      const invitedSites = invitedIds.length ? await transaction.getAll(
          ...invitedIds.map((id) => campsites.doc(id)),
      ) : [];
      const invitedOwners = new Set(invitedSites.map((site) =>
        site.get("ownerID")));
      for (const ownerId of invitedOwners) {
        if (ownerId === accountId || await ownerRevoked(transaction, ownerId)) {
          fail("failed-precondition", "Select a campsite from another owner.");
        }
        const owner = await transaction.get(
            db.collection("accounts").doc(ownerId),
        );
        if (!owner.exists || owner.get("deletionPending") === true) {
          fail("failed-precondition", "The invited owner is unavailable.");
        }
      }
      requireAvailability(
          [...sites.filter((site) => ids.includes(site.id)), ...invitedSites],
          bookingStart, bookingEnd,
      );
      if (!current || sitesChanged ||
          current.bookingStart !== bookingStart ||
          current.bookingEnd !== bookingEnd) {
        const locks = await lockSites(transaction, affectedIds);
        await requireNoLotteryOverlap(
            transaction, lotteryId, [...ids, ...invitedIds],
            bookingStart, bookingEnd,
        );
        if (invitedIds.length) {
          await requireNoReservations(
              transaction, [...ids, ...invitedIds], bookingStart, bookingEnd,
          );
          if (now() >= registrationStart) {
            fail("failed-precondition",
                "Registration must start in the future.");
          }
        }
        touchLocks(transaction, locks);
      }

      if (current) {
        transaction.update(ref, sitesChanged ?
          {...settings, campsiteId: ids[0], campsiteIds: ids} : settings);
      } else {
        transaction.create(ref, {...settings, id: lotteryId,
          campsiteId: ids[0], campsiteIds: ids, entrantCount: 0,
          drawCompleted: false, drawCompletedAt: 0, drawStatus: "PENDING",
          drawStartedAt: 0, ...(invitedIds.length ? {crossOwner: true} : {})});
        for (const site of invitedSites) {
          transaction.create(invitations.doc(), {
            lotteryId, campsiteId: site.id, inviteeId: site.get("ownerID"),
            status: "PENDING",
          });
        }
      }
      return {lotteryId};
    });
  }

  // AI Citation [AI-55] (Bhav Saluja). Saves acknowledgment with the booking.
  // See the team AI Documentation Google Doc.
  /** Checks availability or creates a reservation with its acknowledgment.
   * @param {Object} request Firebase callable request.
   * @return {Promise<Object>} Availability or the saved reservation ID.
   */
  async function confirmLotteryBooking(request) {
    const {lotteryId, campsiteId, start, end, checkOnly,
      rulesAccepted, rulesVersion, numberOfGuests} = request.data || {};
    if ((checkOnly !== true || numberOfGuests !== undefined) &&
        (!Number.isSafeInteger(numberOfGuests) || numberOfGuests < 1)) {
      fail("invalid-argument", "Enter a valid number of guests.");
    }
    if (!validId(lotteryId) || !validId(campsiteId) ||
        !Number.isSafeInteger(start) || !Number.isSafeInteger(end) ||
        start >= end) {
      fail(
          "invalid-argument",
          "Select a campsite and valid check-in and checkout dates.",
      );
    }
    return db.runTransaction(async (transaction) => {
      const accountId = await verifyAccount(transaction, request);
      const lotteryRef = lotteries.doc(lotteryId);
      const reservationId = createHash("sha256")
          .update(JSON.stringify([lotteryId, accountId])).digest("hex");
      const reservation = reservations.doc(reservationId);
      const [lotteryDoc, entry, result, existing, site] =
        await transaction.getAll(
            lotteryRef,
            db.collection("waitingList").doc(lotteryId + "_" + accountId),
            db.collection("lotteryDrawResults").doc(lotteryId),
            reservation, campsites.doc(campsiteId),
        );
      const lottery = lotteryDoc.data();
      if (!lottery?.drawCompleted || entry.get("drawStatus") !== "WINNER" ||
          entry.get("accountId") !== accountId ||
          entry.get("lotteryId") !== lotteryId ||
          !result.get("winnerIds")?.includes(accountId) ||
          result.get("declinedIds")?.includes(accountId)) {
        fail("permission-denied", "There is no winning offer to confirm.");
      }
      if (checkOnly !== true &&
          (rulesAccepted !== true || typeof rulesVersion !== "string")) {
        fail("failed-precondition", "Acknowledge the campsite rules to book.");
      }
      if (existing.exists) {
        if (existing.get("campsiteId") === campsiteId &&
            existing.get("bookedPeriodStart").toMillis() === start &&
            existing.get("bookedPeriodEnd").toMillis() === end &&
            existing.get("cancelled") === false) {
          if (checkOnly !== true) {
            return {
              reservationId,
              numberOfGuests: existing.get("numberOfGuests") ?? null,
              bookedNightlyPrice: existing.get("bookedNightlyPrice") ?? null,
            };
          }
        }
        fail("already-exists", "This winning offer has already been used.");
      }
      if (!site.exists || !sitesFor(lottery).includes(campsiteId) ||
          start < lottery.bookingStart || end > lottery.bookingEnd ||
          start < now()) {
        fail(
            "invalid-argument",
            "Choose a participating campsite and future dates within the " +
              "lottery period.",
        );
      }

      if (await ownerRevoked(transaction, site.get("ownerID"))) {
        fail(
            "failed-precondition",
            "New bookings are closed for this campsite.",
        );
      }

      const maxOccupancy = site.get("maxOccupancy");
      if (numberOfGuests !== undefined &&
          (!Number.isSafeInteger(maxOccupancy) ||
            numberOfGuests > maxOccupancy)) {
        fail("invalid-argument", "The party size exceeds campsite capacity.");
      }
      const nightlyPrice = site.get("pricePerNight");
      const bookedNightlyPrice = Number.isFinite(nightlyPrice) &&
          nightlyPrice >= 0 ? nightlyPrice : null;
      const siteStart = site.get("bookingPeriodStart")?.toMillis?.();
      const siteEnd = site.get("bookingPeriodEnd")?.toMillis?.();
      if (siteStart > 1 && siteEnd > siteStart &&
          (start < siteStart || end > siteEnd)) {
        fail(
            "failed-precondition",
            "Those dates are outside this campsite's available period.",
        );
      }

      const prior = await transaction.get(
          reservations.where("accountId", "==", accountId),
      );
      if (prior.docs.some((booking) =>
        usesLotteryOffer(booking, lotteryId, lottery))) {
        fail("already-exists", "A reservation already exists for this offer.");
      }

      const locks = await lockSites(transaction, [campsiteId]);
      const bookings = await transaction.get(
          reservations.where("campsiteId", "==", campsiteId),
      );
      if (bookings.docs.some((booking) => booking.get("cancelled") !== true &&
        overlaps(start, end, booking.get("bookedPeriodStart")?.toMillis?.(),
            booking.get("bookedPeriodEnd")?.toMillis?.()))) {
        fail(
            "already-exists",
            "That campsite is booked for those dates. Choose another " +
              "campsite or period.",
        );
      }
      if (checkOnly === true) {
        return {available: true};
      }
      const rules = bookingRules(site);
      if (rulesVersion !== rules.version) {
        fail("failed-precondition",
            "Campsite rules changed. Review and acknowledge the updated rules.",
            "rules-changed");
      }
      touchLocks(transaction, locks);
      // Entrants watch this public lottery document and immediately reload
      // the private date ranges through listLotteryBookingAvailability.
      transaction.update(lotteryRef, {
        availabilityUpdatedAt: FieldValue.serverTimestamp(),
      });
      transaction.create(reservation, {
        id: reservationId, lotteryId, accountId, campsiteId,
        bookedPeriodStart: Timestamp.fromMillis(start),
        bookedPeriodEnd: Timestamp.fromMillis(end),
        cancelled: false, status: "confirmed",
        numberOfGuests,
        bookedNightlyPrice,
        rulesAcknowledgment: {
          entrantId: accountId,
          reservationId,
          acknowledgedAt: FieldValue.serverTimestamp(),
          rulesVersion: rules.version,
          rulesText: rules.text,
        },
      });
      return {
        reservationId,
        numberOfGuests,
        bookedNightlyPrice,
      };
    });
  }

  /**
   * Returns the dates a winning entrant can still reserve at one campsite.
   *
   * This deliberately returns only occupied date ranges, not account or
   * reservation details. A later confirmation still runs in a transaction,
   * so an availability response can never reserve a date by itself.
   *
   * @param {Object} request Callable request from the Android app.
   * @return {Promise<Object>} The usable period, booked ranges, and rules.
   */
  async function listLotteryBookingAvailability(request) {
    const {lotteryId, campsiteId} = request.data || {};
    if (!validId(lotteryId) || !validId(campsiteId)) {
      fail("invalid-argument", "Select a valid lottery and campsite.");
    }

    return db.runTransaction(async (transaction) => {
      const accountId = await verifyAccount(transaction, request);
      const [lotteryDoc, entry, result, site] = await transaction.getAll(
          lotteries.doc(lotteryId),
          db.collection("waitingList").doc(lotteryId + "_" + accountId),
          db.collection("lotteryDrawResults").doc(lotteryId),
          campsites.doc(campsiteId),
      );
      const lottery = lotteryDoc.data();
      if (!lottery?.drawCompleted || entry.get("drawStatus") !== "WINNER" ||
          entry.get("accountId") !== accountId ||
          entry.get("lotteryId") !== lotteryId ||
          !result.get("winnerIds")?.includes(accountId) ||
          result.get("declinedIds")?.includes(accountId)) {
        fail("permission-denied", "There is no winning offer to view.");
      }
      if (!site.exists || !sitesFor(lottery).includes(campsiteId)) {
        fail("invalid-argument", "Choose a participating campsite.");
      }
      if (await ownerRevoked(transaction, site.get("ownerID"))) {
        fail(
            "failed-precondition",
            "New bookings are closed for this campsite.",
        );
      }

      const siteStart = site.get("bookingPeriodStart")?.toMillis?.();
      const siteEnd = site.get("bookingPeriodEnd")?.toMillis?.();
      const bookingStart = siteStart > 1 && siteEnd > siteStart ?
        Math.max(lottery.bookingStart, siteStart) : lottery.bookingStart;
      const bookingEnd = siteStart > 1 && siteEnd > siteStart ?
        Math.min(lottery.bookingEnd, siteEnd) : lottery.bookingEnd;
      const bookings = await transaction.get(
          reservations.where("campsiteId", "==", campsiteId),
      );
      const bookedPeriods = bookings.docs.flatMap((booking) => {
        const start = booking.get("bookedPeriodStart")?.toMillis?.();
        const end = booking.get("bookedPeriodEnd")?.toMillis?.();
        const validPeriod = Number.isSafeInteger(start) &&
          Number.isSafeInteger(end) && start < end;
        return booking.get("cancelled") !== true && validPeriod ?
          [{start, end}] : [];
      });
      return {
        bookingStart, bookingEnd, bookedPeriods, rules: bookingRules(site),
      };
    });
  }

  return {
    saveLotterySettings,
    listSharedLotteryInvitations,
    respondToSharedLotteryInvitation,
    confirmLotteryBooking,
    listLotteryBookingAvailability,
  };
}

module.exports = (db) => {
  const {onCall} = require("firebase-functions/v2/https");
  const handlers = sharedLotteryHandlers(db);
  return {
    saveLotterySettings: onCall(handlers.saveLotterySettings),
    listSharedLotteryInvitations: onCall(handlers.listSharedLotteryInvitations),
    respondToSharedLotteryInvitation: onCall(
        handlers.respondToSharedLotteryInvitation,
    ),
    confirmLotteryBooking: onCall(handlers.confirmLotteryBooking),
    listLotteryBookingAvailability: onCall(
        handlers.listLotteryBookingAvailability,
    ),
  };
};
module.exports.sharedLotteryHandlers = sharedLotteryHandlers;
module.exports.usesLotteryOffer = usesLotteryOffer;
