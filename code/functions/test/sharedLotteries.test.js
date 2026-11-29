// Hiral - [AI-08] OpenAI ChatGPT Implement US-02.04.02
// Hiral - [AI-09] OpenAI ChatGPT Implement lottery list edits
// Hiral - [AI-013] OpenAI ChatGPT Implementing Entrant lottery list viewing,
// available dates, reserve notifications, and downloadable reservations CSV.
// Hiral - [AI-15] OpenAI ChatGPT Implement cross-owner shared campsite lottery
// Tests production callables with an in-memory transaction fixture.
const assert = require("node:assert/strict");
const {createHash} = require("node:crypto");
const {test} = require("node:test");
const {sharedLotteryHandlers} = require("../sharedLotteries");
const accountActions = require("../accountActions");

/** Test stand-in for an error returned by a Firebase callable. */
class TestHttpsError extends Error {
  /** Creates an error with a callable status code.
   * @param {string} code Callable status.
   * @param {string} message Error message.
   * @param {*} details Structured error details from the handler.
   */
  constructor(code, message, details) {
    super(message);
    this.code = code;
    this.details = details;
  }
}

const timestamp = (ms) => ({toMillis: () => ms});

/** Creates an isolated in-memory booking database.
 * @return {Object} Test records and production callable handlers.
 */
function fixture() {
  const rows = {
    "accounts/auth_owner": {},
    "campsite/1": {ownerID: "auth_owner", maxOccupancy: 4,
      bookingPeriodStart: timestamp(30), bookingPeriodEnd: timestamp(100)},
    "campsite/2": {ownerID: "auth_owner", maxOccupancy: 4,
      bookingPeriodStart: timestamp(30), bookingPeriodEnd: timestamp(100)},
    "campsite/3": {ownerID: "auth_other"},
    "campsite/4": {ownerID: "auth_owner", maxOccupancy: 4,
      bookingPeriodStart: timestamp(30), bookingPeriodEnd: timestamp(100)},
  };
  let pending = Promise.resolve();
  let nextDocumentId = 0;
  const snapshot = (path) => ({
    id: path.split("/")[1],
    ref: path,
    exists: path in rows,
    data: () => rows[path],
    get: (key) => rows[path]?.[key],
  });
  const db = {
    collection: (name) => ({
      doc: (id = "generated-" + ++nextDocumentId) => name + "/" + id,
      where: (key, op, value) => ({name, key, op, value}),
    }),
    runTransaction: (handler) => {
      const run = pending.then(async () => {
        const writes = [];
        const get = async (ref) => {
          assert.equal(writes.length, 0, "all reads must precede writes");
          if (typeof ref === "string") return snapshot(ref);
          const {name, key, op, value} = ref;
          const docs = Object.entries(rows)
              .filter(([path, data]) => path.startsWith(name + "/") &&
                (op === "==" ? data[key] === value : data[key] >= value))
              .map(([path]) => snapshot(path));
          return {docs, empty: docs.length === 0};
        };
        const response = await handler({
          get,
          getAll: (...refs) => Promise.all(refs.map(get)),
          create: (ref, data) => {
            assert.equal(ref in rows, false);
            writes.push(() => {
              rows[ref] = data;
            });
          },
          update: (ref, data) =>
            writes.push(() => Object.assign(rows[ref], data)),
          set: (ref, data) => writes.push(() => {
            rows[ref] = data;
          }),
        });
        writes.forEach((write) => write());
        return response;
      });
      pending = run.catch(() => {});
      return run;
    },
  };
  let currentTime = 1;
  const handlers = sharedLotteryHandlers(db, {
    now: () => currentTime,
    HttpsError: TestHttpsError,
    Timestamp: {fromMillis: timestamp},
    FieldValue: {serverTimestamp: () => 1},
  });
  return {db, rows, ...handlers, setTime: (time) => currentTime = time};
}

const request = (uid, data) => ({auth: {uid}, data});
const settings = {
  lotteryId: "shared",
  create: true,
  lotteryName: "Shared lottery",
  campsiteIds: ["1", "2"],
  registrationStart: 10,
  registrationEnd: 20,
  bookingStart: 30,
  bookingEnd: 60,
  numberOfWinners: 2,
};
const blankRulesVersion = (siteId) => createHash("sha256")
    .update(JSON.stringify([siteId, ""])).digest("hex");
