const {test} = require("node:test");
const assert = require("node:assert/strict");
const accountActions = require("../accountActions");

const admin = {uid: "admin", token: {admin: true}};
const data = {campsiteId: "pine"};
const future = Number.MAX_SAFE_INTEGER;

/**
 * Runs the real handler against an in-memory transaction.
 * @param {Object} extra Additional records.
 * @return {Object} Callable and committed records.
 */
function fixture(extra = {}) {
  const records = new Map(Object.entries({
    "campsite/pine": {name: "Pine", ownerID: "auth_owner"},
    "accounts/auth_owner": {},
    "accounts/auth_waiting": {},
    "accounts/auth_winner": {},
    "accounts/auth_optout": {notificationsEnabled: false},
    "lottery/solo": {campsiteId: "pine", bookingEnd: future},
    "lottery/shared": {
      campsiteId: "pine", campsiteIds: ["pine", "oak"], bookingEnd: future,
    },
    "lottery/secondary": {
      campsiteId: "oak", campsiteIds: ["oak", "pine"], bookingEnd: future,
    },
    "waitingList/solo_waiting": {
      lotteryId: "solo", accountId: "auth_waiting",
    },
    "waitingList/shared_optout": {
      lotteryId: "shared", accountId: "auth_optout",
    },
    "lotteryDrawResults/solo": {winnerIds: ["auth_winner"]},
    "lotteryDrawResults/shared": {winnerIds: ["auth_winner"]},
    ...extra,
  }));
  let autoId = 0;
  const reference = (path) => ({
    path, collection: (name) => ({
      doc: (id) => reference(path + "/" + name + "/" + id),
    }),
  });
  const snapshot = (ref, value) => ({
    ref, id: ref.path.split("/")[1], exists: value !== undefined,
    get: (key) => value?.[key],
  });
  const db = {
    collection: (collection) => ({
      doc: (id = ++autoId) => reference(collection + "/" + id),
      where: (key, operator, value) => ({collection, key, operator, value}),
    }),
    runTransaction: async (run) => {
      const writes = [];
      const result = await run({
        get: ({path, collection, key, operator, value}) => {
          assert.equal(writes.length, 0, "All reads precede writes");
          if (path) return snapshot(reference(path), records.get(path));
          const docs = [...records].filter(([path, row]) =>
            path.startsWith(collection + "/") && (operator === "==" ?
              row[key] === value : row[key]?.includes(value)),
          ).map(([path, row]) => snapshot({path}, row));
          return {docs};
        },
        getAll: (...refs) => {
          assert.equal(writes.length, 0, "All reads precede writes");
          return refs.map((ref) => snapshot(ref, records.get(ref.path)));
        },
        update: ({path}, fields) => writes.push(() =>
          records.set(path, {...records.get(path), ...fields})),
        create: ({path}, fields) => writes.push(() =>
          records.set(path, fields)),
        set: ({path}, fields) => writes.push(() => records.set(path, fields)),
        delete: ({path}) => writes.push(() => records.delete(path)),
      });
      writes.forEach((write) => write());
      return result;
    },
  };
  return {run: (auth) =>
    accountActions(db).removeRegisteredCampsite.run({auth, data}), records};
}

test("notifies, closes solo activity and keeps shared offers", async () => {
  const {run, records} = fixture();
  await run(admin);
  await run(admin);
  for (const path of ["campsite/pine", "lottery/solo",
    "waitingList/solo_waiting", "lotteryDrawResults/solo"]) {
    assert.equal(records.has(path), false, path);
  }
  for (const id of ["shared", "secondary"]) {
    const lottery = records.get("lottery/" + id);
    assert.deepEqual(lottery.campsiteIds, ["oak"]);
    assert.equal(lottery.campsiteId, "oak");
    assert.equal(lottery.bookingEnd, future);
  }
  assert.ok(records.has("lotteryDrawResults/shared"));
  assert.ok(records.has("waitingList/shared_optout"));
  const notices = [...records].filter(([path]) =>
    path.startsWith("lotteryNotifications/"));
  assert.equal(notices.length, 1);
  assert.deepEqual(records.get("campsite/pine/identity/registration"),
      {issued: true});
  assert.deepEqual(notices[0][1].deliveredRecipientIds.sort(),
      ["auth_owner", "auth_waiting", "auth_winner"]);
  assert.ok(notices[0][1].intendedRecipientIds.includes("auth_optout"));
});

