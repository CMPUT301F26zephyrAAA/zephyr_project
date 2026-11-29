// Reads reservation messages sent by owners for verified administrators.
// AI Citation [AI-52] (Bhav Saluja)
// OpenAI, Codex, November 28, 2026. Implemented the admin log query.
// See Bhav's entry in the team's AI Documentation Google Doc.
const {onCall, HttpsError} = require("firebase-functions/v2/https");
const {hasAdminAccess} = require("./adminAccess");
const {FieldPath, Timestamp} = require("firebase-admin/firestore");

const PAGE_SIZE = 100;
const FIRST_TIMESTAMP = new Timestamp(-62135596800, 0);
const LAST_TIMESTAMP = new Timestamp(253402300799, 999999999);
const MESSAGE_PATH = /^reservationChat\/[^/]+\/messages\/[^/]+$/;

/**
 * Cleans an optional filter for a case-insensitive name or ID search.
 * @param {*} value Filter supplied by the caller.
 * @return {string} Search term or empty string.
 */
function searchTerm(value) {
  if (value == null) {
    return "";
  }
  if (typeof value !== "string" || value.length > 128) {
    throw new HttpsError("invalid-argument", "Invalid message log filter.");
  }
  return value.trim().toLowerCase();
}

/**
 * Reads an optional date boundary in milliseconds since the Unix epoch.
 * @param {*} value Boundary supplied by the caller.
 * @return {?Timestamp} Validated boundary, if supplied.
 */
function dateBoundary(value) {
  if (value == null) {
    return null;
  }
  if (!Number.isSafeInteger(value) || value < FIRST_TIMESTAMP.toMillis() ||
      value >= LAST_TIMESTAMP.toMillis()) {
    throw new HttpsError("invalid-argument", "Invalid message log date.");
  }
  return Timestamp.fromMillis(value);
}

/**
 * Checks a historical message against the immutable chat metadata.
 * @param {Object} message Firestore message snapshot.
 * @param {Object} chat Firestore conversation snapshot.
 * @return {?Object} Owner-to-entrant message or null.
 */
function ownerMessage(message, chat) {
  const data = message.data();
  const {ownerAccountId, entrantAccountId, campsiteId} = chat.data() || {};
  const ids = [ownerAccountId, entrantAccountId, campsiteId];
  if (ids.some((id) => typeof id !== "string" || !id.trim() ||
        id.includes("/") || id === "." || id === "..") ||
      ownerAccountId === entrantAccountId) {
    return null;
  }

  // Older chat messages can identify a sender by Firebase UID alone.
  const senderId = data.senderAccountId ??
    (typeof data.senderUid === "string" ? "auth_" + data.senderUid : null);
  if (senderId !== ownerAccountId ||
      (data.recipientAccountId ?? entrantAccountId) !== entrantAccountId ||
      (data.reservationId ?? chat.id) !== chat.id ||
      typeof data.text !== "string" || !data.text.trim() ||
      !(data.sentAt instanceof Timestamp)) {
    return null;
  }

  return {
    path: message.ref.path,
    senderId: ownerAccountId,
    recipientId: entrantAccountId,
    campsiteId,
    reservationId: chat.id,
    text: data.text,
    sentAtMillis: data.sentAt.toMillis(),
  };
}

/**
 * Reads display names once per distinct profile or campsite in the batch.
 * @param {Object} db App database.
 * @param {Array<Object>} messages Verified owner messages in the batch.
 * @return {Promise<Map<string, string>>} Display names by document path.
 */
async function displayNames(db, messages) {
  const paths = new Set();
  for (const message of messages) {
    paths.add("accounts/" + message.senderId);
    paths.add("accounts/" + message.recipientId);
    paths.add("campsite/" + message.campsiteId);
  }
  if (paths.size === 0) {
    return new Map();
  }
  const documents = await db.getAll(
      ...Array.from(paths, (path) => db.doc(path)), {fieldMask: ["name"]},
  );
  return new Map(documents.map((document) => {
    const value = document.get("name");
    return [document.ref.path, typeof value === "string" ? value.trim() : ""];
  }));
}

