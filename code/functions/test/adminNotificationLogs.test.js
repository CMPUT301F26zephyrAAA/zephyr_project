// Hiral - [AI-14] OpenAI ChatGPT Implementing Notification Logs
// Tests the callable handler with an in-memory Firestore query fixture.
const assert = require("node:assert/strict");
const {test} = require("node:test");
const {Timestamp} = require("firebase-admin/firestore");
const createLogs = require("../adminNotificationLogs");

const collections = [
  "lotteryNotifications",
  "lotteryPushNotificationLogs",
  "reservationNotificationLogs",
];
const channels = ["in-app", "push", "reservation-device"];
const admin = {uid: "admin", token: {admin: true}};

/**
 * Builds a Firestore fixture with descending timestamp and document ID order.
 * @param {Array} rows Seeded records.
 * @return {Object} Callable handler and count of query reads.
 */
function fixture(rows = []) {
  let reads = 0;
  const db = {
    collection(name) {
      let after;
      let size;
      const compare = (a, b) => b.time.seconds - a.time.seconds ||
        b.time.nanoseconds - a.time.nanoseconds || b.id.localeCompare(a.id);
      const query = {
        orderBy() {
          return query;
        },
        startAfter(time, id) {
          assert.ok(time instanceof Timestamp);
          after = {time, id};
          return query;
        },
        limit(count) {
          size = count;
          return query;
        },
        async get() {
          reads++;
          const docs = rows.filter((row) => row.collection === name)
              .sort(compare)
              .filter((row) => !after || compare(row, after) > 0)
              .slice(0, size)
              .map(({id, time}) => ({
                id,
                ref: {path: name + "/" + id},
                get: () => time,
                data: () => ({
                  message: id, senderAccountId: "system", sentAt: time,
                }),
              }));
          return {docs};
        },
      };
      return query;
    },
  };
  const {listAdminNotificationLogs} = createLogs(db);
  return {run: listAdminNotificationLogs.run, reads: () => reads};
}

test("signed-out requests are rejected before any reads", async () => {
  const {run, reads} = fixture();
  await assert.rejects(run({data: {}}), {code: "unauthenticated"});
  assert.equal(reads(), 0);
});

test("non-admin requests are rejected before any reads", async () => {
  const {run, reads} = fixture();
  for (const token of [{}, {admin: false}, {admin: "true"}]) {
    const request = {auth: {uid: "entrant", token}, data: {admin: true}};
    await assert.rejects(run(request),
        {code: "permission-denied"});
  }
  assert.equal(reads(), 0);
});

test("authenticated admins can read notification logs", async () => {
  const {run} = fixture([{
    collection: collections[0], id: "notice", time: new Timestamp(100, 0),
  }]);
  assert.deepEqual(await run({auth: admin}), {
    logs: [{
      path: collections[0] + "/notice", channel: "in-app",
      message: "notice", senderAccountId: "system", sentAtMillis: 100000,
    }],
    names: {},
    cursor: null,
  });
});

test("malformed cursors return invalid-argument", async () => {
  const {run} = fixture();
  const valid = {id: "notice", seconds: 100, nanos: 0};
  const malformed = [
    null, [], "cursor", {[collections[0]]: null},
    ...[
      {id: ""}, {id: "a/b"}, {id: ".."}, {seconds: "100"},
      {seconds: -62135596801}, {seconds: 253402300800},
      {nanos: -1}, {nanos: 1000000000}, {nanos: 0.5},
    ].map((fields) => ({[collections[0]]: {...valid, ...fields}})),
  ];
  for (const cursor of malformed) {
    await assert.rejects(run({auth: admin, data: {cursor}}),
        {code: "invalid-argument"}, JSON.stringify(cursor));
  }
});

test("pagination crosses all sources with no missing or duplicate records",
    async () => {
      const rows = [];
      const expected = [];
      // Six records share each timestamp, forcing ties across page boundaries.
      for (let second = 113; second >= 100; second--) {
        for (const [source, collection] of collections.entries()) {
          for (const id of ["b-" + second, "a-" + second]) {
            rows.push({collection, id, time: new Timestamp(second, 123456789)});
            expected.push({
              path: collection + "/" + id, channel: channels[source],
            });
          }
        }
      }
      const {run} = fixture(rows.reverse());
      const visited = [];
      let cursor;
      for (const size of [20, 20, 20, 20, 4]) {
        const result = await run({auth: admin, data: {cursor}});
        assert.equal(result.logs.length, size);
        for (const {path, channel} of result.logs) {
          visited.push({path, channel});
        }
        cursor = result.cursor;
        assert.equal(cursor === null, size === 4);
      }
      assert.equal(new Set(visited.map(({path}) => path)).size, rows.length);
      assert.deepEqual(visited, expected);
    });
