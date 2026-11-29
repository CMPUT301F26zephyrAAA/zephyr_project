// AI Citation [AI-45]
// Anthropic, Claude Code assisted with generating emulator tests for
// US 01.04.02 multi-campsite winner bookings.
// AI usage and citation documented in the team AI Documentation.
// Verifies that a multi-campsite winner can book one campsite once and that
// the booking updates availability, against confirmLotteryBooking and
// listLotteryBookingAvailability on local emulators only.
// Hiral - [AI-16] OpenAI ChatGPT Implement admin assigning roles functionality
const assert = require("node:assert/strict");
const {randomUUID} = require("node:crypto");
const {before, test} = require("node:test");
const {initializeApp} = require("firebase-admin/app");
const {getFirestore} = require("firebase-admin/firestore");
const {sharedLotteryHandlers} = require("../sharedLotteries");

const projectId = "demo-zephyr-win-choice";
const auth = "http://127.0.0.1:9099";
const functions = `http://127.0.0.1:5001/${projectId}/us-central1`;
const app = initializeApp({projectId});
const db = getFirestore(app);
const hour = 3600000;
const day = 24 * hour;
const users = {};

before(async () => {
  // Never run against a real project.
  assert.equal(process.env.FIRESTORE_EMULATOR_HOST, "127.0.0.1:8082");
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
  const bookingStart = now + day;
  const bookingEnd = now + 6 * day;
  const siteIds = [];
  for (let i = 0; i < 3; i++) {
    const id = `site-${randomUUID()}`;
    siteIds.push(id);
    await db.doc(`campsite/${id}`).set({
      id,
      name: `Site ${i}`,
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

// AI Citation [AI-55] (Bhav Saluja). Includes the chosen campsite's rules.
// See the team AI Documentation Google Doc.
/**
 * Loads the selected campsite's rules and prepares a confirmation request.
 * @param {Object} user Winning entrant.
 * @param {Object} stay Chosen lottery, campsite, and dates.
 * @return {Promise<Object>} Booking request with the acknowledged version.
 */
async function acknowledgedStay(user, stay) {
  const {lotteryId, campsiteId} = stay;
  const availability = await call("listLotteryBookingAvailability", user, {
    lotteryId, campsiteId,
  });
  assert.ok(availability.result?.rules?.version, JSON.stringify(availability));
  return {...stay, numberOfGuests: 1, rulesAccepted: true,
    rulesVersion: availability.result.rules.version};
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

test("a winner books one campsite and cannot book a second", async () => {
  const {lotteryId, siteIds, bookingStart} = await seedWin([users.winner]);
  const stay = {lotteryId, start: bookingStart, end: bookingStart + day};

  const first = await call("confirmLotteryBooking", users.winner,
      await acknowledgedStay(users.winner, {...stay, campsiteId: siteIds[1]}));
  assert.ok(first.result, JSON.stringify(first));

  const second = await call("confirmLotteryBooking", users.winner,
      await acknowledgedStay(users.winner, {...stay, campsiteId: siteIds[2]}));
  assert.equal(second.error?.status, "ALREADY_EXISTS");

  const saved = await reservationsFor(users.winner, lotteryId);
  assert.equal(saved.length, 1);
  assert.equal(saved[0].campsiteId, siteIds[1]);
  assert.equal(saved[0].status, "confirmed");
  assert.equal(saved[0].cancelled, false);
});

test("two confirmations sent at once for different campsites save one",
    async () => {
      const {lotteryId, siteIds, bookingStart} = await seedWin([users.winner]);
      // Calls the handler in this process so both transactions really overlap.
      const {confirmLotteryBooking} = sharedLotteryHandlers(db);
      const stays = await Promise.all([siteIds[0], siteIds[2]]
          .map((campsiteId) => acknowledgedStay(users.winner, {
            lotteryId, campsiteId, start: bookingStart, end: bookingStart + day,
          })));
      const outcomes = await Promise.allSettled(stays.map((data) =>
        confirmLotteryBooking({auth: {uid: users.winner.localId}, data})));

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
        lotteryId,
        start: bookingStart,
        end: bookingStart + day,
        numberOfGuests: 1,
      };

      const booked = await call("confirmLotteryBooking", users.winner,
          await acknowledgedStay(users.winner, {
            ...night, campsiteId: siteIds[0],
          }));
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
          {...night, campsiteId: siteIds[0], rulesAccepted: true,
            rulesVersion: availability.result.rules.version});
      assert.equal(sameNight.error?.status, "ALREADY_EXISTS");
      const otherCampsite = await call("confirmLotteryBooking",
          users.otherWinner, {...night, campsiteId: siteIds[1],
            rulesAccepted: true, rulesVersion: otherSite.result.rules.version});
      assert.ok(otherCampsite.result, JSON.stringify(otherCampsite));
    });
