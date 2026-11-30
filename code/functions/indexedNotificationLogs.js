// Materializes searchable admin-only rows from existing notification sources.
const {createHash} = require("node:crypto");
const {onCall, HttpsError} = require("firebase-functions/v2/https");
const {onDocumentWritten} = require("firebase-functions/v2/firestore");
const {FieldPath, Timestamp} = require("firebase-admin/firestore");

const INDEX = "adminNotificationSearch";
const READY = "adminNotificationSearchState/v1";
const SOURCES = {
  lotteryNotifications: "In-app",
  lotteryPushNotificationLogs: "Push",
  reservationNotificationLogs: "Reservation confirmation",
};
const PUSH_STATUS = {
  "accepted": "PUSH_ACCEPTED",
  "suppressed": "SUPPRESSED",
  "pending": "PENDING",
  "failed": "FAILED",
  "device-unverified": "DEVICE_UNVERIFIED",
};
const STATUSES = new Set([...Object.values(PUSH_STATUS), "IN_APP", "UNKNOWN"]);
const PAGE_SIZE = 20;

const validId = (value) => typeof value === "string" && value.length > 0 &&
  Buffer.byteLength(value) <= 1500 && !value.includes("/") &&
  value !== "." && value !== "..";
const ids = (value) => Array.isArray(value) ? value.filter(validId) : [];
const hash = (value) => createHash("sha256")
    .update(JSON.stringify(value)).digest("hex");

/**
 * Creates per-recipient index entries with one key per filter combination.
 * @param {Object} document Notification source snapshot.
 * @return {Array} Search index entries.
 */
function indexRows(document) {
  const value = document.data();
  if (!value || !(value.sentAt instanceof Timestamp)) {
    return [];
  }
  const source = document.ref.parent.id;
  const inApp = source === "lotteryNotifications";
  const sender = validId(value.senderAccountId) ? value.senderAccountId : null;
  const delivered = new Set(ids(value.deliveredRecipientIds));
  const recipients = inApp ?
    [...new Set([...ids(value.intendedRecipientIds), ...delivered])] :
    ids([value.recipientAccountId]);
  return (recipients.length ? recipients : [null]).map((recipient) => {
    let delivery = Object.hasOwn(PUSH_STATUS, value.status) ?
      PUSH_STATUS[value.status] : "UNKNOWN";
    if (inApp) {
      const failure = value.failureReason;
      if (typeof failure === "string" && failure.trim()) {
        delivery = "FAILED";
      } else if (delivered.has(recipient)) {
        delivery = "IN_APP";
      } else if (recipient && Array.isArray(value.deliveredRecipientIds)) {
        delivery = "SUPPRESSED";
      }
    }
    const keys = [...new Set([null, sender].flatMap((bySender) =>
      [null, recipient].flatMap((byRecipient) =>
        [null, delivery].map((byStatus) =>
          hash([bySender, byRecipient, byStatus])))))];
    return {
      sourcePath: document.ref.path, sentAt: value.sentAt,
      senderAccountId: sender, recipientAccountId: recipient, delivery, keys,
    };
  });
}

/**
 * Atomically replaces one source's indexed rows from its current state.
 * @param {Object} db Firestore instance.
 * @param {Object} ref Notification document reference.
 * @return {Promise<void>} Reconciliation result.
 */
async function syncSource(db, ref) {
  const index = db.collection(INDEX);
  await db.runTransaction(async (transaction) => {
    const [source, previous] = await Promise.all([
      transaction.get(ref),
      transaction.get(index.where("sourcePath", "==", ref.path)),
    ]);
    let next = indexRows(source);
    if (ref.parent.id === "reservationNotificationLogs" &&
        source.get("status") === "device-unverified" &&
        source.get("type") !== "reservation_cancellation") {
      const inbox = await transaction.get(db.collection("lotteryNotifications")
          .doc("reservation-confirmed-" + ref.id));
      if (inbox.get("type") === "reservation_confirmation" &&
          inbox.get("reservationId") === ref.id &&
          ids(inbox.get("deliveredRecipientIds"))
              .includes(source.get("recipientAccountId"))) {
        next = [];
      }
    }
    const rows = new Map(next.map((row) =>
      [hash([ref.path, row.recipientAccountId]), row]));
    for (const old of previous.docs) {
      if (!rows.has(old.id)) {
        transaction.delete(old.ref);
      }
    }
    for (const [id, row] of rows) {
      transaction.set(index.doc(id), row);
    }
  });
}

/**
 * Reads and validates date range bounds from the Android local calendar.
 * @param {*} value Optional Unix millisecond timestamp.
 * @return {?Timestamp} Firestore boundary.
 */
function dateBound(value) {
  if (value === undefined) {
    return null;
  }
  if (!Number.isSafeInteger(value) || value < -62135596800000 ||
      value > 253402300799999) {
    throw new HttpsError("invalid-argument", "Invalid log date range.");
  }
  return Timestamp.fromMillis(value);
}

/**
 * Registers search and source synchronization functions.
 * @param {Object} db Firestore instance.
 * @return {Object} Firebase function exports.
 */