/**
 * Builds the admin-only log endpoint over existing reservation chats.
 * @param {Object} db App database.
 * @return {Object} Firebase callable endpoint.
 */
module.exports = (db) => {
  const listAdminMessageLogs = onCall(async (request) => {
    if (!request.auth) {
      throw new HttpsError("unauthenticated", "Sign in to view message logs.");
    }
    if (!await hasAdminAccess(db, request.auth)) {
      throw new HttpsError("permission-denied", "Admin access is required.");
    }

    const {cursor, fromMillis, untilMillis} = request.data ?? {};
    const filters = ["sender", "recipient", "campsite", "reservation"]
        .map((field) => searchTerm(request.data?.[field]));
    const from = dateBoundary(fromMillis) ?? FIRST_TIMESTAMP;
    const until = dateBoundary(untilMillis);
    if (until && from.toMillis() >= until.toMillis()) {
      throw new HttpsError("invalid-argument", "Invalid date range.");
    }

    let query = db.collectionGroup("messages")
        .where("sentAt", ">=", from)
        .orderBy("sentAt", "desc")
        .orderBy(FieldPath.documentId(), "desc");
    query = until ?
      query.where("sentAt", "<", until) :
      query.where("sentAt", "<=", LAST_TIMESTAMP);
    if (cursor != null) {
      const {path, seconds, nanoseconds} = cursor;
      const segments = typeof path === "string" ? path.split("/") : [];
      if (segments.length % 2 !== 0 || segments.some((part) => !part) ||
          segments.at(-2) !== "messages" ||
          !Number.isInteger(seconds) || seconds < FIRST_TIMESTAMP.seconds ||
          seconds > LAST_TIMESTAMP.seconds ||
          !Number.isInteger(nanoseconds) ||
          nanoseconds < 0 || nanoseconds >= 1e9) {
        throw new HttpsError("invalid-argument", "Invalid message log page.");
      }
      query = query.startAfter(
          new Timestamp(seconds, nanoseconds), db.doc(path),
      );
    }

    const snapshot = await query.select(
        "senderUid", "senderAccountId", "recipientAccountId", "reservationId",
        "text", "sentAt",
    ).limit(PAGE_SIZE + 1).get();
    const batch = snapshot.docs.slice(0, PAGE_SIZE);
    const chatPaths = new Set(batch.filter((message) =>
      MESSAGE_PATH.test(message.ref.path)).map((message) =>
      message.ref.parent.parent.path));
    const chats = new Map();
    if (chatPaths.size > 0) {
      const documents = await db.getAll(
          ...Array.from(chatPaths, (path) => db.doc(path)),
          {fieldMask: ["ownerAccountId", "entrantAccountId", "campsiteId"]},
      );
      for (const chat of documents) {
        chats.set(chat.ref.path, chat);
      }
    }

    const ownerMessages = batch.flatMap((message) => {
      const chat = chats.get(message.ref.parent.parent?.path);
      const entry = chat && ownerMessage(message, chat);
      return entry ? [entry] : [];
    });
    const names = await displayNames(db, ownerMessages);
    const logs = ownerMessages.map((entry) => ({
      ...entry,
      senderName: names.get("accounts/" + entry.senderId) || "",
      recipientName: names.get("accounts/" + entry.recipientId) || "",
      campsiteName: names.get("campsite/" + entry.campsiteId) || "",
    })).filter((entry) => {
      const fields = [
        [entry.senderName, entry.senderId],
        [entry.recipientName, entry.recipientId],
        [entry.campsiteName, entry.campsiteId], [entry.reservationId],
      ];
      return filters.every((term, index) =>
        fields[index].some((value) => value.toLowerCase().includes(term)),
      );
    });

    let nextCursor = null;
    if (snapshot.size > PAGE_SIZE) {
      const last = batch[batch.length - 1];
      const {seconds, nanoseconds} = last.get("sentAt");
      nextCursor = {path: last.ref.path, seconds, nanoseconds};
    }
    return {logs, nextCursor};
  });

  return {listAdminMessageLogs};
};
