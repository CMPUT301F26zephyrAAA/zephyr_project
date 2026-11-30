// AI Citation [AI-41], [AI-42]
// Anthropic, Claude Code assisted with generating emulator tests for
// US 02.04.04 booking checks in saveLotterySettings and the lottery rules.
// AI usage and citation documented in the team AI Documentation.
// Verifies US 02.04.04 against the saveLotterySettings and
// confirmLotteryBooking callables and the lottery Firestore rules,
// on local emulators only.
// Hiral - [AI-16] OpenAI ChatGPT Implement admin assigning roles functionality
const assert = require("node:assert/strict");
const {randomUUID} = require("node:crypto");
const {before, test} = require("node:test");
const {initializeApp} = require("firebase-admin/app");
const {FieldValue, getFirestore} = require("firebase-admin/firestore");

const projectId = "demo-zephyr-booking";
const authHost = process.env.FIREBASE_AUTH_EMULATOR_HOST || "127.0.0.1:9099";
const functionsHost = process.env.FUNCTIONS_EMULATOR_HOST || "127.0.0.1:5001";
const firestoreHost = process.env.FIRESTORE_EMULATOR_HOST;
const auth = `http://${authHost}`;
const functions = `http://${functionsHost}/${projectId}/us-central1`;
const documents = `projects/${projectId}/databases/(default)/documents`;
const firestore = `http://${firestoreHost}/v1/${documents}`;
const app = initializeApp({projectId});
const db = getFirestore(app);
const hour = 3600000;
const day = 24 * hour;
const nextUtcMidnight = () => Math.ceil(Date.now() / day) * day;
const users = {};

