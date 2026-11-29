// Hiral - [AI-14] OpenAI ChatGPT Implementing Notification Logs
// Lists in-app and push notification records for verified administrators.
// OpenAI Codex, 2026-11-28, US 03.08.01. Generated the admin log endpoint.
const {onCall, HttpsError} = require("firebase-functions/v2/https");
const {FieldPath, Timestamp} = require("firebase-admin/firestore");

const COLLECTIONS = ["lotteryNotifications", "lotteryPushNotificationLogs"];
const PAGE_SIZE = 20;
const LOG_FIELDS = [
  "message", "senderAccountId", "intendedRecipientIds",
  "deliveredRecipientIds",
  "recipientNames", "recipientAccountId", "lotteryId", "lotteryName",
  "campsiteId", "failureReason", "status",
];

/**
 * Creates the notification history callable.
 * @param {Object} db Firestore database.
 * @return {Object} Firebase callable exports.
 */
module.exports = (db) => {
  const listAdminNotificationLogs = onCall(async (request) => {
    if (!request.auth) {
      throw new HttpsError("unauthenticated", "Sign in to view logs.");
    }
    if (request.auth.token.admin !== true) {
      throw new HttpsError("permission-denied", "Admin access is required.");
    }
    const {cursor = {}} = request.data || {};
    if (!cursor || typeof cursor !== "object" || Array.isArray(cursor)) {
      throw new HttpsError("invalid-argument", "Invalid log continuation.");
    }
    const pages = await Promise.all(COLLECTIONS.map(async (collection) => {
      const after = cursor[collection];
      let query = db.collection(collection).orderBy("sentAt", "desc")
          .orderBy(FieldPath.documentId(), "desc").limit(PAGE_SIZE);
      if (after !== undefined) {
        const {id, seconds, nanos} = after || {};
        if (typeof id !== "string" || !id || id.includes("/") ||
            id === "." || id === ".." ||
            !Number.isInteger(seconds) || seconds < -62135596800 ||
            seconds > 253402300799 || !Number.isInteger(nanos) ||
            nanos < 0 || nanos > 999999999) {
          throw new HttpsError("invalid-argument", "Invalid log continuation.");
        }
        query = query.startAfter(new Timestamp(seconds, nanos), id);
      }
      return (await query.get()).docs;
    }));
    const records = pages.flatMap((docs, source) =>
      docs.map((doc) => ({doc, source, time: doc.get("sentAt")})));
    records.sort((a, b) => {
      const seconds = (b.time?.seconds ?? 0) - (a.time?.seconds ?? 0);
      const nanos = (b.time?.nanoseconds ?? 0) - (a.time?.nanoseconds ?? 0);
      return seconds || nanos || a.source - b.source;
    });
    const page = records.slice(0, PAGE_SIZE);
    const logs = page.map(({doc, source}) => {
      const data = doc.data();
      const fields = LOG_FIELDS.filter((field) => data[field] !== undefined);
      return {
        ...Object.fromEntries(fields.map((field) => [field, data[field]])),
        path: doc.ref.path,
        channel: source === 0 ? "in-app" : "push",
        sentAtMillis: data.sentAt instanceof Timestamp ?
          data.sentAt.toMillis() : null,
      };
    });
    const next = {...cursor};
    for (const {doc, source, time} of page) {
      next[COLLECTIONS[source]] = {
        id: doc.id,
        seconds: time?.seconds ?? 0,
        nanos: time?.nanoseconds ?? 0,
      };
    }
    const hasMore = records.length > page.length ||
      pages.some((docs) => docs.length === PAGE_SIZE);
    return {logs, cursor: hasMore ? next : null};
  });
  return {listAdminNotificationLogs};
};
