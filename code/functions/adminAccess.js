// Checks admin tokens against server-written revocations.
// OpenAI Codex, admin access revocation, 2026-11-29.

/**
 * Returns the revocation marker for a Firebase Auth account.
 * @param {Object} db Firestore database.
 * @param {string} uid Verified Firebase Auth UID.
 * @return {Object} Revocation document reference.
 */
function adminRevocation(db, uid) {
  return db.collection("revokedAdmins").doc("auth_" + uid);
}

/**
 * Checks whether an admin claim still grants access.
 * @param {Object} db Firestore database.
 * @param {Object} auth Verified Firebase Auth context.
 * @param {Object=} transaction Transaction for protected writes.
 * @return {Promise<boolean>} Whether the caller can act as admin.
 */
async function hasAdminAccess(db, auth, transaction) {
  if (auth?.token.admin !== true) {
    return false;
  }
  const ref = adminRevocation(db, auth.uid);
  const marker = transaction ? await transaction.get(ref) : await ref.get();
  return !marker.exists;
}

module.exports = {adminRevocation, hasAdminAccess};