const stay = {
  lotteryId: "shared", campsiteId: "2", start: 30, end: 45, numberOfGuests: 1,
  rulesAccepted: true, rulesVersion: blankRulesVersion("2"),
};

/** Seeds a completed draw with winners and a backup.
 * @param {Object} f Booking fixture.
 */
async function draw(f) {
  await f.saveLotterySettings(request("owner", settings));
  f.rows["lottery/shared"].drawCompleted = true;
  f.rows["lotteryDrawResults/shared"] = {
    winnerIds: ["auth_a", "auth_b", "auth_c"],
  };
  for (const uid of ["a", "b", "c", "backup"]) {
    f.rows["accounts/auth_" + uid] = {};
    f.rows["waitingList/shared_auth_" + uid] = {
      accountId: "auth_" + uid,
      lotteryId: "shared",
      drawStatus: uid === "backup" ? "BACKUP" : "WINNER",
    };
  }
}

test("shared lottery requires ownership of all linked campsites", async () => {
  const f = fixture();
  await assert.rejects(f.saveLotterySettings(request("owner", {
    ...settings, campsiteIds: ["1", "3"],
  })), {code: "permission-denied"});
  assert.equal(f.rows["lottery/shared"], undefined);
  await f.saveLotterySettings(request("owner", settings));
  await f.saveLotterySettings(request("owner", settings));
  assert.deepEqual(f.rows["lottery/shared"].campsiteIds, ["1", "2"]);
  assert.equal(f.rows["lottery/shared"].campsiteId, "1");
  assert.ok(f.rows["lotteryBookingLocks/1"]);
  assert.ok(f.rows["lotteryBookingLocks/2"]);
});

test("a secondary campsite must cover the lottery booking range", async () => {
  const f = fixture();
  f.rows["campsite/2"].bookingPeriodEnd = timestamp(59);
  await assert.rejects(f.saveLotterySettings(request("owner", settings)),
      {code: "failed-precondition"});
  f.rows["campsite/2"].bookingPeriodEnd = timestamp(60);
  await f.saveLotterySettings(request("owner", settings));
  await assert.rejects(f.saveLotterySettings(request("owner", {
    ...settings, create: false, bookingEnd: 61,
  })), {code: "failed-precondition"});
  assert.equal(f.rows["lottery/shared"].bookingEnd, 60);
});

test("create and edit check for overlaps on linked campsites", async () => {
  const f = fixture();
  f.rows["lottery/legacy"] = {
    campsiteId: "2", bookingStart: 70, bookingEnd: 80,
  };
  await f.saveLotterySettings(request("owner", settings));
  await assert.rejects(f.saveLotterySettings(request("owner", {
    ...settings, create: false, bookingEnd: 70,
  })), {code: "already-exists"});
  await assert.rejects(f.saveLotterySettings(request("owner", {
    ...settings, lotteryId: "new", campsiteIds: ["2"], bookingEnd: 75,
  })), {code: "already-exists"});
  await f.saveLotterySettings(request("owner", {
    ...settings, lotteryId: "unrelated", campsiteIds: ["4"],
  }));
  assert.equal(f.rows["lottery/shared"].bookingEnd, 60);
});

test("campsite edits are checked and lock at registration", async () => {
  const f = fixture();
  await f.saveLotterySettings(request("owner", settings));
  f.rows["lottery/conflict"] = {
    campsiteId: "4", bookingStart: 45, bookingEnd: 65,
  };
  const edit = {...settings, create: false};
  await assert.rejects(f.saveLotterySettings(request("owner", {
    ...edit, campsiteIds: ["1", "4"],
  })), {code: "already-exists"});
  delete f.rows["lottery/conflict"];
  await f.saveLotterySettings(request("owner", {
    ...edit, campsiteIds: ["2", "4"],
  }));
  assert.deepEqual(f.rows["lottery/shared"].campsiteIds, ["2", "4"]);
  assert.equal(f.rows["lottery/shared"].campsiteId, "2");

  f.rows["lottery/shared"].registrationStart = 1;
  await assert.rejects(f.saveLotterySettings(request("owner", {
    ...edit, registrationStart: 1,
  })), {code: "failed-precondition"});
  await f.saveLotterySettings(request("owner", {
    ...edit, registrationStart: 1, campsiteIds: ["2", "4"],
    lotteryName: "Renamed",
  }));
  assert.equal(f.rows["lottery/shared"].lotteryName, "Renamed");
});

