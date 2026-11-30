// Verifies per-recipient fan-out and indexed filter composition.
const assert = require("node:assert/strict");
const {test} = require("node:test");
const {Timestamp} = require("firebase-admin/firestore");
const {indexRows, indexedNotificationHandlers, READY} =
  require("../indexedNotificationLogs");

/**
 * Creates a source notification with mixed delivery outcomes.
 * @return {Array} Per-recipient index rows.
 */
function sample() {
  return indexRows({
    ref: {parent: {id: "lotteryNotifications"},
      path: "lotteryNotifications/original"},
    data: () => ({
      sentAt: Timestamp.fromMillis(500),
      senderAccountId: "owner", intendedRecipientIds: ["a", "b", "a"],
      deliveredRecipientIds: ["a"],
    }),
  });
}

test("recipient rows preserve distinct delivery outcomes", () => {
  const rows = sample();
  assert.deepEqual(rows.map(({recipientAccountId, delivery}) =>
    [recipientAccountId, delivery]), [["a", "IN_APP"], ["b", "SUPPRESSED"]]);
  assert.equal(rows[0].keys.length, 8);
  const sharedKeys = rows[0].keys.filter((key) => rows[1].keys.includes(key));
  assert.equal(sharedKeys.length, 2);
});

test("combined filters use one bounded query for a no-match search",
    async () => {
      const rows = sample();
      const queries = [];
      const db = {
        doc(path) {
          assert.equal(path, READY);
          return {get: async () => ({exists: true})};
        },
        collection(collection) {
          assert.equal(collection, "adminNotificationSearch");
          const clauses = [];
          queries.push(clauses);
          const query = {
            where(...clause) {
              clauses.push(clause);
              return query;
            },
            orderBy() {
              return query;
            },
            limit(size) {
              assert.equal(size, 21);
              return query;
            },
            async get() {
              const key = clauses[0][2];
              const matching = rows.filter((row) => row.keys.includes(key));
              assert.equal(matching.length, 0);
              return {docs: []};
            },
          };
          return query;
        },
      };
      const {run} = indexedNotificationHandlers(db).searchAdminNotificationLogs;
      const result = await run({
        auth: {token: {admin: true}},
        data: {sender: "owner", recipient: "a", delivery: "SUPPRESSED",
          fromMillis: 400, untilMillis: 600},
      });
      assert.deepEqual(result, {logs: [], names: {}, cursor: null});
      assert.equal(queries.length, 1);
      assert.deepEqual(queries[0].map((clause) => clause.slice(0, 2)), [
        ["keys", "array-contains"], ["sentAt", ">="], ["sentAt", "<"],
      ]);
      await assert.rejects(run({auth: {token: {}}}),
          {code: "permission-denied"});
      assert.equal(queries.length, 1);
    });
