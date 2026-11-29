// Lottery notification callables for verified accounts and campsite owners.
// AI Citation [AI-39]
// OpenAI, Codex, US 02.10.01 waitlist notifications, 2026-11-27.
// Generated the delivery and authorization code.
// See the team's AI documentation.
// Hiral - [AI-10] OpenAI ChatGPT Add admin owner removal flow
const {onCall, HttpsError} = require("firebase-functions/v2/https");
const {onDocumentUpdated} = require("firebase-functions/v2/firestore");
const {error: logError} = require("firebase-functions/logger");
const {FieldValue} = require("firebase-admin/firestore");
const {createHash} = require("node:crypto");
const {reservationConfirmation} = require("./reservationConfirmation");

const MAX_MESSAGE_LENGTH = 2000;
const WAITLIST_CHANGED = "The waitlist changed. Reload and try again.";
const DELIVERY_FAILED = "Delivery could not be completed. Try again.";

/**
 * Creates the notification endpoints using the application's Firestore.
 * @param {Object} db Firestore database.
 * @return {Object} Callable notification endpoints.
 */
function lotteryNotifications(db) {
  const accounts = db.collection("accounts");
  const notifications = db.collection("lotteryNotifications");
  const reservations = db.collection("reservation");

  /**
   * Verifies the caller against their Firebase Auth profile.
   * @param {Object} request Callable request.
   * @param {Object} reader Firestore or its current transaction.
   * @return {Promise<Object>} Verified account snapshot.
   */
  async function verifyAccount(request, reader) {
    if (!request.auth) {
      throw new HttpsError("unauthenticated", "Firebase sign-in is required.");
    }
    const accountId = (request.data || {}).accountId;
    if (!validId(accountId)) {
      throw new HttpsError("invalid-argument", "Invalid account.");
    }
    if (accountId !== "auth_" + request.auth.uid) {
      throw new HttpsError("permission-denied", "This profile is not yours.");
    }
    const account = (await reader.getAll(accounts.doc(accountId)))[0];
    if (!account.exists || account.get("deletionPending") === true) {
      throw new HttpsError("permission-denied", "This account is unavailable.");
    }
    return account;
  }

  /**
   * Checks current ownership on the write-protected lottery and campsite.
   * @param {Object} reader Firestore or its current transaction.
   * @param {string} lotteryId Lottery selected by the owner.
   * @param {string} ownerId Verified caller account ID.
   * @return {Promise<Object>} Current lottery snapshot.
   */
  async function verifyLotteryOwner(reader, lotteryId, ownerId) {
    if (!validId(lotteryId)) {
      throw new HttpsError("invalid-argument", "Invalid lottery.");
    }
    const [lottery] = await reader.getAll(
        db.collection("lottery").doc(lotteryId),
    );
    const campsiteId = lottery.get("campsiteId");
    if (!validId(campsiteId)) {
      throw new HttpsError(
          "permission-denied", "This lottery is unavailable for notifications.",
      );
    }
    const [campsite, revoked] = await reader.getAll(
        db.collection("campsite").doc(campsiteId),
        db.collection("revokedCampsiteOwners").doc(ownerId),
    );
    if (campsite.get("ownerID") !== ownerId || revoked.exists) {
      throw new HttpsError(
          "permission-denied", "Only the campsite owner can notify entrants.",
      );
    }
    return lottery;
  }

  /**
   * Loads existing account records for the lottery's current waitlist.
   * @param {Object} lottery Lottery snapshot.
   * @param {Object} transaction Current read or send transaction.
   * @return {Promise<Array<Object>>} Current waitlisted accounts.
   */
  async function waitlistAccounts(lottery, transaction) {
    const waitingList = db.collection("waitingList")
        .where("lotteryId", "==", lottery.id);
    const registrations = await transaction.get(waitingList);
    const refs = registrations.docs.flatMap((document) => {
      const accountId = document.get("accountId");
      const status = document.get("drawStatus");
      const stillWaiting = status === undefined || status === null ||
        status === "WAITING" || status === "BACKUP";
      if (!validId(accountId) || !accountId.startsWith("auth_") ||
          document.id !== `${lottery.id}_${accountId}` ||
          !stillWaiting) {
        return [];
      }
      return [accounts.doc(accountId)];
    });
    if (refs.length === 0) {
      return [];
    }
    const profiles = await transaction.getAll(...refs);
    return profiles.filter((profile) =>
      profile.exists && profile.get("deletionPending") !== true,
    );
  }

  const listLotteryNotificationRecipients = onCall((request) =>
    db.runTransaction(
        async (transaction) => {
          const owner = await verifyAccount(request, transaction);
          const lottery = await verifyLotteryOwner(
              transaction, request.data.lotteryId, owner.id,
          );
          const recipients = await waitlistAccounts(lottery, transaction);
          return recipients.map((profile) => ({
            accountId: profile.id,
            name: recipientDisplayName(profile),
          }));
        }, {readOnly: true},
    ),
  );

  /**
   * Returns every current lottery registration with the entrant's display name.
   *
   * The caller must own the selected lottery. Account profiles remain private:
   * this callable returns only the name needed for the owner waitlist screen.
   */
  const getOwnerLotteryWaitlist = onCall((request) =>
    db.runTransaction(
        async (transaction) => {
          if (!request.auth) {
            throw new HttpsError(
                "unauthenticated", "Firebase sign-in is required.",
            );
          }
          const ownerId = "auth_" + request.auth.uid;
          const [owner] = await transaction.getAll(accounts.doc(ownerId));
          if (!owner.exists || owner.get("deletionPending") === true) {
            throw new HttpsError(
                "permission-denied", "This account is unavailable.",
            );
          }
          const lottery = await verifyLotteryOwner(
              transaction, (request.data || {}).lotteryId, ownerId,
          );
          const registrations = await transaction.get(
              db.collection("waitingList").where("lotteryId", "==", lottery.id),
          );
          const rows = registrations.docs.flatMap((registration) => {
            const entry = registration.data();
            const accountId = entry.accountId;
            const joinedAt = entry.joinedAt;
            if (!validId(accountId) ||
                registration.id !== `${lottery.id}_${accountId}` ||
                !Number.isFinite(joinedAt)) {
              return [];
            }
            return [{registration, entry, accountId, joinedAt}];
          });
          const profiles = rows.length === 0 ? [] : await transaction.getAll(
              ...rows.map((row) => accounts.doc(row.accountId)),
          );
          const existingProfiles = profiles.filter((profile) => profile.exists);
          const names = new Map(existingProfiles.map(
              (profile) => [profile.id, recipientDisplayName(profile)],
          ));

          return rows.map((row) => ({
            id: row.registration.id,
            name: names.get(row.accountId) ||
              (typeof row.entry.name === "string" ? row.entry.name.trim() : ""),
            lotteryId: lottery.id,
            accountId: row.accountId,
            joinedAt: row.joinedAt,
            drawStatus: typeof row.entry.drawStatus === "string" ?
              row.entry.drawStatus : "WAITING",
            backupPosition: Number.isInteger(row.entry.backupPosition) ?
              row.entry.backupPosition : 0,
          })).sort((left, right) => left.joinedAt - right.joinedAt);
        }, {readOnly: true},
    ),
  );

  /**
   * Copies a changed profile name into its waitlist rows. The owner screen
   * observes those rows, so a name change produces the same live refresh as
   * a join, withdrawal, or draw-status update without granting profile reads.
   */
  const syncWaitlistDisplayName = onDocumentUpdated(
      "accounts/{accountId}",
      async (event) => {
        const before = event.data.before;
        const after = event.data.after;
        const oldName = recipientDisplayName(before);
        const newName = recipientDisplayName(after);
        if (oldName === newName) {
          return;
        }

        const registrations = await db.collection("waitingList")
            .where("accountId", "==", event.params.accountId)
            .get();
        let batch = db.batch();
        let updates = 0;
        for (const registration of registrations.docs) {
          if (registration.get("name") === newName) {
            continue;
          }
          batch.update(registration.ref, {name: newName});
          updates++;
          if (updates === 500) {
            await batch.commit();
            batch = db.batch();
            updates = 0;
          }
        }
        if (updates > 0) {
          await batch.commit();
        }
      },
  );

  const sendLotteryNotification = onCall(async (request) => {
    if (!request.auth) {
      throw new HttpsError("unauthenticated", "Firebase sign-in is required.");
    }
    const data = request.data || {};
    const message = typeof data.message === "string" ? data.message.trim() : "";
    const selected = data.recipientIds;
    if (!message || message.length > MAX_MESSAGE_LENGTH ||
        typeof data.allEntrants !== "boolean" || !Array.isArray(selected) ||
        (data.allEntrants ? selected.length !== 0 : selected.length === 0) ||
        !selected.every(validId) || typeof data.requestId !== "string" ||
        !/^[0-9a-f-]{36}$/.test(data.requestId)) {
      throw new HttpsError(
          "invalid-argument", "Enter a message and choose recipients.",
      );
    }

    // AI Citation [AI-41]
    // OpenAI, Codex, US 02.10.02, 2026-11-27. Generated failed-send history.
    // See Bhav's entry in the team's AI Documentation Google Doc.
    const selectedIds = new Set(selected);
    const selectionKey = createHash("sha256")
        .update(JSON.stringify([...selectedIds].sort())).digest("hex");

    const saveAttempt = async (transaction, recovering = false) => {
      const owner = await verifyAccount(request, transaction);
      const lottery = await verifyLotteryOwner(
          transaction, data.lotteryId, owner.id,
      );
      const notificationId = createHash("sha256")
          .update(JSON.stringify([owner.id, data.requestId])).digest("hex");
      const notification = notifications.doc(notificationId);
      // Keep the failed attempt when an older app retries with the same ID.
      const failure = notifications.doc(notificationId + "-failed");
      const [committed, failed] = await transaction.getAll(
          notification, failure,
      );
      const existing = committed.exists ? committed : failed;
      if (existing.exists) {
        const saved = existing.data();
        const sameSelection = data.allEntrants || (saved.failureReason ?
          saved.selectionKey === selectionKey :
          sameRecipients(saved.intendedRecipientIds, selected));
        if (saved.lotteryId !== lottery.id || saved.message !== message ||
            saved.allEntrants !== data.allEntrants ||
            !sameSelection) {
          throw new HttpsError(
              "already-exists", "This send ID was used for another message.",
          );
        }
        if (committed.exists || recovering) {
          return saved;
        }
      }

      const waitlist = recovering ? [] :
        await waitlistAccounts(lottery, transaction);
      const intended = data.allEntrants ? waitlist : waitlist.filter(
          (profile) => selectedIds.has(profile.id),
      );
      const waitlistChanged = intended.length === 0 ||
        (!data.allEntrants && intended.length !== selectedIds.size);
      const failureReason = recovering ? DELIVERY_FAILED :
        (waitlistChanged ? WAITLIST_CHANGED : null);
      if (failureReason && failed.exists) {
        return failed.data();
      }
      const enabled = failureReason ? [] :
        intended.filter(notificationsEnabled);
      const lotteryName = lottery.get("lotteryName");
      const record = {
        lotteryId: lottery.id,
        lotteryName: typeof lotteryName === "string" && lotteryName.trim() ?
          lotteryName.trim() : "Campsite lottery",
        campsiteId: lottery.get("campsiteId"),
        senderAccountId: owner.id,
        message,
        allEntrants: data.allEntrants,
        intendedRecipientIds: intended.map((profile) => profile.id),
        // AI Citation [AI-42]
        // OpenAI, Codex, US 02.10.02, 2026-11-27. Saved names at send time.
        // See Bhav's entry in the team's AI Documentation Google Doc.
        recipientNames: Object.fromEntries(intended.map((profile) => [
          profile.id, recipientDisplayName(profile) || "Unnamed entrant",
        ])),
        deliveredRecipientIds: enabled.map((profile) => profile.id),
        sentAt: FieldValue.serverTimestamp(),
        ...(failureReason ? {failureReason, selectionKey} : {}),
      };
      transaction.create(failureReason ? failure : notification, record);
      return record;
    };

    let attempt;
    try {
      attempt = await db.runTransaction((transaction) =>
        saveAttempt(transaction),
      );
    } catch (error) {
      if (error instanceof HttpsError) {
        throw error;
      }
      logError("Notification send transaction failed.", {code: error.code});
      // Check the same ID because the commit may have succeeded.
      attempt = await db.runTransaction(
          (transaction) => saveAttempt(transaction, true),
      );
    }
    if (attempt.failureReason) {
      throw new HttpsError("failed-precondition", attempt.failureReason, {
        recordedFailure: true,
      });
    }
    return deliveryCounts(attempt);
  });

  const listReceivedLotteryNotifications = onCall((request) =>
    db.runTransaction(
        async (transaction) => {
          const account = await verifyAccount(request, transaction);
          if (!notificationsEnabled(account)) {
            return [];
          }
          // AI Citation [AI-54]
          // OpenAI, Codex, US 01.05.01, 2026-11-28. Refreshes a tapped receipt.
          // See Bhav's entry in the team AI Documentation Google Doc.
          const notificationId = request.data.notificationId;
          let received;
          if (notificationId === undefined) {
            const inbox = await transaction.get(notifications.where(
                "deliveredRecipientIds", "array-contains", account.id,
            ));
            received = inbox.docs;
          } else {
            if (!validId(notificationId)) {
              throw new HttpsError("invalid-argument", "Invalid notification.");
            }
            const notice = await transaction.get(
                notifications.doc(notificationId),
            );
            const recipients = notice.get("deliveredRecipientIds");
            if (!Array.isArray(recipients) ||
                !recipients.includes(account.id)) {
              return [];
            }
            received = [notice];
          }
          const isConfirmation = (document) =>
            document.get("type") === "reservation_confirmation";
          const reservationIds = [...new Set(received
              .filter(isConfirmation)
              .map((document) => document.get("reservationId"))
              .filter(validId))];
          const bookings = reservationIds.length ? await transaction.getAll(
              ...reservationIds.map((id) => reservations.doc(id)),
          ) : [];
          const confirmations = new Map(bookings
              .filter((booking) => booking.get("accountId") === account.id)
              .map((booking) => [
                booking.id, reservationConfirmation(booking),
              ]));
          return received.flatMap((document) => {
            const notification = {
              id: document.id,
              lotteryName: document.get("lotteryName"),
              message: document.get("message"),
              sentAtMillis: document.get("sentAt").toMillis(),
            };
            if (isConfirmation(document)) {
              const reservationId = document.get("reservationId");
              const confirmation = confirmations.get(reservationId);
              return confirmation ? [{...notification, confirmation}] : [];
            }
            return [notification];
          }).sort((first, second) => second.sentAtMillis - first.sentAtMillis);
        }, {readOnly: true},
    ),
  );

  // AI Citation [AI-40]
  // OpenAI, Codex, US 02.10.02, 2026-11-27. Generated history reads.
  // See Bhav's entry in the team's AI Documentation Google Doc.
  const listSentLotteryNotifications = onCall((request) =>
    db.runTransaction(async (transaction) => {
      const owner = await verifyHistoryOwner(request, transaction);
      const sent = await transaction.get(notifications.where(
          "senderAccountId", "==", owner.id,
      ));
      return sent.docs.sort((first, second) => {
        const firstTime = first.get("sentAt");
        const secondTime = second.get("sentAt");
        return secondTime.seconds - firstTime.seconds ||
          secondTime.nanoseconds - firstTime.nanoseconds;
      }).map(sentNotificationSummary);
    }, {readOnly: true}),
  );

  const getSentLotteryNotification = onCall((request) =>
    db.runTransaction(async (transaction) => {
      const owner = await verifyHistoryOwner(request, transaction);
      const notificationId = request.data.notificationId;
      if (!validId(notificationId)) {
        throw new HttpsError("invalid-argument", "Invalid notification.");
      }
      const notification = await transaction.get(
          notifications.doc(notificationId),
      );
      if (notification.get("senderAccountId") !== owner.id) {
        throw new HttpsError("not-found", "Notification unavailable.");
      }

      const intended = notification.get("intendedRecipientIds");
      const delivered = new Set(notification.get("deliveredRecipientIds"));
      // AI Citation [AI-42]
      // OpenAI, Codex, US 02.10.02, 2026-11-27. Kept legacy name lookup.
      // See Bhav's entry in the team's AI Documentation Google Doc.
      const names = new Map(
          Object.entries(notification.get("recipientNames") || {}).filter(
              ([, value]) => typeof value === "string" && value.trim(),
          ),
      );
      const missing = intended.filter((id) => !names.has(id));
      if (missing.length > 0) {
        const profiles = await transaction.getAll(
            ...missing.map((id) => accounts.doc(id)),
        );
        for (const profile of profiles) {
          names.set(profile.id, recipientDisplayName(profile));
        }
      }
      const recipients = intended.map((id) => ({
        name: names.get(id) || "Unnamed entrant",
        delivered: delivered.has(id),
      }));
      return {...sentNotificationSummary(notification), recipients};
    }, {readOnly: true}),
  );

  /**
   * Verifies the caller's account and owner role before reading history.
   * @param {Object} request Callable request.
   * @param {Object} transaction Current read transaction.
   * @return {Promise<Object>} Verified owner profile.
   */
  async function verifyHistoryOwner(request, transaction) {
    const account = await verifyAccount(request, transaction);
    const roles = account.get("userType");
    const revoked = await transaction.get(
        db.collection("revokedCampsiteOwners").doc(account.id),
    );
    if (!Array.isArray(roles) || !roles.includes("owner") || revoked.exists) {
      throw new HttpsError("permission-denied", "Owner access is required.");
    }
    return account;
  }

  return {
    listLotteryNotificationRecipients,
    getOwnerLotteryWaitlist,
    syncWaitlistDisplayName,
    sendLotteryNotification,
    listReceivedLotteryNotifications,
    listSentLotteryNotifications,
    getSentLotteryNotification,
  };
}