test("availability requires a winner, linked site, and dates", async () => {
  const f = fixture();
  await draw(f);
  await assert.rejects(
      f.confirmLotteryBooking(
          request("backup", stay),
      ),
      {code: "permission-denied"});
  await assert.rejects(
      f.confirmLotteryBooking(
          request("a", {...stay, campsiteId: "4"}),
      ),
      {code: "invalid-argument"});
  await assert.rejects(
      f.confirmLotteryBooking(
          request("a", {...stay, end: 61}),
      ),
      {code: "invalid-argument"});
  const check = await f.confirmLotteryBooking(
      request("a", {...stay, checkOnly: true}),
  );
  assert.deepEqual(check, {available: true});
  const hasBooking = Object.keys(f.rows).some((key) =>
    key.startsWith("reservation/"));
  assert.equal(hasBooking, false);
});

test("availability returns only active booked ranges within the " +
    "owner-approved period", async () => {
  const f = fixture();
  await draw(f);
  f.rows["campsite/2"].bookingPeriodStart = timestamp(35);
  f.rows["campsite/2"].bookingPeriodEnd = timestamp(55);
  f.rows["reservation/active"] = {
    campsiteId: "2",
    bookedPeriodStart: timestamp(40),
    bookedPeriodEnd: timestamp(45),
    cancelled: false,
  };
  f.rows["reservation/cancelled"] = {
    campsiteId: "2",
    bookedPeriodStart: timestamp(46),
    bookedPeriodEnd: timestamp(50),
    cancelled: true,
  };
  f.rows["reservation/other-site"] = {
    campsiteId: "1",
    bookedPeriodStart: timestamp(35),
    bookedPeriodEnd: timestamp(55),
    cancelled: false,
  };

  const availability = await f.listLotteryBookingAvailability(
      request("a", {lotteryId: "shared", campsiteId: "2"}),
  );

  assert.deepEqual(availability, {
    bookingStart: 35,
    bookingEnd: 55,
    bookedPeriods: [{start: 40, end: 45}],
    rules: {text: "", version: blankRulesVersion("2")},
  });
  await assert.rejects(
      f.listLotteryBookingAvailability(
          request("backup", {lotteryId: "shared", campsiteId: "2"}),
      ),
      {code: "permission-denied"},
  );
});

test("one reservation per offer and no overlaps on the same site", async () => {
  const f = fixture();
  await draw(f);
  const {reservationId} = await f.confirmLotteryBooking(request("a", stay));
  const saved = f.rows["reservation/" + reservationId];
  assert.equal(saved.campsiteId, "2");
  assert.equal(saved.lotteryId, "shared");
  assert.equal(saved.status, "confirmed");
  assert.equal(saved.bookedPeriodStart.toMillis(), 30);
  assert.equal(f.rows["lottery/shared"].availabilityUpdatedAt, 1);
  assert.deepEqual(
      (await f.confirmLotteryBooking(request("a", stay))).reservationId,
      reservationId,
  );
  await assert.rejects(
      f.confirmLotteryBooking(
          request("a", {...stay, campsiteId: "1"}),
      ),
      {code: "already-exists"});
  await assert.rejects(
      f.confirmLotteryBooking(
          request("b", {...stay, start: 40}),
      ),
      {code: "already-exists"});
  await f.confirmLotteryBooking(request("b", {...stay, start: 45, end: 60}));
  await f.confirmLotteryBooking(request("c", {
    ...stay, campsiteId: "1", rulesVersion: blankRulesVersion("1"),
  }));
});

