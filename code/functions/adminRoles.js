// Hiral - [AI-16] OpenAI ChatGPT Implement admin assigning roles functionality
// Manages administrator access in Firebase Auth and Firestore.
// OpenAI Codex, administrator role management, 2026-11-29.
const {getAuth} = require("firebase-admin/auth");
const {onCall, HttpsError} = require("firebase-functions/v2/https");
const logger = require("firebase-functions/logger");
const {adminRevocation, hasAdminAccess} = require("./adminAccess");

/**
 * Builds the administrator role management callable.
 * @param {FirebaseFirestore.Firestore} db App database.
 * @param {Object} auth Firebase Auth Admin SDK.
 * @return {Function} Callable to list or change administrator roles.
 */
module.exports = (db, auth = getAuth()) => onCall(
    // Serialize claim updates made through this endpoint.
    {maxInstances: 1, concurrency: 1},
    async (request) => {
      const caller = request.auth;
      if (!caller) {
        throw new HttpsError("unauthenticated", "Sign in to continue.");
      }
      if (!await hasAdminAccess(db, caller)) {
        throw new HttpsError("permission-denied", "Admin access required.");
      }
      const callerUser = await auth.getUser(caller.uid);
      if (callerUser.disabled || callerUser.customClaims?.admin !== true) {
        throw new HttpsError("permission-denied", "Admin access required.");
      }

      const data = request.data ?? {};
      if (Object.keys(data).length === 0) {
        // Some existing Auth administrators predate the saved profile role.
        const ids = [];
        let pageToken;
        do {
          const page = await auth.listUsers(1000, pageToken);
          for (const user of page.users) {
            if (user.customClaims?.admin === true) {
              ids.push("auth_" + user.uid);
            }
          }
          pageToken = page.pageToken;
        } while (pageToken);
        return ids;
      }

      const {accountId, enabled} = data;
      if (typeof accountId !== "string" ||
          !/^auth_[^/]{1,128}$/.test(accountId) ||
          typeof enabled !== "boolean") {
        throw new HttpsError(
            "invalid-argument", "Select a profile linked to Firebase Auth.");
      }

      const uid = accountId.slice("auth_".length);
      if (uid === caller.uid) {
        throw new HttpsError(
            "failed-precondition", "You cannot change your own admin role.",
        );
      }

      const revocation = adminRevocation(db, uid);
      const profile = db.collection("accounts").doc(accountId);
      const existing = await profile.get();
      if (!existing.exists || existing.get("deletionPending") === true) {
        throw new HttpsError("not-found", "This profile is unavailable.");
      }

      let target;
      try {
        target = await auth.getUser(uid);
      } catch (error) {
        if (error.code === "auth/user-not-found") {
          throw new HttpsError(
              "failed-precondition", "Auth account not found.");
        }
        throw error;
      }

      const previousClaims = target.customClaims ?? {};
      const claims = {...previousClaims};
      if (enabled) {
        claims.admin = true;
      } else {
        delete claims.admin;
      }
      const updateClaim = previousClaims.admin !== claims.admin;
      if (updateClaim) {
        await auth.setCustomUserClaims(uid, claims);
      }

      try {
        await db.runTransaction(async (transaction) => {
          const current = await transaction.get(profile);
          if (!current.exists || current.get("deletionPending") === true) {
            throw new HttpsError("not-found", "This profile is unavailable.");
          }
          const stored = current.get("userType");
          const roles = Array.isArray(stored) ?
            stored.filter((role) =>
              typeof role === "string" && role !== "admin") :
            stored === "entrant" || stored === "owner" ?
              [stored] : ["entrant", "owner"];
          if (enabled) {
            roles.push("admin");
          }
          transaction.update(profile, {userType: roles});
          if (enabled) {
            transaction.delete(revocation);
          } else {
            transaction.set(revocation, {revoked: true});
          }
        });
      } catch (error) {
        if (updateClaim) {
          try {
            await auth.setCustomUserClaims(uid, previousClaims);
          } catch (restoreError) {
            logger.error("Unable to restore the previous admin claim.", {
              accountId, restoreError,
            });
            throw new HttpsError(
                "unavailable", "Role update incomplete. Retry the same action.",
            );
          }
        }
        throw error;
      }

      return {enabled};
    },
);