before(async () => {
  // Never run against a real project.
  for (const host of [authHost, functionsHost, firestoreHost]) {
    assert.match(host || "", /^127\.0\.0\.1:\d+$/);
  }
  for (const key of ["owner", "outsider", "winner", "formerEntrant"]) {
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
 * Creates a campsite owned by the supplied test owner.
 * @param {Object} owner Owner account fixture.
 * @return {Promise<string>} Campsite ID.
 */
async function campsite(owner = users.owner) {
  const id = `site-${randomUUID()}`;
  await db.doc(`campsite/${id}`).set({
    id,
    ownerID: owner.accountId,
    pricePerNight: 65.25,
    maxOccupancy: 4,
    bookingPeriodStart: new Date(Date.now() - day),
    bookingPeriodEnd: new Date(Date.now() + 30 * day),
  });
  return id;
}

/**
 * Builds lottery settings with registration tomorrow and booking on day 3.
 * @param {Object} overrides Fields to replace.
 * @return {Object} Callable lottery settings.
 */
function settings(overrides = {}) {
  const now = Date.now();
  return {
    lotteryName: "Test lottery",
    registrationStart: now + day,
    registrationEnd: now + 2 * day,
    bookingStart: now + 3 * day,
    bookingEnd: now + 4 * day - 60000,
    numberOfWinners: 1,
    waitlistCapacity: null,
    ...overrides,
  };
}

/**
 * Calls a callable function as the given user.
 * @param {string} endpoint Callable function name.
 * @param {Object|null} user Auth emulator user, if signed in.
 * @param {Object} data Callable parameters.
 * @return {Promise<Object>} Callable response body.
 */
async function call(endpoint, user, data) {
  const headers = {"Content-Type": "application/json"};
  if (user) {
    headers.Authorization = `Bearer ${user.idToken}`;
  }
  const response = await fetch(`${functions}/${endpoint}`, {
    method: "POST",
    headers,
    body: JSON.stringify({data}),
  });
  return response.json();
}

/**
 * Creates a lottery through saveLotterySettings, as the app does.
 * @param {string[]} siteIds Participating campsites.
 * @param {Object} overrides Settings to replace.
 * @param {Object|null} user Caller, the owner by default.
 * @return {Promise<Object>} Callable response body.
 */
function create(siteIds, overrides = {}, user = users.owner) {
  return call("saveLotterySettings", user, {
    create: true,
    lotteryId: `lottery-${randomUUID()}`,
    campsiteIds: siteIds,
    ...settings(overrides),
  });
}

/**
 * Edits a lottery through saveLotterySettings, as the app does.
 * @param {string} lotteryId Lottery to edit.
 * @param {Object} values Full lottery settings.
 * @return {Promise<Object>} Callable response body.
 */
function update(lotteryId, values) {
  return call("saveLotterySettings", users.owner, {lotteryId, ...values});
}

/**
 * Saves a lottery directly with admin access, for fixtures.
 * @param {Object} fields Lottery fields.
 * @return {Promise<string>} Lottery ID.
 */
async function seed(fields) {
  const id = `seed-${randomUUID()}`;
  await db.doc(`lottery/${id}`).set({
    id,
    entrantCount: 0,
    drawCompleted: false,
    drawStatus: "PENDING",
    ...settings(),
    ...fields,
  });
  return id;
}

/**
 * Updates lottery fields directly through the Firestore rules.
 * @param {Object} user Auth emulator user.
 * @param {string} path Firestore document path.
 * @param {Object} data Fields to update.
 * @return {Promise<Response>} Firestore REST response.
 */
function patch(user, path, data) {
  const query = new URLSearchParams();
  for (const key of Object.keys(data)) {
    query.append("updateMask.fieldPaths", key);
  }
  query.append("currentDocument.exists", "true");
  const fields = Object.fromEntries(
      Object.entries(data).map(([key, value]) => [
        key,
        Number.isInteger(value) ?
          {integerValue: String(value)} :
          {stringValue: value},
      ]),
  );
  return fetch(`${firestore}/${path}?${query}`, {
    method: "PATCH",
    headers: {
      "Authorization": `Bearer ${user.idToken}`,
      "Content-Type": "application/json",
    },
    body: JSON.stringify({fields}),
  });
}

/**
 * Wraps saveLotterySettings in this process, so two calls really overlap.
 * The emulator runs HTTP calls one at a time (maxInstances is 1).
 * @return {Object} Wrapped function and its cleanup.
 */
function inProcessSave() {
  const fft = require("firebase-functions-test")({projectId});
  const handlers = require("../sharedLotteries")(db);
  const wrapped = fft.wrap(handlers.saveLotterySettings);
  const save = (data) => wrapped({data, auth: {uid: users.owner.localId}});
  return {save, cleanup: () => fft.cleanup()};
}

test("saves a single-day booking period", async () => {
  const site = await campsite();
  const values = settings();
  const response = await create([site], values);
  assert.ok(response.result, JSON.stringify(response));
  const saved = await db.doc(`lottery/${response.result.lotteryId}`).get();
  assert.equal(saved.get("bookingStart"), values.bookingStart);
  assert.equal(saved.get("bookingEnd"), values.bookingEnd);
});

test("rejects invalid booking periods", async () => {
  const site = await campsite();
  const values = settings();
  const empty = await create([site], {bookingEnd: values.bookingStart});
  assert.equal(empty.error.status, "INVALID_ARGUMENT");
  const atRegistrationEnd = await create([site], {
    bookingStart: values.registrationEnd,
  });
  assert.equal(atRegistrationEnd.error.status, "INVALID_ARGUMENT");
});

test("rejects overlapping and touching periods on a campsite", async () => {
  const site = await campsite();
  const first = settings();
  assert.ok((await create([site], first)).result);
  const overlap = await create([site], {
    bookingStart: first.bookingStart + hour,
    bookingEnd: first.bookingEnd + day,
  });
  assert.ok(overlap.error, "overlapping period accepted");
  const touching = await create([site], {
    bookingStart: first.bookingEnd,
    bookingEnd: first.bookingEnd + day,
  });
  assert.ok(touching.error, "touching period accepted");
  assert.ok((await create([await campsite()], first)).result);
});

test("a secondary site in a shared lottery blocks an overlap", async () => {
  const first = await campsite();
  const second = await campsite();
  const values = settings();
  assert.ok((await create([first, second], values)).result);
  const onSecondary = await create([second], values);
  assert.ok(onSecondary.error, "overlap on the secondary site accepted");
});

test("an older lottery with only campsiteId blocks an overlap", async () => {
  const site = await campsite();
  const values = settings();
  await seed({campsiteId: site, ...values});
  assert.ok((await create([site], values)).error);
});

// AI Citation [AI-16-Bhav]. Verifies a saved receipt at an invited campsite.
// See Bhav's entry in the team AI Documentation.
test("a winner can book a campsite accepted by its owner", async () => {
  const {owner, outsider: coOwner, winner} = users;
  const primary = await campsite(owner);
  const invited = await campsite(coOwner);
  const invitedRef = db.doc(`campsite/${invited}`);
  const rulesText = "Keep the trail clear.";
  await invitedRef.update({pricePerNight: 51.25, rules: rulesText});
  const bookingStart = nextUtcMidnight() + 3 * day;
  const created = await create([primary], {
    bookingStart, bookingEnd: bookingStart + 3 * day,
    invitedCampsiteIds: [invited],
  });
  assert.ok(created.result, JSON.stringify(created));
  const {lotteryId} = created.result;
  const listInvitations = (user) =>
    call("listSharedLotteryInvitations", user, {});
  const invitations = await listInvitations(coOwner);
  const pending = invitations.result?.find(
      (item) => item.campsiteId === invited,
  );
  assert.ok(pending, JSON.stringify(invitations));
  assert.equal(pending.status, "PENDING");
  assert.deepEqual((await listInvitations(owner)).result, []);
  const accept = (user) => call("respondToSharedLotteryInvitation", user, {
    invitationId: pending.invitationId, accept: true,
  });
  assert.equal((await accept(owner)).error?.status, "PERMISSION_DENIED");
  assert.deepEqual((await accept(coOwner)).result, {status: "ACCEPTED"});
  const lottery = db.doc(`lottery/${lotteryId}`);
  const shared = await lottery.get();
  assert.deepEqual(shared.get("campsiteIds"), [primary, invited]);
  await db.batch()
      .update(lottery, {drawCompleted: true, drawStatus: "COMPLETED"})
      .set(db.doc(`lotteryDrawResults/${lotteryId}`), {
        winnerIds: [winner.accountId],
      })
      .set(db.doc(`waitingList/${lotteryId}_${winner.accountId}`), {
        lotteryId, accountId: winner.accountId, drawStatus: "WINNER",
      })
      .commit();
  const selection = {lotteryId, campsiteId: invited};
  // A retained winning entry and result cannot reopen a cancelled lottery.
  await lottery.update({drawStatus: "CANCELLED"});
  const blocked = await call("listLotteryBookingAvailability", winner,
      selection);
  assert.equal(blocked.error.status, "PERMISSION_DENIED");
  const refused = await call("confirmLotteryBooking", winner, {
    ...selection, start: bookingStart, end: bookingStart + day,
    numberOfGuests: 2, bookingTimeZone: "UTC",
    rulesAccepted: true, rulesVersion: "",
  });
  assert.equal(refused.error.status, "PERMISSION_DENIED");
  await lottery.update({drawStatus: "COMPLETED"});
  const availability = await call("listLotteryBookingAvailability", winner,
      selection);
  assert.equal(availability.result?.rules.text, rulesText);
  const booking = await call("confirmLotteryBooking", winner, {
    ...selection, start: bookingStart, end: bookingStart + day,
    numberOfGuests: 2, bookingTimeZone: "UTC",
    rulesAccepted: true, rulesVersion: availability.result.rules.version,
  });
  assert.ok(booking.result, JSON.stringify(booking));
  const savedRef = db.doc(`reservation/${booking.result.reservationId}`);
  const saved = await savedRef.get();
  assert.equal(saved.get("campsiteId"), invited);
  assert.equal(saved.get("numberOfGuests"), 2);
  assert.equal(saved.get("bookedNightlyPrice"), 51.25);
  assert.equal(saved.get("totalPriceCents"), 5125);
  assert.equal(saved.get("bookingTimeZone"), "UTC");
  assert.equal(saved.get("rulesAcknowledgment.rulesText"), rulesText);
});

test("allows only one of two overlapping creates sent at once", async () => {
  const {save, cleanup} = inProcessSave();
  const site = await campsite();
  const creating = (overrides) => save({
    create: true,
    lotteryId: `lottery-${randomUUID()}`,
    campsiteIds: [site],
    ...settings(overrides),
  });
  const results = await Promise.allSettled([
    creating({}),
    creating({bookingStart: settings().bookingStart + hour}),
  ]);
  cleanup();
  assert.equal(
      results.filter((result) => result.status === "fulfilled").length,
      1,
      JSON.stringify(results.map((result) => result.status)),
  );
});

test("allows only one of a create and an edit into one period", async () => {
  const {save, cleanup} = inProcessSave();
  const site = await campsite();
  const values = settings();
  const existing = await seed({
    campsiteId: site,
    campsiteIds: [site],
    ...values,
    bookingStart: values.bookingStart + 10 * day,
    bookingEnd: values.bookingEnd + 10 * day,
  });
  const results = await Promise.allSettled([
    save({
      create: true,
      lotteryId: `lottery-${randomUUID()}`,
      campsiteIds: [site],
      ...values,
    }),
    save({lotteryId: existing, ...values}),
  ]);
  cleanup();
  assert.equal(
      results.filter((result) => result.status === "fulfilled").length,
      1,
      JSON.stringify(results.map((result) => result.status)),
  );
});

test("requires a signed-in owner of every campsite", async () => {
  const site = await campsite();
  assert.equal((await create([site], {}, null)).error.status,
      "UNAUTHENTICATED");
  assert.equal((await create([site], {}, users.outsider)).error.status,
      "PERMISSION_DENIED");
});

test("locks dates by server time after registration starts", async () => {
  const site = await campsite();
  const started = settings({registrationStart: Date.now() - hour});
  const lotteryId = await seed({
    campsiteId: site,
    campsiteIds: [site],
    ...started,
  });
  const moved = await update(lotteryId, {
    ...started,
    bookingStart: started.bookingStart + day,
    bookingEnd: started.bookingEnd + day,
  });
  assert.equal(moved.error.status, "FAILED_PRECONDITION");
  const renamed = await update(lotteryId, {...started, lotteryName: "Renamed"});
  assert.ok(renamed.result, JSON.stringify(renamed));
});

// AI Citation [AI-17-Bhav] (Bhav Saluja).
// Verifies the booking and owner read path.
// See the team AI Documentation.
test("winner booking requires current rules and valid dates", async () => {
  const site = await campsite();
  const bookingStart = nextUtcMidnight() + day;
  const values = settings({
    registrationStart: Date.now() - 2 * hour,
    registrationEnd: Date.now() - hour,
    bookingStart,
    bookingEnd: bookingStart + 3 * day,
  });
  const lotteryId = await seed({
    campsiteId: site,
    campsiteIds: [site],
    ...values,
    drawCompleted: true,
    drawStatus: "COMPLETED",
  });
  const winner = users.winner;
  await db.doc(`waitingList/${lotteryId}_${winner.accountId}`).set({
    lotteryId,
    accountId: winner.accountId,
    drawStatus: "WINNER",
  });
  await db.doc(`lotteryDrawResults/${lotteryId}`).set({
    lotteryId,
    winnerIds: [winner.accountId],
    declinedIds: [],
  });
  const offer = {lotteryId, campsiteId: site};
  const getRules = async () => {
    const response = await call(
        "listLotteryBookingAvailability", winner, offer,
    );
    return response.result.rules;
  };
  const original = await getRules();
  assert.equal(original.text, "");
  const owner = users.owner;
  const outsider = users.outsider;
  assert.equal((await patch(outsider, `campsite/${site}`, {
    rules: "Unauthorized edit",
  })).status, 403);
  const rulesText = "Quiet hours start at 10 pm.";
  assert.ok((await patch(owner, `campsite/${site}`, {rules: rulesText})).ok);
  const rules = await getRules();
  assert.equal(rules.text, rulesText);
  assert.notEqual(rules.version, original.version);
  const reserve = (start, end, acknowledgment = {}) =>
    call("confirmLotteryBooking", winner, {
      ...offer, start, end, numberOfGuests: 1,
      bookingTimeZone: "UTC", ...acknowledgment,
    });
  const acknowledgment = {rulesAccepted: true, rulesVersion: rules.version};
  const before = await reserve(values.bookingStart - day,
      values.bookingStart + day, acknowledgment);
  assert.ok(before.error, "reservation starting before the period accepted");
  const after = await reserve(values.bookingEnd - day,
      values.bookingEnd + day, acknowledgment);
  assert.ok(after.error, "reservation ending after the period accepted");
  const start = values.bookingStart;
  const end = values.bookingEnd;
  const missing = await reserve(start, end);
  assert.equal(missing.error.status, "FAILED_PRECONDITION");
  const stale = await reserve(start, end, {
    ...acknowledgment, rulesVersion: original.version,
  });
  assert.equal(stale.error.details, "rules-changed");
  assert.ok((await db.collection("reservation")
      .where("campsiteId", "==", site).get()).empty);
  const directUrl = `${firestore}/reservation/direct-${randomUUID()}`;
  const direct = await fetch(directUrl, {
    method: "PATCH",
    headers: {
      "Authorization": `Bearer ${winner.idToken}`,
      "Content-Type": "application/json",
    },
    body: JSON.stringify({fields: {
      campsiteId: {stringValue: site},
      accountId: {stringValue: winner.accountId},
      bookedPeriodStart: {timestampValue: new Date(start).toISOString()},
      bookedPeriodEnd: {timestampValue: new Date(end).toISOString()},
      cancelled: {booleanValue: false},
      status: {stringValue: "confirmed"},
    }}),
  });
  assert.equal(direct.status, 403);

  const inside = await reserve(start, end, acknowledgment);
  assert.ok(inside.result, JSON.stringify(inside));
  const {reservationId} = inside.result;
  const reservation = db.doc(`reservation/${reservationId}`);
  const saved = (await reservation.get()).get("rulesAcknowledgment");
  assert.equal(saved.reservationId, reservationId);
  assert.equal(saved.entrantId, winner.accountId);
  assert.equal(saved.rulesVersion, rules.version);
  assert.equal(saved.rulesText, rulesText);
  assert.ok(saved.acknowledgedAt.toMillis() > 0);
  assert.equal((await patch(winner, reservation.path, {
    rulesAcknowledgment: "tampered",
  })).status, 403);
  await db.doc(`reservation/legacy-${site}`).set({
    accountId: winner.accountId, campsiteId: site, cancelled: false,
    bookedPeriodStart: new Date(start - day), bookedPeriodEnd: new Date(start),
  });
  const ownerList = await call("listOwnerReservations", owner, offer);
  const rows = ownerList.result.reservations;
  assert.equal(rows.find((row) => row.id === reservationId).rulesAcknowledged,
      true);
  const legacy = rows.find((row) => row.id === `legacy-${site}`);
  assert.equal(legacy.rulesAcknowledged, false);
  const outsiderList = await call("listOwnerReservations", outsider, offer);
  assert.equal(outsiderList.error.status, "PERMISSION_DENIED");
});

// AI Citation [AI-16-Bhav]
// OpenAI, Codex, US 01.05.01, 2026-11-28. Tests saved receipts and opt-out.
// See Bhav's entry in the team AI Documentation.
test("confirms every booking and only notifies opted-in winners", async () => {
  const site = await campsite();
  await db.doc(`campsite/${site}`).update({
    name: "Whispering Pines", maxOccupancy: 4, pricePerNight: 65.25,
    rules: "Quiet hours start at 10 pm.",
  });
  const {winner, outsider} = users;
  const optedOut = db.doc(`accounts/${outsider.accountId}`);
  await optedOut.update({notificationsEnabled: false});
  const now = Date.now();
  const firstDay = nextUtcMidnight();
  const lotteryId = await seed({
    campsiteId: site, campsiteIds: [site], drawCompleted: true,
    drawStatus: "COMPLETED", registrationStart: now - 2 * day,
    registrationEnd: now - day, bookingStart: firstDay + day,
    bookingEnd: firstDay + 8 * day,
  });
  await db.doc(`lotteryDrawResults/${lotteryId}`).set({
    winnerIds: [winner.accountId, outsider.accountId], declinedIds: [],
  });
  for (const entrant of [winner, outsider]) {
    await db.doc(`waitingList/${lotteryId}_${entrant.accountId}`).set({
      lotteryId, accountId: entrant.accountId, drawStatus: "WINNER",
    });
  }
  const availability = (entrant) =>
    call("listLotteryBookingAvailability", entrant, {
      lotteryId, campsiteId: site,
    });
  const {rules} = (await availability(winner)).result;
  const stay = {
    lotteryId, campsiteId: site, start: firstDay + 2 * day,
    end: firstDay + 4 * day, numberOfGuests: 3, bookingTimeZone: "UTC",
    rulesAccepted: true, rulesVersion: rules.version,
  };
  const reserve = (entrant, data = stay) =>
    call("confirmLotteryBooking", entrant, data);
  const inbox = (entrant, notificationId) =>
    call("listReceivedLotteryNotifications", entrant, {
      accountId: entrant.accountId, notificationId,
    });
  const expectedMessage = "Your reservation at Whispering Pines is confirmed.";
  try {
    const oldBooking = {lotteryId, campsiteId: site,
      start: stay.start, end: stay.end};
    for (const payload of [
      oldBooking,
      {...oldBooking, rulesAccepted: true, rulesVersion: rules.version},
      {...oldBooking, rulesAccepted: true, rulesVersion: rules.version,
        numberOfGuests: 3},
      {...stay, numberOfGuests: undefined},
    ]) {
      const legacy = await call("confirmLotteryBooking", winner, payload);
      assert.deepEqual(legacy.error, {
        status: "FAILED_PRECONDITION",
        message: "Update the Zephyr app to confirm this reservation.",
      });
    }
    const invalidGuests = await reserve(winner, {...stay, numberOfGuests: 0});
    assert.deepEqual(invalidGuests.error, {
      status: "INVALID_ARGUMENT",
      message: "Enter a valid number of guests.",
    });
    assert.ok((await db.collection("reservation")
        .where("lotteryId", "==", lotteryId).get()).empty);
    assert.equal((await db.doc(`lottery/${lotteryId}`).get())
        .get("availabilityUpdatedAt"), undefined);

    const tooMany = await reserve(winner, {...stay, numberOfGuests: 5});
    assert.equal(tooMany.error.status, "INVALID_ARGUMENT");
    const available = await reserve(winner, {...stay, checkOnly: true});
    assert.deepEqual(available.result, {available: true});
    assert.ok((await inbox(winner)).result.every((notice) =>
      notice.message !== expectedMessage));

    const confirmed = await reserve(winner);
    assert.match(confirmed.result?.reservationId || "", /^[a-f0-9]{64}$/);
    assert.deepEqual(confirmed.result, {
      reservationId: confirmed.result?.reservationId,
      campsiteName: "Whispering Pines", start: stay.start, end: stay.end,
      numberOfGuests: 3, totalPriceCents: 13050, bookedNightlyPrice: 65.25,
      bookingTimeZone: "UTC", cancelled: false,
    });
    const savedPath = `reservation/${confirmed.result.reservationId}`;
    const saved = await db.doc(savedPath).get();
    assert.equal(saved.get("numberOfGuests"), 3);
    assert.equal(saved.get("totalPriceCents"), 13050);
    const acknowledgment = saved.get("rulesAcknowledgment");
    assert.equal(acknowledgment.entrantId, winner.accountId);
    assert.equal(acknowledgment.reservationId, saved.id);
    assert.equal(acknowledgment.rulesVersion, rules.version);
    assert.equal(acknowledgment.rulesText, rules.text);
    assert.ok(acknowledgment.acknowledgedAt.toMillis() > 0);
    await db.doc(`campsite/${site}`).update({
      pricePerNight: 70, name: "New name", rules: "Quiet hours start at 9 pm.",
    });
    assert.deepEqual((await reserve(winner)).result, confirmed.result);
    const notices = (await inbox(winner)).result.filter((notice) =>
      notice.message === expectedMessage);
    assert.equal(notices.length, 1);
    assert.deepEqual(notices[0].confirmation, confirmed.result);
    assert.equal(notices[0].lotteryName, "Reservation confirmed");

    await saved.ref.update({cancelled: true, status: "cancelled"});
    const cancelledNotice = (await inbox(winner, notices[0].id)).result;
    assert.equal(cancelledNotice.length, 1);
    assert.deepEqual(cancelledNotice[0].confirmation, {
      ...confirmed.result, cancelled: true,
    });

    const updated = (await availability(outsider)).result.rules;
    const second = await reserve(outsider, {
      ...stay, start: firstDay + 5 * day, end: firstDay + 6 * day,
      numberOfGuests: 2,
      rulesVersion: updated.version,
    });
    assert.equal(second.result.numberOfGuests, 2);
    assert.equal(second.result.totalPriceCents, 7000);
    assert.deepEqual((await inbox(outsider)).result, []);
    await optedOut.update({notificationsEnabled: true});
    assert.deepEqual((await inbox(outsider)).result, []);
    assert.deepEqual((await inbox(outsider, notices[0].id)).result, []);
  } finally {
    await optedOut.update({notificationsEnabled: true});
  }
});

// AI Citation [AI-16-Bhav].
// Exercises invalid price and date inputs on Firebase.
// See Bhav's entry in the team AI Documentation.
test("rejects invalid prices and dates before committing a new reservation",
    async () => {
      const site = await campsite();
      const siteRef = db.doc(`campsite/${site}`);
      const winner = users.winner;
      const start = nextUtcMidnight() + day;
      const end = start + day;
      const lotteryId = await seed({
        campsiteId: site, drawCompleted: true, drawStatus: "COMPLETED",
        registrationStart: start - 6 * day, registrationEnd: start - 3 * day,
        bookingStart: start - day, bookingEnd: end + day,
      });
      await Promise.all([
        db.doc(`waitingList/${lotteryId}_${winner.accountId}`).set({
          lotteryId, accountId: winner.accountId, drawStatus: "WINNER",
        }),
        db.doc(`lotteryDrawResults/${lotteryId}`).set({
          winnerIds: [winner.accountId], declinedIds: [],
        }),
      ]);
      const offer = {lotteryId, campsiteId: site};
      const {result} = await call("listLotteryBookingAvailability", winner,
          offer);
      const stay = {...offer, start, end, bookingTimeZone: "UTC",
        rulesAccepted: true, rulesVersion: result.rules.version,
        numberOfGuests: 1};
      const reserve = (overrides) =>
        call("confirmLotteryBooking", winner, {...stay, ...overrides});

      for (const change of [{start: start + 1}, {end: end + hour},
        {bookingTimeZone: "America/Edmonton"}, {bookingTimeZone: null},
        {bookingTimeZone: "Invalid/Zone"}]) {
        assert.equal((await reserve(change)).error?.status, "INVALID_ARGUMENT");
      }
      for (const pricePerNight of [
        FieldValue.delete(), null, -1, "65.25", NaN, Infinity,
        Number.MAX_SAFE_INTEGER,
      ]) {
        await siteRef.update({pricePerNight});
        assert.equal((await reserve()).error?.status, "FAILED_PRECONDITION");
      }
      const bookings = db.collection("reservation")
          .where("lotteryId", "==", lotteryId);
      assert.equal((await bookings.get()).size, 0);
      assert.equal((await db.doc(`lottery/${lotteryId}`).get())
          .get("availabilityUpdatedAt"), undefined);

      await siteRef.update({pricePerNight: 0});
      const saved = (await reserve()).result;
      assert.equal(saved.totalPriceCents, 0);
      assert.deepEqual((await reserve()).result, saved);
      assert.equal((await bookings.get()).size, 1);
    });

// AI Citation [AI-17-Bhav] (Bhav Saluja).
// Verifies the profile deletion follow-up.
// See the team AI Documentation.
test("owner sees rules acknowledgment after entrant profile deletion",
    async () => {
      const site = await campsite();
      const entrant = users.formerEntrant;
      const confirmed = db.doc(`reservation/acknowledged-${site}`);
      const legacy = db.doc(`reservation/legacy-${site}`);
      const mislinked = db.doc(`reservation/mislinked-${site}`);
      const pastStay = {
        accountId: entrant.accountId,
        campsiteId: site,
        bookedPeriodStart: new Date(Date.now() - 3 * day),
        bookedPeriodEnd: new Date(Date.now() - 2 * day),
        status: "confirmed",
        cancelled: false,
      };
      const acknowledgment = {
        entrantId: entrant.accountId,
        reservationId: confirmed.id,
        acknowledgedAt: new Date(Date.now() - 4 * day),
        rulesVersion: "recorded-policy-version",
        rulesText: "Quiet hours start at 10 pm.",
      };
      await Promise.all([
        confirmed.set({...pastStay, rulesAcknowledgment: acknowledgment}),
        legacy.set(pastStay),
        mislinked.set({...pastStay, rulesAcknowledgment: acknowledgment}),
      ]);
      const deletion = await call("deleteProfile", entrant, {
        accountId: entrant.accountId,
      });
      assert.deepEqual(deletion.result, {}, JSON.stringify(deletion));
      const [profile, saved, older] = await db.getAll(
          db.doc(`accounts/${entrant.accountId}`), confirmed, legacy,
      );
      assert.equal(profile.exists, false);
      assert.equal(saved.get("accountId"), undefined);
      assert.equal(older.get("accountId"), undefined);
      assert.equal(saved.get("cancelled"), false);
      assert.equal(saved.get("status"), "confirmed");
      assert.equal(saved.get("rulesAcknowledgment.entrantId"),
          entrant.accountId);

      const ownerList = await call("listOwnerReservations", users.owner, {
        campsiteId: site,
      });
      assert.ok(ownerList.result, JSON.stringify(ownerList));
      const rows = new Map(ownerList.result.reservations.map(
          (booking) => [booking.id, booking],
      ));
      assert.equal(rows.get(confirmed.id).entrantAccountId, "");
      assert.equal(rows.get(confirmed.id).entrantName, "");
      assert.equal(rows.get(confirmed.id).rulesAcknowledged, true);
      assert.equal(rows.get(legacy.id).rulesAcknowledged, false);
      assert.equal(rows.get(mislinked.id).rulesAcknowledged, false);
    });

test("rules deny direct lottery creates and settings changes", async () => {
  const site = await campsite();
  const owner = users.owner;
  const created = await fetch(`${firestore}/lottery/direct-${randomUUID()}`, {
    method: "PATCH",
    headers: {
      "Authorization": `Bearer ${owner.idToken}`,
      "Content-Type": "application/json",
    },
    body: JSON.stringify({fields: {campsiteId: {stringValue: site}}}),
  });
  assert.equal(created.status, 403);

  const values = settings({registrationStart: Date.now() - hour});
  const lotteryId = await seed({
    campsiteId: site,
    campsiteIds: [site],
    ...values,
  });
  const path = `lottery/${lotteryId}`;
  assert.equal((await patch(owner, path, {
    bookingStart: values.bookingStart + day,
  })).status, 403);
  assert.equal((await patch(owner, path, {
    registrationEnd: values.bookingEnd + day,
  })).status, 403);
  assert.equal((await patch(owner, path, {
    numberOfWinners: values.numberOfWinners + 1,
  })).status, 403);
  assert.equal((await patch(owner, path, {
    waitlistCapacity: 50,
  })).status, 403);
  assert.equal((await patch(owner, path, {
    lotteryName: "Renamed directly",
  })).status, 403);

  const unopenedLottery = await seed({campsiteId: site, campsiteIds: [site]});
  assert.equal((await patch(owner, `lottery/${unopenedLottery}`, {
    numberOfWinners: 2,
    waitlistCapacity: 50,
  })).status, 403);
});
