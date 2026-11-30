// [AI-12] OpenAI, ChatGPT, Implement Uploaded Images Gallery
// Handles authorized removal and audit logging for uploaded images.
const {createHash} = require("node:crypto");
const {onCall, HttpsError} = require("firebase-functions/v2/https");
const {hasAdminAccess} = require("./adminAccess");
const {FieldValue} = require("firebase-admin/firestore");
const {getStorage} = require("firebase-admin/storage");
const logger = require("firebase-functions/logger");

/**
 * @param {string} value Text to hash.
 * @return {string} SHA-256 identifier.
 */
function hash(value) {
  return createHash("sha256").update(value, "utf8").digest("hex");
}

/**
 * Resolves only Storage references owned by the selected record.
 * @param {string} value Saved image reference.
 * @param {string} bucket Firebase bucket name.
 * @param {string} folder Expected parent folder.
 * @return {string} Object path.
 */
function objectPath(value, bucket, folder) {
  let path = value.replace(/^\//, "");
  if (value.startsWith("gs://") || value.startsWith("https://")) {
    const url = new URL(value);
    if (url.protocol === "gs:" && url.hostname === bucket) {
      path = decodeURIComponent(url.pathname.slice(1));
    } else {
      const prefix = "/v0/b/" + bucket + "/o/";
      path = url.hostname === "firebasestorage.googleapis.com" &&
        url.pathname.startsWith(prefix) ?
        decodeURIComponent(url.pathname.slice(prefix.length)) : "";
    }
  }
  if (!path.startsWith(folder + "/") ||
      !/^[A-Za-z0-9_.-]+$/.test(path.slice(folder.length + 1)) ||
      [".", ".."].includes(path.slice(folder.length + 1))) {
    throw new HttpsError(
        "failed-precondition", "This image uses an unmanaged storage path.");
  }
  return path;
}

/**
 * Finds the selected image and prepares targeted reference updates.
 * @param {Object} record Current Firestore document fields.
 * @param {Object} image Selection supplied by the browser.
 * @return {Object} Matching value and targeted updates.
 */
function selection(record, {type, digest, compressed}) {
  const matches = (item) => typeof item === "string" && item !== "" &&
    hash(item) === digest;
  const fields = {};
  let value;
  if (type === "profile") {
    const field = compressed ? "compressedImage" : "imagePath";
    if (matches(record[field])) {
      value = record[field];
      fields[field] = "";
      // AI Citation [AI-22-Bhav]. See the team AI Documentation Google Doc.
      if (compressed || !record.compressedImage) {
        fields.imageUploadedAt = FieldValue.delete();
      }
    }
  } else if (compressed) {
    const images = Array.isArray(record.compressedImages) ?
      record.compressedImages : [];
    value = images.find(matches);
    if (value) {
      fields.compressedImages = images.filter((item) => !matches(item));
      if (record.imageUploadDates?.[digest]) {
        fields["imageUploadDates." + digest] = FieldValue.delete();
      }
    }
  } else {
    const images = Array.isArray(record.promoImagePaths) ?
      record.promoImagePaths : [];
    value = matches(record.imagePath) ? record.imagePath : images.find(matches);
    if (matches(record.imagePath)) fields.imagePath = "";
    if (images.some(matches)) {
      fields.promoImagePaths = images.filter((item) => !matches(item));
    }
  }
  return {value, fields};
}

/**
 * Builds the callable for administrator image removal.
 * @param {FirebaseFirestore.Firestore} db Firestore instance.
 * @param {Function} storageBucket Resolves the app's image bucket.
 * @return {Object} Exports for the Functions entry point.
 */
module.exports = (db, storageBucket = () => getStorage().bucket()) => ({
  moderateUploadedImage: onCall(async ({auth, data}) => {
    if (!auth) {
      throw new HttpsError("unauthenticated", "Sign in to continue.");
    }
    if (!await hasAdminAccess(db, auth)) {
      throw new HttpsError(
          "permission-denied", "Administrator access required.");
    }
    const {ownerId, type, compressed, digest, generation} = data ?? {};
    if (!["profile", "campsite"].includes(type) ||
        typeof ownerId !== "string" || !/^[^/]{1,128}$/.test(ownerId) ||
        [".", ".."].includes(ownerId) || /^__.*__$/.test(ownerId) ||
        typeof compressed !== "boolean" ||
        typeof digest !== "string" || !/^[a-f0-9]{64}$/.test(digest)) {
      throw new HttpsError("invalid-argument", "Invalid image selection.");
    }
    if (!compressed && (typeof generation !== "string" ||
        !/^[1-9][0-9]*$/.test(generation))) {
      throw new HttpsError("invalid-argument",
          "Reopen the image in an updated app to select its version.");
    }
    const profile = type === "profile";
    const parents = db.collection(profile ? "accounts" : "campsite");
    const parent = parents.doc(ownerId);
    const adminId = auth.uid;
    const imageId = hash(JSON.stringify([type, ownerId, compressed, digest]));
    const audit = db.collection("imageModeration").doc(imageId);
    const bucket = compressed ? null : storageBucket();
    const target = {type, digest, compressed};
    const operation = await db.runTransaction(async (transaction) => {
      const [doc, previous] = await transaction.getAll(parent, audit);
      const {value, fields} = selection(doc.data() ?? {}, target);
      if (!value) {
        if (previous.get("status") === "REMOVED" &&
            (compressed || previous.get("generation") === generation)) {
          return null;
        }
        throw new HttpsError("not-found", "This image is no longer available.");
      }
      const path = bucket ? objectPath(
          value, bucket.name, (profile ? "profile_images/" : "campsites/") +
          ownerId,
      ) : null;
      const pending = previous.get("status") === "PENDING";
      const previousAttempt = previous.get("attempt");
      if (bucket && pending && previous.get("generation") === generation) {
        return {path, generation, attempt: previousAttempt};
      }
      if (bucket) {
        const file = bucket.file(path);
        const [metadata] = await file.getMetadata().catch((error) => {
          if (Number(error.code) !== 404) throw error;
          throw new HttpsError(
              "not-found", "This image is no longer available.");
        });
        if (metadata.generation !== generation) {
          throw new HttpsError("failed-precondition",
              "Image replaced. Reopen it to select the new version.");
        }
        if (pending) {
          transaction.update(audit.collection("attempts").doc(previousAttempt),
              {
                status: "SUPERSEDED",
                supersededAt: FieldValue.serverTimestamp(),
              });
        }
      }
      const attempt = audit.collection("attempts").doc();
      const record = {
        imageId, adminId, ownerId, type, attempt: attempt.id,
        status: bucket ? "PENDING" : "REMOVED",
        ...(bucket ? {generation} : {}),
        requestedAt: FieldValue.serverTimestamp(),
        removedAt: bucket ? null : FieldValue.serverTimestamp(),
      };
      transaction.set(audit, record);
      transaction.set(attempt, record);
      if (!bucket) transaction.update(parent, fields);
      return bucket ?
        {path, generation, attempt: attempt.id} : null;
    });
    if (!operation) return {};
    try {
      await bucket.file(operation.path).delete({
        ifGenerationMatch: operation.generation,
        ignoreNotFound: true,
      });
    } catch (error) {
      if (Number(error.code) === 412) {
        await db.runTransaction(async (transaction) => {
          const current = await transaction.get(audit);
          if (current.get("status") !== "PENDING" ||
              current.get("attempt") !== operation.attempt) return;
          const superseded = {
            status: "SUPERSEDED",
            supersededAt: FieldValue.serverTimestamp(),
          };
          transaction.update(audit, superseded);
          const attemptRef = audit.collection("attempts")
              .doc(operation.attempt);
          transaction.update(attemptRef,
              superseded);
        });
        throw new HttpsError("failed-precondition",
            "Image replaced. Reopen it to select the new version.");
      }
      logger.error("Image removal could not delete Storage object.", {
        imageId, error,
      });
      throw new HttpsError("unavailable", "Image removal pending. Try again.");
    }
    await db.runTransaction(async (transaction) => {
      const [doc, current] = await transaction.getAll(parent, audit);
      if (current.get("status") !== "PENDING" ||
          current.get("attempt") !== operation.attempt) return;
      const {fields} = selection(doc.data() ?? {}, target);
      if (Object.keys(fields).length) transaction.update(parent, fields);
      const complete = {
        status: "REMOVED",
        removedAt: FieldValue.serverTimestamp(),
      };
      transaction.update(audit, complete);
      transaction.update(audit.collection("attempts").doc(operation.attempt),
          complete);
    });
    return {};
  }),
});

module.exports.objectPath = objectPath;