// AI Citation [AI-55] (Bhav Saluja). Exercises stale or missing acceptance.
// See the team AI Documentation Google Doc.
test("booking records its policy and keeps it across retries", async () => {
  const f = fixture();
  await draw(f);
  const site = f.rows["campsite/2"];
  site.rules = "No loud music.";
  site.rulesPolicies = ["", "Quiet after 10 pm.", "No loud music.", 42];
  const loadAvailability = () =>
    f.listLotteryBookingAvailability(request("a", stay));
  const original = (await loadAvailability()).rules;
  assert.equal(original.text, "No loud music.\nQuiet after 10 pm.");

  site.rules = "No generators.";
  const {rules} = await loadAvailability();
  const chosen = {...stay, rulesVersion: rules.version};
  await assert.rejects(
      f.confirmLotteryBooking(request("a", {
        ...chosen, rulesAccepted: false,
      })),
      {code: "failed-precondition"},
  );
  await assert.rejects(f.confirmLotteryBooking(request("a", {
    ...chosen, rulesVersion: original.version,
  })), {code: "failed-precondition", details: "rules-changed"});
  assert.equal(f.rows["lottery/shared"].availabilityUpdatedAt, undefined);
  assert.ok(!Object.keys(f.rows).some((key) => key.startsWith("reservation/")));

  const {reservationId} = await f.confirmLotteryBooking(request("a", chosen));
  const recorded = f.rows["reservation/" + reservationId].rulesAcknowledgment;
  assert.deepEqual(recorded, {
    entrantId: "auth_a", reservationId, acknowledgedAt: 1,
    rulesVersion: rules.version, rulesText: rules.text,
  });

  site.rules = "No campfires.";
  const retry = await f.confirmLotteryBooking(request("a", chosen));
  assert.equal(retry.reservationId, reservationId);
  assert.equal(f.rows["reservation/" + reservationId].rulesAcknowledgment,
      recorded);
});

test("confirmation rechecks availability and ignores cancels", async () => {
  const f = fixture();
  await draw(f);
  await f.confirmLotteryBooking(request("a", {...stay, checkOnly: true}));
  const {reservationId} = await f.confirmLotteryBooking(request("b", stay));
  await assert.rejects(
      f.confirmLotteryBooking(request("a", stay)),
      {code: "already-exists"},
  );
  f.rows["reservation/" + reservationId].cancelled = true;
  await f.confirmLotteryBooking(request("a", stay));
  await assert.rejects(
      f.confirmLotteryBooking(
          request("b", {...stay, campsiteId: "1"}),
      ),
      {code: "already-exists"});
});

test("booking enforces site availability and offer declines", async () => {
  const f = fixture();
  await draw(f);
  f.rows["campsite/2"].bookingPeriodStart = timestamp(35);
  f.rows["campsite/2"].bookingPeriodEnd = timestamp(50);
  await assert.rejects(
      f.confirmLotteryBooking(
          request("a", stay),
      ),
      {code: "failed-precondition"});
  const validStay = {...stay, start: 35, end: 50, checkOnly: true};
  await f.confirmLotteryBooking(request("a", validStay));
  f.rows["lotteryDrawResults/shared"].declinedIds = ["auth_a"];
  await assert.rejects(
      f.confirmLotteryBooking(
          request("a", {...validStay, checkOnly: false}),
      ),
      {code: "permission-denied"});
});

test("past legacy reservations leave new offers valid", async () => {
  const f = fixture();
  await draw(f);
  f.rows["reservation/old"] = {
    accountId: "auth_a",
    campsiteId: "1",
    bookedPeriodStart: timestamp(2),
    bookedPeriodEnd: timestamp(30),
    cancelled: false,
  };

  await f.confirmLotteryBooking(request("a", {
    ...stay, campsiteId: "1", rulesVersion: blankRulesVersion("1"),
  }));
});

test("linked legacy stays consume the offer when they overlap", async () => {
  const f = fixture();
  await draw(f);
  f.rows["reservation/legacy"] = {
    accountId: "auth_a",
    campsiteId: "2",
    bookedPeriodStart: timestamp(25),
    bookedPeriodEnd: timestamp(31),
    cancelled: false,
  };

  const primaryStay = {...stay, campsiteId: "1"};
  await assert.rejects(f.confirmLotteryBooking(request("a", primaryStay)),
      {
        code: "already-exists",
        message: "A reservation already exists for this offer.",
      });
});

test("a booking on a secondary campsite cannot be declined", async () => {
  const f = fixture();
  await draw(f);
  await f.confirmLotteryBooking(request("a", stay));

  const {declineLotteryOffer} = accountActions(f.db);
  await assert.rejects(
      declineLotteryOffer.run(request("a", {
        accountId: "auth_a",
        lotteryId: "shared",
      })),
      {
        code: "failed-precondition",
        message: "Cancel your existing reservation instead.",
      },
  );

  assert.equal(f.rows["waitingList/shared_auth_a"].drawStatus, "WINNER");
  assert.equal(f.rows["lotteryDrawResults/shared"].declinedIds, undefined);
});