test("rejects non-admin removal before any changes", async () => {
  const {run, records} = fixture();
  await assert.rejects(run({uid: "owner", token: {}}),
      {code: "permission-denied"});
  assert.ok(records.has("campsite/pine"));
});

test("closes more than 500 waitlist records in the same removal", async () => {
  const entries = Object.fromEntries(Array.from({length: 501}, (_, index) =>
    ["waitingList/extra" + index, {lotteryId: "solo"}]));
  const {run, records} = fixture(entries);
  await run(admin);
  assert.equal(records.has("campsite/pine"), false);
  assert.ok(Object.keys(entries).every((path) => !records.has(path)));
});

test("a revoked administrator cannot remove a campsite", async () => {
  const {run, records} = fixture({"revokedAdmins/auth_admin": {}});
  await assert.rejects(run(admin), {code: "permission-denied"});
  assert.ok(records.has("campsite/pine"));
});

test("cancels uncompleted stays and notifies each holder once", async () => {
  const now = Date.now();
  const stay = {campsiteId: "pine", accountId: "auth_holder",
    bookedPeriodStart: {toMillis: () => now - 60000},
    bookedPeriodEnd: {toMillis: () => now + 120000}, guests: 3};
  const affected = {
    current: {...stay, status: "confirmed"},
    upcoming: {...stay, status: "pending",
      bookedPeriodStart: {toMillis: () => now + 60000}},
    legacy: {...stay, accountId: "auth_optout"},
  };
  const history = {
    checkedOut: {...stay, accountId: "auth_past",
      bookedPeriodEnd: {toMillis: () => now}},
    declined: {...stay, status: "rejected"},
    legacyRejected: {...stay, rejectedByOwner: true},
    cancelled: {...stay, status: "cancelled", cancellationReason: "Prior"},
    legacyCancelled: {...stay, cancelled: true},
    otherSite: {...stay, campsiteId: "oak", accountId: "auth_other"},
  };
  const bookings = Object.entries({...affected, ...history}).map(
      ([key, fields]) => ["reservation/" + key, fields]);
  const {run, records} = fixture({...Object.fromEntries(bookings),
    "accounts/auth_holder": {}, "accounts/auth_past": {},
    "accounts/auth_other": {}});
  await run(admin);
  assert.equal(records.has("campsite/pine"), false);
  const notice = [...records].find(([key]) =>
    key.startsWith("lotteryNotifications/"))[1];
  const delivered = ["auth_holder", "auth_owner", "auth_waiting",
    "auth_winner"];
  assert.deepEqual(notice.deliveredRecipientIds.sort(), delivered);
  assert.deepEqual(notice.intendedRecipientIds.sort(),
      [...delivered, "auth_optout"].sort());
  for (const [key, original] of Object.entries(affected)) {
    assert.deepEqual(records.get("reservation/" + key), {...original,
      status: "cancelled", cancelled: true, cancelledAt: notice.sentAt,
      cancelledBy: "auth_admin", cancelledByRole: "administrator",
      cancellationReason: "Campsite removed by an administrator."});
  }
  for (const [key, original] of Object.entries(history)) {
    assert.deepEqual(records.get("reservation/" + key), original);
  }
  const afterRemoval = new Map(records);
  await run(admin);
  assert.deepEqual(records, afterRemoval);
});

test("invalid checkout prevents partial removal or cancellation", async () => {
  const {run, records} = fixture({
    "reservation/active": {campsiteId: "pine",
      bookedPeriodEnd: {toMillis: () => future}},
    "reservation/unknown": {campsiteId: "pine", bookedPeriodEnd: null},
  });
  const before = new Map(records);
  await assert.rejects(run(admin), {code: "failed-precondition"});
  assert.deepEqual(records, before);
});