/**
 * Builds a history row from the record saved by the owner send transaction.
 * @param {Object} notification Saved notification snapshot.
 * @return {Object} Message, lottery, timestamp and delivery counts.
 */
function sentNotificationSummary(notification) {
  const record = notification.data();
  return {
    id: notification.id,
    lotteryName: record.lotteryName,
    message: record.message,
    sentAtMillis: record.sentAt.toMillis(),
    ...(record.failureReason ? {failureReason: record.failureReason} : {}),
    ...deliveryCounts(record),
  };
}

/**
 * Validates a Firestore document ID used by the notifications feature.
 * @param {*} value Candidate ID.
 * @return {boolean} Whether the value is a supported document ID.
 */
function validId(value) {
  return typeof value === "string" && value.trim() !== "" &&
    Buffer.byteLength(value, "utf8") <= 128 && !value.includes("/") &&
    value !== "." && value !== ".." && !/^__.*__$/.test(value);
}

/**
 * Compares an individual send's saved and requested recipients.
 * @param {Array<string>} saved Previously stored recipient IDs.
 * @param {Array<string>} selected Requested recipient IDs.
 * @return {boolean} Whether the selections match.
 */
function sameRecipients(saved, selected) {
  const requestedIds = new Set(selected);
  return saved.length === requestedIds.size &&
    saved.every((id) => requestedIds.has(id));
}

/**
 * Reads the display name from a recipient profile, if set.
 * @param {Object} profile Recipient account snapshot.
 * @return {string} Trimmed name or an empty string.
 */
function recipientDisplayName(profile) {
  const displayName = profile.get("name");
  return typeof displayName === "string" ? displayName.trim() : "";
}

/**
 * Reads the preference, defaulting to enabled when unset.
 * @param {Object} account Recipient account snapshot.
 * @return {boolean} Whether the account accepts notifications.
 */
function notificationsEnabled(account) {
  const preference = account.get("notificationsEnabled");
  return preference === undefined || preference === null ||
    preference === true;
}

/**
 * Summarizes the result without returning other accounts' preferences.
 * @param {Object} record Saved notification data.
 * @return {Object} Intended and delivered recipient counts.
 */
function deliveryCounts(record) {
  return {
    intended: record.intendedRecipientIds.length,
    delivered: record.deliveredRecipientIds.length,
  };
}

module.exports = lotteryNotifications;
module.exports.notificationsEnabled = notificationsEnabled;