test("create rejects overlap with a secondary campsite", async () => {
  const f = fixture();
  const {createLottery} = require("../lotteryActions")(f.db);
  const base = Date.now() + 100000;
  const dates = {
    ...settings, registrationStart: base + 10, registrationEnd: base + 20,
    bookingStart: base + 30, bookingEnd: base + 60,
  };
  f.rows["lottery/shared"] = {
    ...dates, campsiteId: "1", campsiteIds: ["1", "2"],
  };
  await assert.rejects(createLottery.run(request("owner", {
    ...dates, lotteryId: "legacy", campsiteId: "2",
  })), {code: "failed-precondition"});
  assert.equal(f.rows["lottery/legacy"], undefined);

  await createLottery.run(request("owner", {
    ...dates, lotteryId: "unrelated", campsiteId: "4",
  }));
  assert.ok(f.rows["lotteryBookingLocks/4"]);
});

test("edit checks a shared lottery's secondary campsite", async () => {
  const f = fixture();
  const {updateLottery} = require("../lotteryActions")(f.db);
  const base = Date.now() + 100000;
  const dates = {
    ...settings, registrationStart: base + 10, registrationEnd: base + 20,
    bookingStart: base + 30, bookingEnd: base + 60,
  };
  f.rows["lottery/shared"] = {
    ...dates, campsiteId: "1", campsiteIds: ["1", "2"],
  };
  f.rows["lottery/legacy"] = {
    campsiteId: "2", bookingStart: base + 70, bookingEnd: base + 80,
  };
  await assert.rejects(updateLottery.run(request("owner", {
    ...dates, bookingEnd: base + 70,
  })), {code: "failed-precondition"});
  assert.equal(f.rows["lottery/shared"].bookingEnd, base + 60);

  await updateLottery.run(request("owner", {...dates, bookingEnd: base + 69}));
  assert.ok(f.rows["lotteryBookingLocks/1"]);
  assert.ok(f.rows["lotteryBookingLocks/2"]);
  assert.deepEqual(f.rows["lottery/shared"].campsiteIds, ["1", "2"]);
});

test("both edit callables enforce the registration cutoff", async () => {
  const f = fixture();
  const {updateLottery} = require("../lotteryActions")(f.db);
  const base = Date.now();
  const current = {
    ...settings,
    campsiteId: "1",
    registrationStart: 1,
    registrationEnd: base + 10000,
    bookingStart: base + 20000,
    bookingEnd: base + 30000,
  };
  f.rows["lottery/shared"] = current;
  const change = {...current, create: false, registrationEnd: base + 15000};

  await assert.rejects(updateLottery.run(request("owner", change)),
      {code: "failed-precondition"});
  await assert.rejects(f.saveLotterySettings(request("owner", change)),
      {code: "failed-precondition"});
  assert.equal(f.rows["lottery/shared"].registrationEnd, base + 10000);
});

// Receipt data is saved with the confirmation and returned on a duplicate call.
test("confirmation snapshots party size and nightly price", async () => {
  const f = fixture();
  await draw(f);
  Object.assign(f.rows["campsite/2"], {maxOccupancy: 4, pricePerNight: 51.25});
  const booking = request("a", {...stay, numberOfGuests: 3, totalPaid: 1,
    bookedNightlyPrice: 1});
  const result = await f.confirmLotteryBooking(booking);
  const saved = f.rows["reservation/" + result.reservationId];
  assert.equal(saved.numberOfGuests, 3);
  assert.equal(saved.bookedNightlyPrice, 51.25);
  assert.equal(saved.totalPaid, undefined);
  f.rows["campsite/2"].pricePerNight = 92;
  assert.deepEqual(await f.confirmLotteryBooking(booking), result);
  assert.equal(result.numberOfGuests, 3);
  assert.equal(result.bookedNightlyPrice, 51.25);
});

test("invalid or oversized parties do not create reservations", async () => {
  const f = fixture();
  await draw(f);
  f.rows["campsite/2"].maxOccupancy = 4;
  for (const numberOfGuests of [undefined, 0, null, "2", 1.5, 5]) {
    await assert.rejects(f.confirmLotteryBooking(request("a", {
      ...stay, numberOfGuests,
    })), {code: "invalid-argument"});
  }
  assert.ok(!Object.keys(f.rows).some((key) => key.startsWith("reservation/")));
});

test("availability checks never save receipt fields", async () => {
  const f = fixture();
  await draw(f);
  f.rows["campsite/2"].maxOccupancy = 2;
  assert.deepEqual(await f.confirmLotteryBooking(request("a", {
    ...stay, numberOfGuests: 2, checkOnly: true,
  })), {available: true});
  assert.ok(!Object.keys(f.rows).some((key) => key.startsWith("reservation/")));
});

