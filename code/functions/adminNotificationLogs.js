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
    const {source = 0, after = null} = request.data || {};
    if (!Number.isInteger(source) || !COLLECTIONS[source] ||
        (after !== null && (typeof after !== "string" || !after ||
          after.includes("/") || after === "." || after === ".."))) {
      throw new HttpsError("invalid-argument", "Invalid log continuation.");
    }
    let query = db.collection(COLLECTIONS[source])
        .orderBy(FieldPath.documentId()).limit(PAGE_SIZE);
    if (after !== null) {
      query = query.startAfter(after);
    }
    const snapshot = await query.get();
    const logs = snapshot.docs.map((doc) => {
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
    const next = snapshot.size === PAGE_SIZE ?
      {source, after: snapshot.docs.at(-1).id} :
      (COLLECTIONS[source + 1] ? {source: source + 1} : null);
    return {logs, next};
  });
  return {listAdminNotificationLogs};
};
