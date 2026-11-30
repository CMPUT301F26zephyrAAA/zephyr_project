// Hiral - [AI-08] OpenAI ChatGPT Implement US-02.04.02
// Hiral - [AI-09] OpenAI ChatGPT Implement lottery list edits
// Hiral - [AI-013] OpenAI ChatGPT. Entrant lottery list, available dates,
// reservation notifications, and downloadable reservation CSV.
// Hiral - [AI-15] OpenAI ChatGPT Implement cross-owner shared campsite lottery
// Hiral - [AI-14] OpenAI ChatGPT Implementing Notification Logs
// Tests production callables with an in-memory transaction fixture.
// Hiral - [AI-16] OpenAI ChatGPT Implement admin assigning roles functionality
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

const day = (dayOfMonth) => Date.UTC(2021, 0, dayOfMonth);
const timestamp = (ms) => ({toMillis: () => ms});

/** Creates an isolated in-memory booking database.
 * @return {Object} Test records and production callable handlers.
 */
function fixture() {
  const rows = {
    "accounts/auth_owner": {},
    "campsite/1": {ownerID: "auth_owner", pricePerNight: 65.25,
      bookingPeriodStart: timestamp(day(30)),
      bookingPeriodEnd: timestamp(day(100))},
    "campsite/2": {ownerID: "auth_owner", pricePerNight: 65.25,
      bookingPeriodStart: timestamp(day(30)),
      bookingPeriodEnd: timestamp(day(100))},
    "campsite/3": {ownerID: "auth_other"},
    "campsite/4": {ownerID: "auth_owner", pricePerNight: 65.25,
      bookingPeriodStart: timestamp(day(30)),
      bookingPeriodEnd: timestamp(day(100))},
  };
  let pending = Promise.resolve();
  let nextDocumentId = 0;
  let commitError;
  const snapshot = (path) => ({
    id: path.split("/")[1],
    ref: path,
    exists: path in rows,
    data: () => rows[path],
    get: (key) => rows[path]?.[key],
  });
  const db = {
    collection: (name) => ({
      doc: (id = "generated-" + ++nextDocumentId) => {
        const path = name + "/" + id;
        return name === "revokedAdmins" ? {get: async () => snapshot(path)} :
          path;
      },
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
        if (commitError) {
          const error = commitError;
          commitError = undefined;
          throw error;
        }
        writes.forEach((write) => write());
        return response;
      });
      pending = run.catch(() => {});
      return run;
    },
  };
  let currentTime = day(1);
  const handlers = sharedLotteryHandlers(db, {
    now: () => currentTime,
    HttpsError: TestHttpsError,
    Timestamp: {fromMillis: timestamp},
    FieldValue: {serverTimestamp: () => 1},
  });
  return {
    db, rows, ...handlers,
    setTime: (time) => {
      currentTime = time;
    },
    failNextCommit: (error) => {
      commitError = error;
    },
  };
}

const request = (uid, data) => ({auth: {uid}, data});
const settings = {
  lotteryId: "shared",
  create: true,
  lotteryName: "Shared lottery",
  campsiteIds: ["1", "2"],
  registrationStart: day(10),
  registrationEnd: day(20),
  bookingStart: day(30),
  bookingEnd: day(60),
  numberOfWinners: 2,
};
const blankRulesVersion = (siteId) => createHash("sha256")
    .update(JSON.stringify([siteId, ""])).digest("hex");
const stay = {
  lotteryId: "shared", campsiteId: "2", start: day(30), end: day(45),
  bookingTimeZone: "UTC", numberOfGuests: 1,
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
  f.rows["campsite/2"].bookingPeriodEnd = timestamp(day(59));
  await assert.rejects(f.saveLotterySettings(request("owner", settings)),
      {code: "failed-precondition"});
  f.rows["campsite/2"].bookingPeriodEnd = timestamp(day(60));
  await f.saveLotterySettings(request("owner", settings));
  await assert.rejects(f.saveLotterySettings(request("owner", {
    ...settings, create: false, bookingEnd: day(61),
  })), {code: "failed-precondition"});
  assert.equal(f.rows["lottery/shared"].bookingEnd, day(60));
});

