// AI Citation [AI-45]
// Anthropic, Claude Code assisted with generating emulator tests for
// US 01.04.02 multi-campsite winner bookings.
// AI usage and citation documented in the team AI Documentation.
// Verifies that a multi-campsite winner can book one campsite once and that
// the booking updates availability, against confirmLotteryBooking and
// listLotteryBookingAvailability on local emulators only.
// Hiral - [AI-16] OpenAI ChatGPT Implement admin assigning roles functionality
// Hiral - [AI-15] OpenAI ChatGPT Implement cross-owner shared campsite lottery
const assert = require("node:assert/strict");
const {randomUUID} = require("node:crypto");
const {before, test} = require("node:test");
const {initializeApp} = require("firebase-admin/app");
const {getFirestore} = require("firebase-admin/firestore");
const {sharedLotteryHandlers} = require("../sharedLotteries");

const projectId = process.env.WIN_CHOICE_TEST_PROJECT_ID ||
  "demo-zephyr-win-choice";
const authHost = process.env.FIREBASE_AUTH_EMULATOR_HOST || "127.0.0.1:9099";
const functionsHost = process.env.FUNCTIONS_EMULATOR_HOST || "127.0.0.1:5001";
const auth = `http://${authHost}`;
const functions = `http://${functionsHost}/${projectId}/us-central1`;
const app = initializeApp({projectId});
const db = getFirestore(app);
const hour = 3600000;
const day = 24 * hour;
const users = {};

before(async () => {
  // Never run against a real project.
  assert.match(projectId, /^demo-/);
  const firestoreHost = process.env.FIRESTORE_EMULATOR_HOST;
  for (const host of [authHost, functionsHost, firestoreHost]) {
    assert.match(host || "", /^127\.0\.0\.1:\d+$/);
  }
  for (const key of ["owner", "winner", "otherWinner"]) {
    const response = await fetch(
        auth + "/identitytoolkit.googleapis.com/v1/accounts:signUp?key=local",
        {
          method: "POST",
          headers: {"Content-Type": "application/json"},
          body: JSON.stringify({returnSecureToken: true}),
        },
    );
    assert.equal(response.ok, true);
    const user = await response.json();
    users[key] = {...user, accountId: `auth_${user.localId}`};
    await db.doc(`accounts/${users[key].accountId}`).set({
      id: users[key].accountId,
      userType: ["entrant", "owner"],
    });
  }
});

/**
 * Saves a completed lottery over three campsites with the given winners.
 * @param {Array<Object>} winners Auth emulator users who won.
 * @return {Promise<Object>} Lottery ID, campsite IDs, and booking start.
 */
async function seedWin(winners) {
  const now = Date.now();
  const bookingStart = Math.ceil(now / day) * day + day;
  const bookingEnd = now + 6 * day;
  const siteIds = [];
  for (let i = 0; i < 3; i++) {
    const id = `site-${randomUUID()}`;
    siteIds.push(id);
    await db.doc(`campsite/${id}`).set({
      id,
      name: `Site ${i}`,
      rules: `Quiet hours at Site ${i} start at 10 pm.`,
      pricePerNight: 65.25,
      ownerID: users.owner.accountId,
      maxOccupancy: 4,
      bookingPeriodStart: new Date(now),
      bookingPeriodEnd: new Date(now + 30 * day),
    });
  }
  const lotteryId = `lottery-${randomUUID()}`;
  await db.doc(`lottery/${lotteryId}`).set({
    id: lotteryId,
    lotteryName: "Summer Draw",
    campsiteId: siteIds[0],
    campsiteIds: siteIds,
    registrationStart: now - 2 * day,
    registrationEnd: now - day,
    bookingStart,
    bookingEnd,
    numberOfWinners: winners.length,
    drawCompleted: true,
    drawStatus: "COMPLETED",
  });
  for (const winner of winners) {
    await db.doc(`waitingList/${lotteryId}_${winner.accountId}`).set({
      lotteryId,
      accountId: winner.accountId,
      drawStatus: "WINNER",
    });
  }
  await db.doc(`lotteryDrawResults/${lotteryId}`).set({
    lotteryId,
    winnerIds: winners.map((winner) => winner.accountId),
    declinedIds: [],
  });
  return {lotteryId, siteIds, bookingStart};
}

/**
 * Calls a callable function as the given user.
 * @param {string} endpoint Callable function name.
 * @param {Object} user Auth emulator user.
 * @param {Object} data Callable parameters.
 * @return {Promise<Object>} Callable response body.
 */
async function call(endpoint, user, data) {
  const response = await fetch(`${functions}/${endpoint}`, {
    method: "POST",
    headers: {
      "Authorization": `Bearer ${user.idToken}`,
      "Content-Type": "application/json",
    },
    body: JSON.stringify({data}),
  });
  return response.json();
}

/**
 * Lists a user's reservations for a lottery.
 * @param {Object} user Auth emulator user.
 * @param {string} lotteryId Lottery that produced the offer.
 * @return {Promise<Array<Object>>} Saved reservations.
 */