function indexedNotificationHandlers(db) {
  const searchAdminNotificationLogs = onCall(async (request) => {
    if (!request.auth) {
      throw new HttpsError("unauthenticated", "Sign in to view logs.");
    }
    if (request.auth.token.admin !== true) {
      throw new HttpsError("permission-denied", "Admin access is required.");
    }
    const {sender = null, recipient = null, delivery = null, cursor = null,
      fromMillis, untilMillis} = request.data || {};
    const from = dateBound(fromMillis);
    const until = dateBound(untilMillis);
    if ((sender !== null && !validId(sender)) ||
        (recipient !== null && !validId(recipient)) ||
        (delivery !== null && !STATUSES.has(delivery)) ||
        (from && until && fromMillis >= untilMillis)) {
      throw new HttpsError("invalid-argument", "Invalid notification filters.");
    }
    const key = hash([sender, recipient, delivery]);
    const signature = hash([key, fromMillis, untilMillis]);
    let after;
    if (cursor !== null) {
      const {id, seconds, nanos} = cursor;
      if (!validId(id) || cursor.signature !== signature ||
          !Number.isInteger(seconds) || seconds < -62135596800 ||
          seconds > 253402300799 || !Number.isInteger(nanos) ||
          nanos < 0 || nanos >= 1000000000) {
        throw new HttpsError("invalid-argument", "Invalid continuation.");
      }
      after = [new Timestamp(seconds, nanos), id];
    }
    if (!(await db.doc(READY).get()).exists) {
      throw new HttpsError("failed-precondition", "Preparing search index.");
    }
    let query = db.collection(INDEX).where("keys", "array-contains", key)
        .orderBy("sentAt", "desc").orderBy(FieldPath.documentId(), "desc")
        .limit(PAGE_SIZE + 1);
    if (from) query = query.where("sentAt", ">=", from);
    if (until) query = query.where("sentAt", "<", until);
    if (after) query = query.startAfter(...after);
    const {docs} = await query.get();
    const page = docs.slice(0, PAGE_SIZE);
    if (!page.length) {
      return {logs: [], names: {}, cursor: null};
    }
    const rows = page.map((doc) => doc.data());
    const paths = [...new Set(rows.map((row) => row.sourcePath))];
    const accounts = [...new Set(rows.flatMap((row) =>
      [row.senderAccountId, row.recipientAccountId])
        .filter((id) => id && id !== "system"))];
    const accountRefs = accounts.map((id) => db.doc("accounts/" + id));
    const [sources, profiles] = await Promise.all([
      db.getAll(...paths.map((path) => db.doc(path))),
      accountRefs.length ? db.getAll(...accountRefs,
          {fieldMask: ["name"]}) : [],
    ]);
    const snapshots = new Map(sources.map((doc) => [doc.ref.path, doc.data()]));
    const logs = rows.map((row) => {
      const data = snapshots.get(row.sourcePath) || {};
      const recipient = row.recipientAccountId;
      const storedName = data.recipientNames?.[recipient];
      return {
        path: row.sourcePath, senderAccountId: row.senderAccountId,
        recipientAccountId: recipient, sentAtMillis: row.sentAt.toMillis(),
        delivery: row.delivery,
        channel: data.type === "reservation_cancellation" ?
          "Reservation cancellation" : SOURCES[row.sourcePath.split("/")[0]],
        recipientName: storedName && storedName !== "Unnamed entrant" ?
          storedName : null,
        message: data.message ?? null,
        failureReason: data.failureReason ?? null,
        lotteryId: data.lotteryId ?? null,
        lotteryName: data.lotteryName ?? null,
        campsiteId: data.campsiteId ?? null,
        reservationId: data.reservationId ?? null,
      };
    });
    const labels = profiles.map((doc) => [doc.id, doc.get("name")]);
    const names = Object.fromEntries(labels
        .filter(([, label]) => typeof label === "string" && label.trim())
        .map(([id, label]) => [id, label.trim()]));
    const last = page.at(-1);
    const time = last.get("sentAt");
    return {logs, names, cursor: docs.length > PAGE_SIZE ? {
      id: last.id, seconds: time.seconds, nanos: time.nanoseconds, signature,
    } : null};
  });

  const watch = (collection) => onDocumentWritten({
    document: collection + "/{id}", retry: true,
  }, async ({params: {id}}) => {
    await syncSource(db, db.collection(collection).doc(id));
    if (collection === "lotteryNotifications" &&
        /^reservation-confirmed-[a-f0-9]{64}$/.test(id)) {
      await syncSource(db, db.collection("reservationNotificationLogs")
          .doc(id.slice("reservation-confirmed-".length)));
    }
  });
  return {
    searchAdminNotificationLogs,
    indexInAppNotification: watch("lotteryNotifications"),
    indexLotteryPushNotification: watch("lotteryPushNotificationLogs"),
    indexReservationNotification: watch("reservationNotificationLogs"),
  };
}

module.exports = {INDEX, READY, SOURCES, indexRows, syncSource,
  indexedNotificationHandlers};