test("create and edit check for overlaps on linked campsites", async () => {
  const f = fixture();
  f.rows["lottery/legacy"] = {
    campsiteId: "2", bookingStart: day(70), bookingEnd: day(80),
  };
  await f.saveLotterySettings(request("owner", settings));
  await assert.rejects(f.saveLotterySettings(request("owner", {
    ...settings, create: false, bookingEnd: day(70),
  })), {code: "already-exists"});
  await assert.rejects(f.saveLotterySettings(request("owner", {
    ...settings, lotteryId: "new", campsiteIds: ["2"], bookingEnd: day(75),
  })), {code: "already-exists"});
  await f.saveLotterySettings(request("owner", {
    ...settings, lotteryId: "unrelated", campsiteIds: ["4"],
  }));
  assert.equal(f.rows["lottery/shared"].bookingEnd, day(60));
});

test("campsite edits are checked and lock at registration", async () => {
  const f = fixture();
  await f.saveLotterySettings(request("owner", settings));
  f.rows["lottery/conflict"] = {
    campsiteId: "4", bookingStart: day(45), bookingEnd: day(65),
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

  f.rows["lottery/shared"].registrationStart = day(1);
  await assert.rejects(f.saveLotterySettings(request("owner", {
    ...edit, registrationStart: day(1),
  })), {code: "failed-precondition"});
  await f.saveLotterySettings(request("owner", {
    ...edit, registrationStart: day(1), campsiteIds: ["2", "4"],
    lotteryName: "Renamed",
  }));
  assert.equal(f.rows["lottery/shared"].lotteryName, "Renamed");
});

test("the app writer increases capacity during registration only", async () => {
  const f = fixture();
  const limited = {...settings, waitlistCapacity: 5};
  await f.saveLotterySettings(request("owner", limited));
  const saved = f.rows["lottery/shared"];
  saved.entrantCount = 3;
  const edit = (fields) => f.saveLotterySettings(request("owner", {
    ...limited, create: false, ...fields,
  }));
  await assert.rejects(edit({waitlistCapacity: 0}),
      {code: "invalid-argument"});
  await assert.rejects(edit({waitlistCapacity: 2}),
      {code: "failed-precondition"});
  await edit({waitlistCapacity: 3});
  await edit({waitlistCapacity: null});
  await edit({waitlistCapacity: 5});
  f.rows["lottery/shared"].registrationStart = day(1);
  const opened = (waitlistCapacity) => edit({
    registrationStart: day(1), waitlistCapacity,
  });
  await assert.rejects(opened(4), {code: "failed-precondition"});
  await assert.rejects(opened(null), {code: "failed-precondition"});
  await opened(6);
  assert.equal(f.rows["lottery/shared"].waitlistCapacity, 6);
  assert.equal(f.rows["lottery/shared"].entrantCount, 3);
  f.rows["lottery/shared"].waitlistCapacity = null;
  await assert.rejects(opened(6), {code: "failed-precondition"});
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
          request("a", {...stay, end: day(61)}),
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
  f.rows["campsite/2"].bookingPeriodStart = timestamp(day(35));
  f.rows["campsite/2"].bookingPeriodEnd = timestamp(day(55));
  f.rows["reservation/active"] = {
    campsiteId: "2",
    bookedPeriodStart: timestamp(day(40)),
    bookedPeriodEnd: timestamp(day(45)),
    cancelled: false,
  };
  f.rows["reservation/cancelled"] = {
    campsiteId: "2",
    bookedPeriodStart: timestamp(day(46)),
    bookedPeriodEnd: timestamp(day(50)),
    cancelled: true,
  };
  f.rows["reservation/other-site"] = {
    campsiteId: "1",
    bookedPeriodStart: timestamp(day(35)),
    bookedPeriodEnd: timestamp(day(55)),
    cancelled: false,
  };

  const availability = await f.listLotteryBookingAvailability(
      request("a", {lotteryId: "shared", campsiteId: "2"}),
  );

  assert.deepEqual(availability, {
    bookingStart: day(35),
    bookingEnd: day(55),
    bookedPeriods: [{start: day(40), end: day(45)}],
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
  const audit = f.rows["reservationNotificationLogs/" + reservationId];
  assert.equal(audit, undefined);
  const notice = f.rows["lotteryNotifications/reservation-confirmed-" +
    reservationId];
  assert.deepEqual(notice.deliveredRecipientIds, ["auth_a"]);
  assert.equal(saved.campsiteId, "2");
  assert.equal(saved.lotteryId, "shared");
  assert.equal(saved.status, "confirmed");
  assert.equal(saved.bookedPeriodStart.toMillis(), day(30));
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
          request("b", {...stay, start: day(40)}),
      ),
      {code: "already-exists"});
  await f.confirmLotteryBooking(request("b", {
    ...stay, start: day(45), end: day(60),
  }));
  await f.confirmLotteryBooking(request("c", {
    ...stay, campsiteId: "1", rulesVersion: blankRulesVersion("1"),
  }));
});

// AI Citation [AI-16-Bhav].
// Exercises local calendar dates and atomic booking retry.
// See Bhav's entry in the team AI Documentation.
test("a spring daylight-saving stay is one calendar night", async () => {
  const f = fixture();
  await draw(f);
  const start = Date.parse("2021-03-14T00:00:00-07:00");
  const end = Date.parse("2021-03-15T00:00:00-06:00");
  assert.equal(end - start, 23 * 60 * 60 * 1000);
  Object.assign(f.rows["lottery/shared"], {
    bookingStart: start, bookingEnd: end,
  });
  Object.assign(f.rows["campsite/2"], {
    bookingPeriodStart: timestamp(start), bookingPeriodEnd: timestamp(end),
  });
  const receipt = await f.confirmLotteryBooking(request("a", {
    ...stay, start, end, bookingTimeZone: "America/Denver", numberOfGuests: 1,
  }));
  assert.equal(receipt.totalPriceCents, 6525);
  assert.equal(f.rows["reservation/" + receipt.reservationId].totalPriceCents,
      6525);
});

// AI Citation [AI-16-Bhav].
// Verifies agreement with the Android booking calendar.
// See Bhav's entry in the team AI Documentation.
// AI Citation [AI-26-Bhav]. Match the Android fixtures to the 2021 transitions.
// See Bhav's entry in the team AI Documentation.
test("Havana uses the first valid time when midnight is skipped", async () => {
  const f = fixture();
  await draw(f);
  const start = Date.parse("2021-03-14T05:00:00Z");
  const end = Date.parse("2021-03-15T04:00:00Z");
  Object.assign(f.rows["lottery/shared"], {
    bookingStart: start, bookingEnd: end,
  });
  Object.assign(f.rows["campsite/2"], {
    bookingPeriodStart: timestamp(start), bookingPeriodEnd: timestamp(end),
  });
  const receipt = await f.confirmLotteryBooking(request("a", {
    ...stay, start, end, bookingTimeZone: "America/Havana", numberOfGuests: 1,
  }));
  assert.equal(receipt.totalPriceCents, 6525);
});

test("only the first Havana midnight is a booking boundary", async () => {
  const f = fixture();
  await draw(f);
  const previousDay = Date.parse("2021-11-06T04:00:00Z");
  const firstMidnight = Date.parse("2021-11-07T04:00:00Z");
  const secondMidnight = Date.parse("2021-11-07T05:00:00Z");
  const nextDay = Date.parse("2021-11-08T05:00:00Z");
  assert.equal(nextDay - firstMidnight, 25 * 60 * 60 * 1000);
  Object.assign(f.rows["lottery/shared"], {
    bookingStart: previousDay, bookingEnd: nextDay,
  });
  Object.assign(f.rows["campsite/2"], {
    bookingPeriodStart: timestamp(previousDay),
    bookingPeriodEnd: timestamp(nextDay),
  });
  const book = (start, end) => f.confirmLotteryBooking(request("a", {
    ...stay, start, end, bookingTimeZone: "America/Havana", numberOfGuests: 1,
  }));

  await assert.rejects(book(secondMidnight, nextDay),
      {code: "invalid-argument"});
  await assert.rejects(book(previousDay, secondMidnight),
      {code: "invalid-argument"});
  const receipt = await book(firstMidnight, nextDay);
  assert.equal(receipt.totalPriceCents, 6525);
  assert.equal(receipt.start, firstMidnight);
});

test("a failed commit can be retried without a duplicate booking", async () => {
  const f = fixture();
  await draw(f);
  const booking = request("a", {...stay, numberOfGuests: 1});
  const documents = (collection) => Object.keys(f.rows)
      .filter((path) => path.startsWith(collection + "/"));
  f.failNextCommit(new Error("Booking write failed"));
  await assert.rejects(f.confirmLotteryBooking(booking),
      /Booking write failed/);
  assert.deepEqual(documents("reservation"), []);
  assert.deepEqual(documents("lotteryNotifications"), []);
  assert.equal(f.rows["lottery/shared"].availabilityUpdatedAt, undefined);

  const saved = await f.confirmLotteryBooking(booking);
  assert.deepEqual(await f.confirmLotteryBooking(booking), saved);
  assert.deepEqual(documents("reservation"), [
    "reservation/" + saved.reservationId,
  ]);
  assert.deepEqual(documents("lotteryNotifications"), [
    "lotteryNotifications/reservation-confirmed-" + saved.reservationId,
  ]);
  const record = f.rows["reservation/" + saved.reservationId];
  assert.equal(record.totalPriceCents, 97875);
  assert.equal(record.rulesAcknowledgment.rulesVersion, stay.rulesVersion);
});

test("a historical booking without a saved price still returns its receipt",
    async () => {
      const f = fixture();
      await draw(f);
      const booking = request("a", {...stay, numberOfGuests: 1});
      const saved = await f.confirmLotteryBooking(booking);
      delete f.rows["reservation/" + saved.reservationId].totalPriceCents;
      delete f.rows["campsite/2"].pricePerNight;
      assert.deepEqual(await f.confirmLotteryBooking(booking), {
        ...saved, totalPriceCents: null,
      });
    });

// AI Citation [AI-17-Bhav] (Bhav Saluja).
// Exercises stale or missing acceptance.
// See the team AI Documentation.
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
  f.rows["campsite/2"].bookingPeriodStart = timestamp(day(35));
  f.rows["campsite/2"].bookingPeriodEnd = timestamp(day(50));
  await assert.rejects(
      f.confirmLotteryBooking(
          request("a", stay),
      ),
      {code: "failed-precondition"});
  const validStay = {...stay, start: day(35), end: day(50), checkOnly: true};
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
    bookedPeriodStart: timestamp(day(2)),
    bookedPeriodEnd: timestamp(day(30)),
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
    bookedPeriodStart: timestamp(day(25)),
    bookedPeriodEnd: timestamp(day(31)),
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
  for (const numberOfGuests of [0, null, "2", 1.5, 5]) {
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

test("a booking records a suppressed confirmation for an opted-out entrant",
    async () => {
      const f = fixture();
      await draw(f);
      f.rows["accounts/auth_a"].notificationsEnabled = false;
      const requestData = request("a", stay);
      const {reservationId} = await f.confirmLotteryBooking(requestData);
      const path = "reservationNotificationLogs/" + reservationId;
      assert.equal(f.rows[path].status, "suppressed");
      await f.confirmLotteryBooking(requestData);
      assert.equal(f.rows[path].recipientAccountId, "auth_a");
    });

// OpenAI Codex, US 02.04.08 invitation regression tests, 2026-11-29.
/** Creates a shared lottery with one invited campsite.
 * @param {Object} f Test fixture.
 * @return {Promise<string>} Saved invitation ID.
 */
async function createCrossOwnerLottery(f) {
  f.rows["accounts/auth_other"] = {};
  f.rows["campsite/3"].bookingPeriodStart = timestamp(day(30));
  f.rows["campsite/3"].bookingPeriodEnd = timestamp(day(100));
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
  assert.equal(f.rows["lottery/shared"].registrationEnd, day(20));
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
    campsiteId: "3", bookingStart: day(60), bookingEnd: day(80),
  };
  await assert.rejects(accept(), {code: "already-exists"});
  delete f.rows["lottery/conflict"];
  f.rows["reservation/conflict"] = {
    campsiteId: "3", bookedPeriodStart: timestamp(day(35)),
    bookedPeriodEnd: timestamp(day(36)), cancelled: false,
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
    ...settings, create: false, registrationEnd: day(22),
  })), {code: "failed-precondition"});
  f.setTime(day(10));
  const [invitation] = await f.listSharedLotteryInvitations(request("other"));
  assert.equal(invitation.status, "EXPIRED");
  await assert.rejects(f.respondToSharedLotteryInvitation(request("other", {
    invitationId, accept: true,
  })), {code: "failed-precondition"});
  assert.deepEqual(f.rows["lottery/shared"].campsiteIds, ["1", "2"]);
});
