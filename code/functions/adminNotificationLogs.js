// Hiral - [AI-14] OpenAI ChatGPT Implementing Notification Logs
// Lists in-app and push notification records for verified administrators.
// OpenAI Codex, 2026-11-28, US 03.08.01. Generated the admin log endpoint.
const {onCall, HttpsError} = require("firebase-functions/v2/https");
const {FieldPath, Timestamp} = require("firebase-admin/firestore");

const COLLECTIONS = [
  "lotteryNotifications",
  "lotteryPushNotificationLogs",
  "reservationNotificationLogs",
];
const CHANNELS = ["in-app", "push", "reservation-device"];
const PAGE_SIZE = 20;
const LOG_FIELDS = [
  "message", "senderAccountId", "intendedRecipientIds",
  "deliveredRecipientIds",
  "recipientNames", "recipientAccountId", "lotteryId", "lotteryName",
  "campsiteId", "failureReason", "reservationId", "status",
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
    const {cursor = {}, fromMillis, untilMillis} = request.data || {};
    if (!cursor || typeof cursor !== "object" || Array.isArray(cursor)) {
      throw new HttpsError("invalid-argument", "Invalid log continuation.");
    }
    for (const boundary of [fromMillis, untilMillis]) {
      if (boundary !== undefined && (!Number.isSafeInteger(boundary) ||
          boundary < -62135596800000 || boundary > 253402300799999)) {
        throw new HttpsError("invalid-argument", "Invalid log date range.");
      }
    }
    if (fromMillis !== undefined && untilMillis !== undefined &&
        fromMillis >= untilMillis) {
      throw new HttpsError("invalid-argument", "Invalid log date range.");
    }
    const pages = await Promise.all(COLLECTIONS.map(async (collection) => {
      const after = cursor[collection];
      let query = db.collection(collection).orderBy("sentAt", "desc")
          .orderBy(FieldPath.documentId(), "desc").limit(PAGE_SIZE);
      if (fromMillis !== undefined) {
        query = query.where("sentAt", ">=", Timestamp.fromMillis(fromMillis));
      }
      if (untilMillis !== undefined) {
        query = query.where("sentAt", "<", Timestamp.fromMillis(untilMillis));
      }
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
    // An inbox confirmation supersedes the older unverified device audit.
    const duplicates = new Set();
    const legacy = page.filter(({doc, source}) => source === 2 &&
      doc.get("status") === "device-unverified" &&
      doc.get("type") !== "reservation_cancellation" &&
      typeof doc.get("reservationId") === "string" &&
      /^[a-f0-9]{64}$/.test(doc.get("reservationId")));
    if (legacy.length) {
      const inbox = db.collection(COLLECTIONS[0]);
      const refs = legacy.map(({doc}) =>
        inbox.doc("reservation-confirmed-" + doc.get("reservationId")));
      const confirmations = await db.getAll(...refs);
      confirmations.forEach((confirmation, index) => {
        const {doc} = legacy[index];
        if (confirmation.exists &&
            confirmation.get("type") === "reservation_confirmation" &&
            confirmation.get("reservationId") === doc.get("reservationId") &&
            confirmation.get("deliveredRecipientIds")?.includes(
                doc.get("recipientAccountId"))) {
          duplicates.add(doc.ref.path);
        }
      });
    }
    const visiblePage = page.filter(({doc}) => !duplicates.has(doc.ref.path));
    const ids = new Set();
    for (const {doc} of visiblePage) {
      const data = doc.data();
      const participants = [
        data.senderAccountId, data.recipientAccountId,
        ...(Array.isArray(data.intendedRecipientIds) ?
          data.intendedRecipientIds : []),
        ...(Array.isArray(data.deliveredRecipientIds) ?
          data.deliveredRecipientIds : []),
      ];
      for (const id of participants) {
        if (typeof id === "string" && id && !id.includes("/") &&
            !["system", ".", ".."].includes(id)) {
          ids.add(id);
        }
      }
    }
    const names = new Map();
    const accounts = db.collection("accounts");
    const refs = Array.from(ids, (id) => accounts.doc(id));
    for (let i = 0; i < refs.length; i += 100) {
      const profiles = await db.getAll(...refs.slice(i, i + 100),
          {fieldMask: ["name"]});
      for (const profile of profiles) {
        const name = profile.get("name");
        if (typeof name === "string" && name.trim()) {
          names.set(profile.id, name.trim());
        }
      }
    }
    const logs = visiblePage.map(({doc, source}) => {
      const data = doc.data();
      const fields = LOG_FIELDS.filter((field) => data[field] !== undefined);
      return {
        ...Object.fromEntries(fields.map((field) => [field, data[field]])),
        path: doc.ref.path,
        channel: CHANNELS[source],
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
    return {logs, names: Object.fromEntries(names),
      cursor: hasMore ? next : null};
  });
  return {listAdminNotificationLogs};
};
