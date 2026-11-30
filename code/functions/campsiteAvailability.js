// Checks owner edits and entrant date searches against held bookings.
// AI Citation [AI-22-Bhav]. See the team AI Documentation Google Doc.
const {createHash} = require("node:crypto");
const {onCall, HttpsError} = require("firebase-functions/v2/https");
const {FieldValue, GeoPoint, Timestamp} = require("firebase-admin/firestore");

const validTime = (time) => Number.isSafeInteger(time) &&
  time >= 0 && time < 253402300800000;
const held = (doc) => doc.get("cancelled") !== true &&
  !["cancelled", "rejected"].includes(doc.get("status"));

/** @param {Object} db Firestore database.
 * @return {Object} Callable campsite operations.
 */
module.exports = (db) => ({
  listOccupiedCampsites: onCall(async ({auth, data}) => {
    if (!auth) throw new HttpsError("unauthenticated", "Sign in to continue.");
    const {start, end} = data ?? {};
    if (!validTime(start) || !validTime(end) || start >= end) {
      throw new HttpsError("invalid-argument", "Select a valid date range.");
    }
    const bookings = await db.collection("reservation")
        .where("bookedPeriodEnd", ">", Timestamp.fromMillis(start))
        .select("bookedPeriodStart", "bookedPeriodEnd", "campsiteId",
            "cancelled", "status").get();
    const occupied = new Set();
    for (const doc of bookings.docs) {
      const arrival = doc.get("bookedPeriodStart")?.toMillis?.();
      const departure = doc.get("bookedPeriodEnd")?.toMillis?.();
      if (held(doc) && validTime(arrival) && arrival < end &&
          arrival < departure && typeof doc.get("campsiteId") === "string") {
        occupied.add(doc.get("campsiteId"));
      }
    }
    return [...occupied];
  }),

  saveCampsiteDetails: onCall(async ({auth, data}) => {
    if (!auth) throw new HttpsError("unauthenticated", "Sign in to continue.");
    const {id, name, location, description, maxOccupancy, pricePerNight,
      rules, tags, latitude, longitude, start, end, images} = data ?? {};
    if (typeof id !== "string" || !/^[1-9][0-9]{0,9}$/.test(id) ||
        typeof name !== "string" || !name.trim() ||
        typeof location !== "string" || !location.trim() ||
        typeof description !== "string" || typeof rules !== "string" ||
        !Number.isInteger(maxOccupancy) || maxOccupancy < 1 ||
        maxOccupancy > 2147483647 || !Number.isFinite(pricePerNight) ||
        pricePerNight < 0 || !Number.isFinite(latitude) ||
        Math.abs(latitude) > 90 || !Number.isFinite(longitude) ||
        Math.abs(longitude) > 180 || !validTime(start) || !validTime(end) ||
        start > end || !Array.isArray(tags) ||
        !tags.every((tag) => typeof tag === "string") ||
        !Array.isArray(images) || !images.every((img) =>
      typeof img === "string" && img.length > 0)) {
      throw new HttpsError("invalid-argument", "Invalid campsite details.");
    }
    const ownerId = "auth_" + auth.uid;
    const ref = db.collection("campsite").doc(id);
    await db.runTransaction(async (tx) => {
      const [site, revoked, account] = await tx.getAll(ref,
          db.collection("revokedCampsiteOwners").doc(ownerId),
          db.collection("accounts").doc(ownerId));
      if (!site.exists || site.get("ownerID") !== ownerId || revoked.exists ||
          !account.exists || account.get("deletionPending") === true ||
          !Array.isArray(account.get("userType")) ||
          !account.get("userType").includes("owner")) {
        throw new HttpsError("permission-denied", "Owner access required.");
      }
      const bookings = await tx.get(
          db.collection("reservation").where("campsiteId", "==", id));
      const now = Date.now();
      for (const doc of bookings.docs) {
        const arrival = doc.get("bookedPeriodStart")?.toMillis?.();
        const departure = doc.get("bookedPeriodEnd")?.toMillis?.();
        if (!held(doc) || !(departure > now) || !(arrival < departure)) {
          continue;
        }
        const guests = doc.get("numberOfGuests");
        const required = Number.isInteger(guests) && guests > 0 ?
          guests : site.get("maxOccupancy");
        if (arrival < start || departure > end || required > maxOccupancy) {
          throw new HttpsError("failed-precondition",
              "These changes would invalidate an existing reservation.");
        }
      }
      const fields = {name: name.trim(), location: location.trim(), description,
        maxOccupancy, pricePerNight, tags, rules, rulesPolicies: [],
        toggle: true, geolocation: new GeoPoint(latitude, longitude),
        bookingPeriodStart: Timestamp.fromMillis(start),
        bookingPeriodEnd: Timestamp.fromMillis(end)};
      if (images.length) {
        const existing = site.get("compressedImages");
        const previous = Array.isArray(existing) ? existing : [];
        const additions = [...new Set(images)]
            .filter((image) => !previous.includes(image));
        const combined = [...previous, ...additions];
        if (combined.reduce((sum, img) => sum +
            (typeof img === "string" ? Buffer.byteLength(img) : 0), 0) >
            700 * 1024) {
          throw new HttpsError("invalid-argument", "Photos exceed 700 KiB.");
        }
        fields.compressedImages = combined;
        for (const image of additions) {
          const digest = createHash("sha256").update(image).digest("hex");
          fields["imageUploadDates." + digest] = FieldValue.serverTimestamp();
        }
      }
      tx.update(ref, fields);
    });
    return {};
  }),
});