test("revocation prevents bookings and preserves history", async () => {
  const f = fixture();
  await draw(f);
  const {reservationId} = await f.confirmLotteryBooking(request("a", stay));
  const saved = f.rows["reservation/" + reservationId];
  f.rows["revokedCampsiteOwners/auth_owner"] = {revoked: true};
  const newStay = {...stay, campsiteId: "1"};
  await assert.rejects(
      f.listLotteryBookingAvailability(request("b", newStay)),
      {code: "failed-precondition"},
  );
  await assert.rejects(
      f.confirmLotteryBooking(request("b", {...newStay, checkOnly: true})),
      {code: "failed-precondition"},
  );
  await assert.rejects(
      f.confirmLotteryBooking(request("b", newStay)),
      {code: "failed-precondition"},
  );
  await assert.rejects(
      f.saveLotterySettings(request("owner", {...settings, create: false})),
      {code: "permission-denied"},
  );
  const retry = await f.confirmLotteryBooking(request("a", stay));
  assert.equal(retry.reservationId, reservationId);
  assert.deepEqual(f.rows["reservation/" + reservationId], saved);
  const reservations = Object.keys(f.rows).filter((key) =>
    key.startsWith("reservation/"),
  );
  assert.equal(reservations.length, 1);
});

test("revocation cancels active records and notifies entrants", async () => {
  const f = fixture();
  const now = Date.now();
  f.rows["accounts/auth_a"] = {};
  f.rows["accounts/auth_b"] = {notificationsEnabled: false};
  const lottery = {campsiteId: "1", bookingEnd: now + 60000,
    drawStatus: "COMPLETED", drawCompleted: true, entrantCount: 2};
  f.rows["lottery/active"] = lottery;
  const drawResult = {winnerIds: ["auth_a", "auth_b"]};
  f.rows["lotteryDrawResults/active"] = drawResult;
  const entry = {
    lotteryId: "active", accountId: "auth_a", drawStatus: "WINNER",
  };
  f.rows["waitingList/active_auth_a"] = entry;
  const booking = {campsiteId: "1", accountId: "auth_a",
    bookedPeriodEnd: timestamp(now + 60000), cancelled: false};
  f.rows["reservation/current"] = booking;
  f.rows["reservation/past"] = {
    ...booking, bookedPeriodEnd: timestamp(now - 1),
  };
  f.rows["reservation/optout"] = {...booking, accountId: "auth_b"};
  f.rows["reservation/other"] = {...booking, campsiteId: "3"};
  const {removeOwnerPrivileges} = accountActions(f.db);
  const revoke = {
    auth: {uid: "admin", token: {admin: true}},
    data: {ownerId: "auth_owner", reason: "Policy violation"},
  };
  await removeOwnerPrivileges.run(revoke);
  await removeOwnerPrivileges.run(revoke);
  assert.equal(f.rows["accounts/auth_owner"].ownerPrivilegesRevoked, true);
  assert.equal(booking.cancelled, true);
  assert.equal(booking.accountId, "auth_a");
  assert.equal(f.rows["reservation/optout"].cancelled, true);
  assert.equal(f.rows["reservation/past"].cancelled, false);
  assert.equal(f.rows["reservation/other"].cancelled, false);
  assert.equal(lottery.drawStatus, "CANCELLED");
  assert.equal(lottery.entrantCount, 2);
  assert.equal(f.rows["waitingList/active_auth_a"], entry);
  assert.deepEqual(drawResult.winnerIds, ["auth_a", "auth_b"]);
  const notices = Object.entries(f.rows).filter(([path]) =>
    path.startsWith("lotteryNotifications/"),
  ).map(([, notice]) => notice);
  assert.equal(notices.length, 2);
  for (const notice of notices) {
    assert.deepEqual(notice.deliveredRecipientIds, ["auth_a"]);
    assert.match(notice.message, /owner's profile has been shut down/);
    assert.match(notice.message, /has been cancelled/);
  }
  const lotteryNotice = notices.find((notice) => notice.lotteryId === "active");
  assert.match(lotteryNotice.message, /No draw will take place/);
});

// OpenAI Codex, US 02.04.08 invitation regression tests, 2026-11-29.
/** Creates a shared lottery with one invited campsite.
 * @param {Object} f Test fixture.
 * @return {Promise<string>} Saved invitation ID.
 */
async function createCrossOwnerLottery(f) {
  f.rows["accounts/auth_other"] = {};
  f.rows["campsite/3"].bookingPeriodStart = timestamp(30);
  f.rows["campsite/3"].bookingPeriodEnd = timestamp(100);
  await f.saveLotterySettings(request("owner", {
    ...settings, invitedCampsiteIds: ["3"],
  }));
  const [invitation] = await f.listSharedLotteryInvitations(request("other"));
  return invitation.invitationId;
}

test("only the invitee can see and accept a campsite", async () => {
  const f = fixture();
  const invitationId = await createCrossOwnerLottery(f);
  assert.deepEqual(f.rows["lottery/shared"].campsiteIds, ["1", "2"]);
  assert.deepEqual(await f.listSharedLotteryInvitations(request("owner")), []);
  await assert.rejects(f.respondToSharedLotteryInvitation(request("owner", {
    invitationId, accept: true,
  })), {code: "permission-denied"});
  for (let attempt = 0; attempt < 2; attempt++) {
    await f.respondToSharedLotteryInvitation(request("other", {
      invitationId, accept: true,
    }));
  }
  assert.deepEqual(f.rows["lottery/shared"].campsiteIds, ["1", "2", "3"]);
  assert.equal(f.rows["lottery/shared"].campsiteId, "1");
  assert.equal(f.rows["lottery/shared"].registrationEnd, 20);
  const [invitation] = await f.listSharedLotteryInvitations(request("other"));
  assert.equal(invitation.status, "ACCEPTED");
});

test("declining leaves the campsite out of the lottery", async () => {
  const f = fixture();
  const invitationId = await createCrossOwnerLottery(f);
  await f.respondToSharedLotteryInvitation(request("other", {
    invitationId, accept: false,
  }));
  const [invitation] = await f.listSharedLotteryInvitations(request("other"));
  assert.equal(invitation.status, "DECLINED");
  assert.deepEqual(f.rows["lottery/shared"].campsiteIds, ["1", "2"]);
  await assert.rejects(f.respondToSharedLotteryInvitation(request("other", {
    invitationId, accept: true,
  })), {code: "failed-precondition"});
});

test("publishing rejects campsites whose dates are unavailable", async () => {
  const f = fixture();
  f.rows["accounts/auth_other"] = {};
  await assert.rejects(f.saveLotterySettings(request("owner", {
    ...settings, invitedCampsiteIds: ["3"],
  })), {code: "failed-precondition"});
  assert.equal(f.rows["lottery/shared"], undefined);
  assert.deepEqual(await f.listSharedLotteryInvitations(request("other")), []);
});

test("acceptance rechecks overlapping lotteries and reservations", async () => {
  const f = fixture();
  const invitationId = await createCrossOwnerLottery(f);
  const accept = () => f.respondToSharedLotteryInvitation(request("other", {
    invitationId, accept: true,
  }));
  f.rows["lottery/conflict"] = {
    campsiteId: "3", bookingStart: 60, bookingEnd: 80,
  };
  await assert.rejects(accept(), {code: "already-exists"});
  delete f.rows["lottery/conflict"];
  f.rows["reservation/conflict"] = {
    campsiteId: "3", bookedPeriodStart: timestamp(35),
    bookedPeriodEnd: timestamp(36), cancelled: false,
  };
  await assert.rejects(accept(), {code: "failed-precondition"});
  f.rows["reservation/conflict"].cancelled = true;
  await accept();
  assert.deepEqual(f.rows["lottery/shared"].campsiteIds, ["1", "2", "3"]);
});

test("registration start expires invitations and locks dates", async () => {
  const f = fixture();
  const invitationId = await createCrossOwnerLottery(f);
  await assert.rejects(f.saveLotterySettings(request("owner", {
    ...settings, create: false, registrationEnd: 22,
  })), {code: "failed-precondition"});
  f.setTime(10);
  const [invitation] = await f.listSharedLotteryInvitations(request("other"));
  assert.equal(invitation.status, "EXPIRED");
  await assert.rejects(f.respondToSharedLotteryInvitation(request("other", {
    invitationId, accept: true,
  })), {code: "failed-precondition"});
  assert.deepEqual(f.rows["lottery/shared"].campsiteIds, ["1", "2"]);
});
