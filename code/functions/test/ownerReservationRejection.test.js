// Tests the owner reservation rejection callable with an in-memory transaction.
const {test} = require("node:test");
const assert = require("node:assert/strict");
const {Timestamp} = require("firebase-admin/firestore");
const accountActions = require("../accountActions");

const ownerAuth = {uid: "owner"};
const ownerId = "auth_owner";
const entrantId = "auth_entrant";

/**
 * Creates a small Firestore snapshot with the fields used by the callable.
 * @param {Object} ref Test document reference.
 * @param {Object|null} fields Snapshot data, when the document exists.
 * @return {Object} Minimal Firestore document snapshot.
 */
function snapshot(ref, fields) {
  return {
    id: ref.path.split("/").pop(),
    ref,
    exists: fields !== null,
    get: (key) => fields?.[key],
  };
}

/**
 * Creates a Firestore-like document reference for the in-memory test database.
 * @param {string} path Complete document path.
 * @return {Object} Minimal Firestore document reference.
 */
function document(path) {
  return {path};
}

/**
 * Creates a minimal collection query for the in-memory transaction.
 * @param {string} path Collection path.
 * @param {string} field Field to filter.
 * @param {string} operator Firestore query operator.
 * @param {*} value Filter value.
 * @return {Object} Minimal query object.
 */
function query(path, field, operator, value) {
  return {path, field, operator, value, isQuery: true};
}

/**
 * Creates the callable with an owner, a reservation, and an entrant profile.
 * @param {Object} options Scenario overrides.
 * @return {{run: Function, writes: Array<Array<*>>}}
 *   Callable runner and recorded writes.
 */
function rejection(options = {}) {
  const now = Date.now();
  const reservationId = options.reservationId || "upcoming-booking";
  const campsiteId = options.campsiteId || "pine-lake";
  const booking = {
    accountId: entrantId,
    campsiteId,
    bookedPeriodStart: Timestamp.fromMillis(now + 60 * 60 * 1000),
    bookedPeriodEnd: Timestamp.fromMillis(now + 2 * 60 * 60 * 1000),
    cancelled: false,
    status: "confirmed",
    ...options.booking,
  };
  const records = {
    [`accounts/${ownerId}`]: {
      userType: ["owner"],
      deletionPending: options.ownerDeletionPending === true,
    },
    [`revokedCampsiteOwners/${ownerId}`]: null,
    [`reservation/${reservationId}`]: booking,
    [`campsite/${campsiteId}`]: {
      ownerID: options.campsiteOwner || ownerId,
      name: "Pine Lake",
    },
    [`accounts/${entrantId}`]: {
      name: "Taylor",
      notificationsEnabled: options.notificationsEnabled !== false,
    },
    [`lottery/legacy-${campsiteId}`]: {
      campsiteId,
    },
    [`lottery/shared-${campsiteId}`]: {
      campsiteId: "another-site",
      campsiteIds: ["another-site", campsiteId],
    },
  };
  const writes = [];
  const collection = (name) => ({
    doc: (id) => document(`${name}/${id}`),
    where: (field, operator, value) => query(name, field, operator, value),
  });
  const matching = (request) => Object.entries(records)
      .filter(([path]) => path.startsWith(`${request.path}/`) &&
        path.split("/").length === 2)
      .filter(([, fields]) => fields !== null && (
        request.operator === "==" ? fields[request.field] === request.value :
          request.operator === "array-contains" &&
          Array.isArray(fields[request.field]) &&
          fields[request.field].includes(request.value)
      ))
      .map(([path, fields]) => snapshot(document(path), fields));
  const db = {
    collection,
    runTransaction: (work) => work({
      getAll: (...refs) => refs.map(
          (ref) => snapshot(ref, records[ref.path] ?? null),
      ),
      get: async (ref) => ref.isQuery ?
        {docs: matching(ref)} : snapshot(ref, records[ref.path] ?? null),
      update: (ref, fields) => writes.push(["update", ref.path, fields]),
      create: (ref, fields) => writes.push(["create", ref.path, fields]),
    }),
  };
  const callable = accountActions(db).rejectOwnerReservation;
  return {
    run: (data) => callable.run({auth: ownerAuth, data}),
    writes,
  };
}