async function reservationsFor(user, lotteryId) {
  const saved = await db.collection("reservation")
      .where("accountId", "==", user.accountId).get();
  return saved.docs.map((doc) => doc.data())
      .filter((reservation) => reservation.lotteryId === lotteryId);
}

// AI Citation [AI-16-Bhav] [AI-17-Bhav].
// Uses the rules returned for the selected site.
// See Bhav's entry in the team AI Documentation.
/**
 * Prepares acknowledgment of the current policy for a booking request.
 * @param {Object} user Auth emulator user.
 * @param {string} lotteryId Winning lottery.
 * @param {string} campsiteId Chosen campsite.
 * @return {Promise<Object>} Selected site and acknowledgment fields.
 */
async function acknowledgedSite(user, lotteryId, campsiteId) {
  const {result} = await call("listLotteryBookingAvailability", user, {
    lotteryId, campsiteId,
  });
  return {campsiteId, bookingTimeZone: "UTC", numberOfGuests: 1,
    rulesAccepted: true, rulesVersion: result.rules.version};
}

test("a winner books one campsite and cannot book a second", async () => {
  const {lotteryId, siteIds, bookingStart} = await seedWin([users.winner]);
  const stay = {lotteryId, start: bookingStart, end: bookingStart + day};

  const firstSite = await acknowledgedSite(users.winner, lotteryId, siteIds[1]);
  const first = await call("confirmLotteryBooking", users.winner,
      {...stay, ...firstSite});
  assert.ok(first.result, JSON.stringify(first));

  const secondSite = await acknowledgedSite(users.winner, lotteryId,
      siteIds[2]);
  const second = await call("confirmLotteryBooking", users.winner,
      {...stay, ...secondSite});
  assert.equal(second.error?.status, "ALREADY_EXISTS");

  const saved = await reservationsFor(users.winner, lotteryId);
  assert.equal(saved.length, 1);
  assert.equal(saved[0].campsiteId, siteIds[1]);
  assert.equal(saved[0].status, "confirmed");
  assert.equal(saved[0].cancelled, false);
  assert.equal(saved[0].rulesAcknowledgment.rulesText,
      "Quiet hours at Site 1 start at 10 pm.");
});

test("two confirmations sent at once for different campsites save one",
    async () => {
      const {lotteryId, siteIds, bookingStart} = await seedWin([users.winner]);
      // Calls the handler in this process so both transactions really overlap.
      const {confirmLotteryBooking} = sharedLotteryHandlers(db);
      const selectedSites = await Promise.all([siteIds[0], siteIds[2]]
          .map((id) => acknowledgedSite(users.winner, lotteryId, id)));
      const confirm = (site) => confirmLotteryBooking({
        auth: {uid: users.winner.localId},
        data: {
          lotteryId,
          ...site,
          start: bookingStart,
          end: bookingStart + day,
        },
      });

      const outcomes = await Promise.allSettled(
          selectedSites.map(confirm),
      );

      assert.equal(
          outcomes.filter((outcome) => outcome.status === "fulfilled").length,
          1,
          JSON.stringify(outcomes.map((outcome) =>
            outcome.reason?.code ?? outcome.status)),
      );
      assert.equal((await reservationsFor(users.winner, lotteryId)).length, 1);
    });

test("a confirmed stay shows as booked to the lottery's other winners",
    async () => {
      const {lotteryId, siteIds, bookingStart} =
        await seedWin([users.winner, users.otherWinner]);
      const night = {
        lotteryId, start: bookingStart, end: bookingStart + day,
        numberOfGuests: 1,
      };

      const selected = await acknowledgedSite(users.winner, lotteryId,
          siteIds[0]);
      const booked = await call("confirmLotteryBooking", users.winner,
          {...night, ...selected});
      assert.ok(booked.result, JSON.stringify(booked));
      const lottery = await db.doc(`lottery/${lotteryId}`).get();
      assert.ok(lottery.get("availabilityUpdatedAt"));

      const availability = await call("listLotteryBookingAvailability",
          users.otherWinner, {lotteryId, campsiteId: siteIds[0]});
      assert.deepEqual(availability.result.bookedPeriods,
          [{start: night.start, end: night.end}]);
      const otherSite = await call("listLotteryBookingAvailability",
          users.otherWinner, {lotteryId, campsiteId: siteIds[1]});
      assert.deepEqual(otherSite.result.bookedPeriods, []);

      const sameNight = await call("confirmLotteryBooking", users.otherWinner,
          {...night, ...selected});
      assert.equal(sameNight.error?.status, "ALREADY_EXISTS");
      const alternative = await acknowledgedSite(users.otherWinner, lotteryId,
          siteIds[1]);
      const otherCampsite = await call("confirmLotteryBooking",
          users.otherWinner, {...night, ...alternative});
      assert.ok(otherCampsite.result, JSON.stringify(otherCampsite));
    });