test(
    "rejecting a confirmed reservation preserves the cancellation audit " +
      "and notifies",
    async () => {
      const {run, writes} = rejection();

      const result = await run({
        reservationId: "upcoming-booking",
        reason: "The access road will be closed.",
      });

      assert.deepEqual(result, {status: "cancelled", delivered: 1});
      const update = writes.find(([type]) => type === "update");
      assert.equal(update[1], "reservation/upcoming-booking");
      assert.equal(update[2].cancelled, true);
      assert.equal(update[2].status, "cancelled");
      assert.equal(update[2].cancelledBy, ownerId);
      assert.equal(update[2].cancelledByRole, "owner");
      assert.equal(
          update[2].cancellationReason,
          "The access road will be closed.",
      );

      const availabilityUpdates = writes.filter(([, path]) =>
        path.startsWith("lottery/"),
      );
      assert.deepEqual(
          availabilityUpdates.map(([, path]) => path).sort(),
          ["lottery/legacy-pine-lake", "lottery/shared-pine-lake"],
      );
      assert.ok(availabilityUpdates.every(([, , fields]) =>
        fields.availabilityUpdatedAt,
      ));

      const notification = writes.find(([type]) => type === "create");
      assert.equal(
          notification[1],
          "lotteryNotifications/reservation-rejection-upcoming-booking",
      );
      assert.deepEqual(notification[2].intendedRecipientIds, [entrantId]);
      assert.deepEqual(notification[2].deliveredRecipientIds, [entrantId]);
      assert.match(notification[2].message, /Pine Lake/);
      assert.match(notification[2].message, /access road will be closed/);
    },
);

test("rejecting a pending request records it as rejected", async () => {
  const {run, writes} = rejection({booking: {status: "pending"}});

  const result = await run({reservationId: "upcoming-booking"});

  assert.deepEqual(result, {status: "rejected", delivered: 1});
  const update = writes.find(([type]) => type === "update");
  assert.equal(update[2].status, "rejected");
  assert.equal(update[2].cancelled, true);
});

test(
    "an owner cannot reject another campsite owner's " +
      "reservation",
    async () => {
      const {run, writes} = rejection({campsiteOwner: "auth_someone_else"});

      await assert.rejects(
          run({reservationId: "upcoming-booking"}),
          {code: "permission-denied"},
      );
      assert.deepEqual(writes, []);
    },
);

test("started reservations cannot be rejected", async () => {
  const {run, writes} = rejection({
    booking: {
      bookedPeriodStart: Timestamp.fromMillis(
          Date.now() - 60 * 60 * 1000,
      ),
      bookedPeriodEnd: Timestamp.fromMillis(
          Date.now() + 60 * 60 * 1000,
      ),
    },
  });

  await assert.rejects(
      run({reservationId: "upcoming-booking"}),
      {code: "failed-precondition"},
  );
  assert.deepEqual(writes, []);
});

test("an owner whose profile is pending deletion cannot reject", async () => {
  const {run, writes} = rejection({ownerDeletionPending: true});

  await assert.rejects(
      run({reservationId: "upcoming-booking"}),
      {code: "permission-denied"},
  );
  assert.deepEqual(writes, []);
});

test(
    "an opted-out entrant is retained as intended but not delivered the notice",
    async () => {
      const {run, writes} = rejection({notificationsEnabled: false});

      const result = await run({reservationId: "upcoming-booking"});

      assert.deepEqual(result, {status: "cancelled", delivered: 0});
      const notification = writes.find(([type]) => type === "create");
      assert.deepEqual(notification[2].intendedRecipientIds, [entrantId]);
      assert.deepEqual(notification[2].deliveredRecipientIds, []);
    },
);
