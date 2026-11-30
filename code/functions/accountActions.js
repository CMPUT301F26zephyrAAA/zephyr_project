// Verified profile access, lottery declines, and campsite feedback.
// AI Citation [AI-01-Bhav] (Bhav Saluja). OpenAI, Codex, 2026-11-27.
// See the team AI Documentation.
// Hiral - [AI-11] OpenAI, ChatGPT, Add admin review removal.
// Hiral - [AI-10] OpenAI ChatGPT Add admin owner removal flow
const {onCall, HttpsError} = require("firebase-functions/v2/https");
const {hasAdminAccess} = require("./adminAccess");
const {FieldValue, Timestamp} = require("firebase-admin/firestore");
const {getStorage} = require("firebase-admin/storage");
const logger = require("firebase-functions/logger");
const {usesLotteryOffer} = require("./sharedLotteries");
const {notificationsEnabled} = require("./lotteryNotifications");
const {objectPath} = require("./imageModeration");

const MAX_REJECTION_REASON_LENGTH = 500;

/**
 * Builds the authenticated account endpoints used by the Android app.
 * @param {FirebaseFirestore.Firestore} db App database.
 * @return {Object} Firebase callable endpoints.
 */
module.exports = (db) => {
  const accounts = db.collection("accounts");
  const reservations = db.collection("reservation");
  const campsites = db.collection("campsite");
  const lotteries = db.collection("lottery");
  const waitlist = db.collection("waitingList");
  const results = db.collection("lotteryDrawResults");
  const revokedOwners = db.collection("revokedCampsiteOwners");
  const notifications = db.collection("lotteryNotifications");

  /**
   * Normalizes the legacy reservation records that did not save a status.
   * @param {*} status Stored status value.
   * @param {*} cancelled Stored cancellation flag.
   * @return {string} Reservation state shown to an owner.
   */
  function reservationStatus(status, cancelled) {
    if (status === "rejected") {
      return status;
    }
    if (cancelled === true || status === "cancelled") {
      return "cancelled";
    }
    if (status === "pending") {
      return status;
    }
    return "confirmed";
  }

  /**
   * Creates the concise entrant inbox message for a rejected reservation.
   * @param {string} campsiteName Saved campsite display name.
   * @param {string} status State before the owner rejected the item.
   * @param {string} reason Optional owner-provided explanation.
   * @return {string} Notification message.
   */
  function rejectionMessage(campsiteName, status, reason) {
    const subject = status === "pending" ?
      "reservation request" : "reservation";
    const site = campsiteName.trim() || "the campsite";
    const detail = reason ? ` Reason: ${reason}` : "";
    return `Your ${subject} for ${site} has been rejected.${detail}`;
  }

  /**
   * Validates a Firestore document ID supplied by the caller.
   * @param {*} value Untrusted document identifier.
   * @return {string} Valid Firestore document ID.
   */
  function id(value) {
    if (
      typeof value !== "string" ||
      !/^[^/]{1,128}$/.test(value) ||
      !value.trim() ||
      value === "." ||
      value === ".."
    ) {
      throw new HttpsError("invalid-argument", "Invalid record ID.");
    }
    return value;
  }

  /**
   * Requires Firebase identity before passing a request to its handler.
   * @param {Function} handler Callable implementation.
   * @return {Function} Firebase callable requiring an authenticated caller.
   */
  function authenticated(handler) {
    return onCall((request) => {
      if (!request.auth) {
        throw new HttpsError("unauthenticated", "Sign in to continue.");
      }
      return handler(request.data ?? {}, request.auth);
    });
  }

  /**
   * Requires the caller to own the requested profile.
   * @param {Object} auth Verified Firebase Auth context.
   * @param {string} accountId Profile being acted on.
   */
  function verify(auth, accountId) {
    if (accountId !== "auth_" + auth.uid) {
      throw new HttpsError(
          "permission-denied",
          "This profile belongs to another account.",
      );
    }
  }

  // OpenAI Codex, US 03.07.01 owner revocation, 2026-11-28.
  /**
   * Cancels active bookings and lotteries in the revocation transaction.
   * @param {Object} transaction Firestore revocation transaction.
   * @param {Object[]} sites Saved campsites owned by the revoked account.
   * @param {string} adminId Administrator performing the revocation.
   */
  async function cancelOwnerActivity(transaction, sites, adminId) {
    const now = Date.now();
    const cancellations = await Promise.all(sites.map(async (site) => {
      const [bookings, draws] = await Promise.all([
        transaction.get(reservations.where("campsiteId", "==", site.id)),
        transaction.get(lotteries.where("campsiteId", "==", site.id)),
      ]);
      const siteName = site.get("name") || "Campsite";
      const affected = bookings.docs.filter((booking) =>
        booking.get("cancelled") !== true &&
        booking.get("status") !== "cancelled" &&
        booking.get("bookedPeriodEnd")?.toMillis?.() > now,
      ).map((booking) => ({
        ref: booking.ref,
        fields: {cancelled: true, status: "cancelled"},
        title: siteName,
        message: "The campsite owner's profile has been shut down, so your " +
          "reservation has been cancelled.",
        recipients: [booking.get("accountId")],
      }));
      const activeLotteries = draws.docs.filter((lottery) =>
        lottery.get("drawStatus") !== "CANCELLED" &&
        (lottery.get("bookingEnd") ?? lottery.get("registrationEnd")) > now,
      );
      const cancelledLotteries = await Promise.all(
          activeLotteries.map(async (lottery) => {
            const [entries, result] = await Promise.all([
              transaction.get(waitlist.where("lotteryId", "==", lottery.id)),
              transaction.get(results.doc(lottery.id)),
            ]);
            const declined = new Set(result.get("declinedIds") ?? []);
            const recipients = entries.docs.filter((entry) =>
              entry.get("drawStatus") !== "DECLINED",
            ).map((entry) => entry.get("accountId"));
            recipients.push(...(result.get("winnerIds") ?? []));
            recipients.push(...(result.get("backupIds") ?? []));
            return {
              ref: lottery.ref,
              fields: {drawStatus: "CANCELLED"},
              title: lottery.get("lotteryName") || "Campsite lottery",
              message: "The campsite owner's profile has been shut down, " +
                "so the lottery you entered has been cancelled. " +
                "No draw will take place.",
              recipients: recipients.filter((id) => !declined.has(id)),
              lotteryId: lottery.id,
            };
          }),
      );
      return [...affected, ...cancelledLotteries].map((record) => ({
        ...record,
        campsiteId: site.id,
        recipients: [...new Set(record.recipients)].filter((recipient) =>
          typeof recipient === "string" &&
          /^auth_[^/]{1,123}$/.test(recipient),
        ),
      }));
    }));
    const affected = cancellations.flat();
    const recipientIds = new Set(affected.flatMap((row) => row.recipients));
    const profileRefs = [...recipientIds].map((uid) => accounts.doc(uid));
    const profiles = profileRefs.length ?
      await transaction.getAll(...profileRefs) : [];
    const enabled = new Set(profiles.filter((profile) =>
      profile.exists && profile.get("deletionPending") !== true &&
      notificationsEnabled(profile),
    ).map((profile) => profile.id));

    const notices = [];
    for (const row of affected) {
      const recipients = row.recipients.filter((uid) => enabled.has(uid));
      for (let offset = 0; offset < recipients.length; offset += 100) {
        const batch = recipients.slice(offset, offset + 100);
        notices.push({
          lotteryId: row.lotteryId ?? "",
          lotteryName: row.title,
          campsiteId: row.campsiteId,
          message: row.message,
          senderAccountId: adminId,
          allEntrants: false,
          intendedRecipientIds: batch,
          deliveredRecipientIds: batch,
        });
      }
    }
    // Preserve atomicity if the affected records exceed a single transaction.
    if (affected.length + notices.length + 3 > 450) {
      throw new HttpsError(
          "failed-precondition", "Too many active records to cancel together.",
      );
    }
    const timestamp = FieldValue.serverTimestamp();
    for (const row of affected) {
      transaction.update(row.ref, {
        ...row.fields,
        cancelledAt: timestamp,
        cancelledBy: adminId,
        cancelledByRole: "administrator",
        cancellationReason: "Campsite owner privileges were removed.",
      });
    }
    for (const notice of notices) {
      transaction.create(notifications.doc(), {...notice, sentAt: timestamp});
    }
  }

  /** Cancels active activity and revokes owner access with an audit record. */
  const removeOwnerPrivileges = authenticated(async (data, auth) => {
    if (!await hasAdminAccess(db, auth)) {
      throw new HttpsError(
          "permission-denied", "Administrator access required.",
      );
    }
    const adminId = "auth_" + auth.uid;
    const ownerId = id(data.ownerId);
    const reason = typeof data.reason === "string" ? data.reason.trim() : "";
    if (ownerId === adminId || !reason || reason.length > 500) {
      throw new HttpsError(
          "invalid-argument", "Select another owner and enter a reason.",
      );
    }
    await db.runTransaction(async (transaction) => {
      const [owner, revoked] = await transaction.getAll(
          accounts.doc(ownerId),
          revokedOwners.doc(ownerId),
      );
      if (revoked.exists) return;
      const roles = owner.get("userType");
      const hasOwnerRole = Array.isArray(roles) ?
        roles.includes("owner") :
        roles == null || roles === "owner" || roles === "admin";
      if (!owner.exists || !hasOwnerRole) {
        throw new HttpsError(
            "failed-precondition", "This profile is not a registered owner.",
        );
      }
      const ownedSites = await transaction.get(
          campsites.where("ownerID", "==", ownerId),
      );
      if (ownedSites.empty) {
        throw new HttpsError(
            "failed-precondition", "This profile has no registered campsites.",
        );
      }
      await cancelOwnerActivity(transaction, ownedSites.docs, adminId);
      transaction.update(owner.ref, {ownerPrivilegesRevoked: true});
      transaction.create(revoked.ref, {revoked: true});
      transaction.create(db.collection("ownerRemovalAudit").doc(ownerId), {
        adminId,
        ownerId,
        reason,
        timestamp: FieldValue.serverTimestamp(),
      });
    });
    return {};
  });

  // OpenAI Codex, US 03.01.01 campsite removal, 2026-11-29.
  /** Removes a campsite, updates its lotteries, and sends notices. */
  const removeRegisteredCampsite = authenticated(async (data, auth) => {
    const campsiteId = id(data.campsiteId);
    await db.runTransaction(async (transaction) => {
      // AI Citation [AI-22-Bhav]. See the team AI Documentation.
      if (!await hasAdminAccess(db, auth, transaction)) {
        throw new HttpsError("permission-denied",
            "Administrator access required.");
      }
      const site = await transaction.get(campsites.doc(campsiteId));
      if (!site.exists) return;

      const [primary, linked, bookings] = await Promise.all([
        transaction.get(lotteries.where("campsiteId", "==", campsiteId)),
        transaction.get(lotteries.where(
            "campsiteIds", "array-contains", campsiteId,
        )),
        transaction.get(reservations.where("campsiteId", "==", campsiteId)),
      ]);
      const affected = new Map([...primary.docs, ...linked.docs]
          .map((lottery) => [lottery.id, lottery]));
      const now = Date.now();
      const name = site.get("name");
      const siteName = typeof name === "string" && name.trim() ?
        name.trim().slice(0, 100) : "Campsite";
      // Group by account first so overlapping activities produce one notice.
      const detailsByAccount = new Map([[site.get("ownerID"), new Set()]]);
      const addDetail = (accountId, detail) => {
        if (!detailsByAccount.has(accountId)) {
          detailsByAccount.set(accountId, new Set());
        }
        detailsByAccount.get(accountId).add(detail);
      };
      // AI Citation [AI-23-Bhav]. See the team AI Documentation.
      // AI Citation [AI-29-Bhav]. Preserve history and tailor removal notices.
      // See Bhav's entry in the team AI Documentation.
      const bookingsToCancel = [];
      for (const booking of bookings.docs) {
        const status = reservationStatus(
            booking.get("status"), booking.get("cancelled"),
        );
        if (booking.get("rejectedByOwner") === true ||
            status === "cancelled" || status === "rejected") continue;
        const checkout = booking.get("bookedPeriodEnd")?.toMillis?.();
        if (!Number.isFinite(checkout)) {
          throw new HttpsError("failed-precondition",
              "A reservation has no valid checkout. Review it before removal.");
        }
        if (checkout > now) {
          bookingsToCancel.push(booking.ref);
          addDetail(booking.get("accountId"),
              "Your reservation at this campsite has been cancelled.");
        }
      }
      const activeLotteries = [...affected.values()].filter((lottery) =>
        lottery.get("drawStatus") !== "CANCELLED" &&
        (lottery.get("bookingEnd") ?? lottery.get("registrationEnd") ??
          Infinity) > now);
      const operations = await Promise.all(activeLotteries.map(
          async (lottery) => {
            const ids = lottery.get("campsiteIds");
            const remaining = Array.isArray(ids) ?
              ids.filter((siteId) => siteId !== campsiteId) : [];
            const [entries, result] = await Promise.all([
              transaction.get(waitlist.where("lotteryId", "==", lottery.id)),
              transaction.get(results.doc(lottery.id)),
            ]);
            const idsFromResult = (field) => {
              const ids = result.get(field);
              return Array.isArray(ids) ? ids : [];
            };
            const declined = new Set(idsFromResult("declinedIds"));
            const entrants = new Set([...idsFromResult("winnerIds"),
              ...idsFromResult("backupIds")]);
            const outstanding = entries.docs.filter((entry) => {
              const accountId = entry.get("accountId");
              const status = entry.get("drawStatus") ?? "WAITING";
              if (!["WAITING", "BACKUP", "WINNER"].includes(status)) {
                entrants.delete(accountId);
                return false;
              }
              return !declined.has(accountId);
            });
            for (const entry of outstanding) {
              entrants.add(entry.get("accountId"));
            }
            const title = lottery.get("lotteryName") || "Campsite lottery";
            const detail = remaining.length ?
              `This campsite is no longer available in ${title}. ` +
                "Your shared lottery continues for its remaining campsites." :
              `Your lottery (${title}) and your waiting-list participation ` +
                "have been cancelled.";
            for (const entrant of entrants) {
              if (!declined.has(entrant)) addDetail(entrant, detail);
            }
            return {lottery, remaining, outstanding};
          },
      ));
      const refs = [...detailsByAccount.keys()].filter((recipient) =>
        typeof recipient === "string" && /^[^/]{1,128}$/.test(recipient) &&
        !/^(__.*__|\.{1,2})$/.test(recipient),
      ).map((recipient) => accounts.doc(recipient));
      const profiles = refs.length ?
        (await transaction.getAll(...refs)).filter((profile) =>
          profile.exists && profile.get("deletionPending") !== true,
        ) : [];
      const timestamp = FieldValue.serverTimestamp();
      const adminId = "auth_" + auth.uid;
      const cancellation = {
        cancelledAt: timestamp,
        cancelledBy: adminId,
        cancelledByRole: "administrator",
        cancellationReason: "Campsite removed by an administrator.",
      };
      for (const booking of bookingsToCancel) {
        transaction.update(booking, {
          ...cancellation, status: "cancelled", cancelled: true,
        });
      }
      for (const {lottery, remaining, outstanding} of operations) {
        if (remaining.length) {
          transaction.update(lottery.ref, {
            campsiteId: remaining[0],
            campsiteIds: remaining,
            availabilityUpdatedAt: timestamp,
          });
        } else {
          const fields = {...cancellation, drawStatus: "CANCELLED"};
          transaction.update(lottery.ref, fields);
          for (const entry of outstanding) {
            transaction.update(entry.ref, fields);
          }
        }
      }
      const groups = new Map();
      for (const profile of profiles) {
        const details = [...detailsByAccount.get(profile.id)].sort();
        const message = [siteName + " was removed by an administrator.",
          ...details].join(" ");
        if (!groups.has(message)) groups.set(message, []);
        groups.get(message).push(profile);
      }
      for (const [message, group] of groups) {
        for (let offset = 0; offset < group.length; offset += 100) {
          const batch = group.slice(offset, offset + 100);
          transaction.create(notifications.doc(), {
            lotteryId: "",
            lotteryName: siteName,
            campsiteId,
            senderAccountId: adminId,
            message,
            allEntrants: false,
            intendedRecipientIds: batch.map((profile) => profile.id),
            deliveredRecipientIds: batch.filter(notificationsEnabled)
                .map((profile) => profile.id),
            sentAt: timestamp,
          });
        }
      }
      // Preserve QR numbers for sites created before registration markers.
      transaction.set(site.ref.collection("identity").doc("registration"),
          {issued: true});
      transaction.delete(site.ref);
    });
    return {};
  });

  /** Returns the public label used on campsite detail screens. */
  const getAccountDisplayName = authenticated(async (data) => {
    const site = await campsites.doc(id(data.campsiteId)).get();
    const ownerId = site.get("ownerID");
    if (!ownerId) return {name: ""};
    const account = await accounts.doc(id(ownerId)).get();
    return {
      name:
        typeof account.get("name") === "string" ? account.get("name") : "",
    };
  });

  // AI Citation [AI-05-Bhav] (Bhav Saluja)
  // OpenAI, Codex, November 27, 2026. Added a campsite scope for owner chat.
  // See the team AI Documentation.
  // AI Citation [AI-11-Bhav] (Bhav Saluja)
  // OpenAI, Codex, November 27, 2026. Included chat IDs in the owner list.
  // See Bhav's entry in the team's AI Documentation.
  /** Lists only bookings for campsites currently owned by the caller. */
  const listOwnerReservations = authenticated(async (data, auth) => {
    const accountId = "auth_" + auth.uid;
    const campsiteId =
      data.campsiteId === undefined ? null : id(data.campsiteId);
    return db.runTransaction(
        async (transaction) => {
          const profile = await transaction.get(accounts.doc(accountId));
          const revoked = await transaction.get(revokedOwners.doc(accountId));
          if (!profile.exists || revoked.exists) {
            throw new HttpsError(
                "permission-denied",
                "Your profile is unavailable.",
            );
          }
          const roles = profile.get("userType");
          if (profile.get("deletionPending") === true ||
              !Array.isArray(roles) || !roles.includes("owner")) {
            throw new HttpsError(
                "permission-denied", "Owner access is required.",
            );
          }
          let sites;
          if (campsiteId === null) {
            sites = (await transaction.get(
                campsites.where("ownerID", "==", accountId),
            )).docs;
          } else {
            const site = await transaction.get(campsites.doc(campsiteId));
            if (site.get("ownerID") !== accountId) {
              throw new HttpsError(
                  "permission-denied",
                  "This campsite belongs to another account.",
              );
            }
            sites = [site];
          }
          const groups = await Promise.all(
              sites.map(async (site) => {
                const bookings = await transaction.get(
                    reservations.where("campsiteId", "==", site.id),
                );
                return bookings.docs.flatMap((booking) => {
                  const startMillis = booking
                      .get("bookedPeriodStart")
                      ?.toMillis?.();
                  const endMillis = booking
                      .get("bookedPeriodEnd")
                      ?.toMillis?.();
                  const cancelled = booking.get("cancelled");
                  const cancelledAtMillis = booking
                      .get("cancelledAt")
                      ?.toMillis?.();
                  const cancelledBy = booking.get("cancelledBy");
                  const cancelledByRole = booking.get("cancelledByRole");
                  const cancellationReason = booking.get("cancellationReason");
                  const cancellationMillis =
                    Number.isSafeInteger(cancelledAtMillis) ?
                      cancelledAtMillis : null;
                  const savedCancellationReason =
                    typeof cancellationReason === "string" ?
                      cancellationReason : null;
                  const hasKnownCancellationRole =
                    cancelledByRole === "entrant" ||
                    cancelledByRole === "owner" ||
                    cancelledByRole === "administrator";
                  const savedCancellationRole = hasKnownCancellationRole ?
                    cancelledByRole : null;
                  if (
                    !(startMillis < endMillis) ||
                typeof cancelled !== "boolean"
                  ) {
                    return [];
                  }
                  // AI Citation [AI-17-Bhav] (Bhav Saluja).
                  // Covers profile deletion.
                  // See the team AI Documentation.
                  // Deleting a profile removes accountId and keeps the receipt.
                  const entrantId = booking.get("accountId");
                  const acknowledgment = booking.get("rulesAcknowledgment");
                  return [
                    {
                      id: booking.id,
                      campsiteId: site.id,
                      campsiteName: site.get("name") ?? "",
                      startMillis,
                      endMillis,
                      cancelled,
                      cancelledAtMillis: cancellationMillis,
                      cancelledBy: typeof cancelledBy === "string" ?
                        cancelledBy : null,
                      cancelledByRole: savedCancellationRole,
                      cancellationReason: savedCancellationReason,
                      status: reservationStatus(
                          booking.get("status"), cancelled,
                      ),
                      entrantId,
                      rulesAcknowledged: !!acknowledgment &&
                        typeof acknowledgment.entrantId === "string" &&
                        acknowledgment.entrantId.length > 0 &&
                        (entrantId === undefined ||
                          acknowledgment.entrantId === entrantId) &&
                        acknowledgment.reservationId === booking.id &&
                        typeof acknowledgment.rulesVersion === "string" &&
                        acknowledgment.acknowledgedAt instanceof Timestamp,
                    },
                  ];
                });
              }),
          );
          const rows = groups.flat();
          const entrantIds = [
            ...new Set(rows.map((row) => row.entrantId)),
          ].filter(
              (value) =>
                typeof value === "string" && /^auth_[^/]{1,123}$/.test(value),
          );
          const entrants = entrantIds.length ?
          await transaction.getAll(
              ...entrantIds.map((value) => accounts.doc(value)),
          ) :
          [];
          const names = new Map(
              entrants.map((profile) => [profile.id, profile.get("name")]),
          );
          return {
            serverMillis: Date.now(),
            reservations: rows.map(({entrantId, ...row}) => ({
              ...row,
              entrantName: names.get(entrantId) ?? "",
              entrantAccountId:
                typeof entrantId === "string" ? entrantId : "",
            })),
          };
        },
        {readOnly: true},
    );
  });

  // AI Citation [AI-18-Bhav] (Bhav Saluja).
  // OpenAI, Codex, US 01.07.01, 2026-11-29. Shares the availability refresh.
  // See the team AI Documentation.
  /**
   * Finds the legacy and shared lotteries that display this campsite's dates.
   * @param {Object} transaction Active Firestore transaction.
   * @param {string} campsiteId Campsite whose held dates changed.
   * @return {Promise<Object[]>} Unique lottery document references.
   */
  async function availabilityLotteries(transaction, campsiteId) {
    const [singleSite, shared] = await Promise.all([
      transaction.get(lotteries.where("campsiteId", "==", campsiteId)),
      transaction.get(lotteries.where(
          "campsiteIds", "array-contains", campsiteId,
      )),
    ]);
    const refs = new Map();
    for (const lottery of [...singleSite.docs, ...shared.docs]) {
      refs.set(lottery.ref.path, lottery.ref);
    }
    return [...refs.values()];
  }

  // AI Citation [AI-18-Bhav] (Bhav Saluja).
  // OpenAI, Codex, US 01.07.01, 2026-11-29. Verifies and saves cancellation.
  // See the team AI Documentation.
  /**
   * Cancels the caller's upcoming reservation and refreshes availability in
   * the same transaction. A repeat returns the timestamp of the first save.
   */
  const cancelEntrantReservation = authenticated(async (data, auth) => {
    const reservationId = id(data.reservationId);
    const accountId = "auth_" + auth.uid;
    return db.runTransaction(async (transaction) => {
      const [account, booking] = await transaction.getAll(
          accounts.doc(accountId), reservations.doc(reservationId),
      );
      if (!account.exists || account.get("deletionPending") === true ||
          !booking.exists || booking.get("accountId") !== accountId) {
        throw new HttpsError(
            "permission-denied", "This reservation is unavailable.",
        );
      }

      const status = reservationStatus(
          booking.get("status"), booking.get("cancelled"),
      );
      const priorCancellation = booking.get("cancelledAt")?.toMillis?.();
      if (status === "cancelled" && booking.get("cancelledBy") === accountId &&
          booking.get("rejectedByOwner") !== true &&
          Number.isSafeInteger(priorCancellation)) {
        return {cancelledAtMillis: priorCancellation};
      }
      if (status === "cancelled" || status === "rejected") {
        throw new HttpsError(
            "failed-precondition", "This reservation is already closed.",
        );
      }

      const campsiteId = id(booking.get("campsiteId"));
      const start = booking.get("bookedPeriodStart")?.toMillis?.();
      const end = booking.get("bookedPeriodEnd")?.toMillis?.();
      if (!(start < end)) {
        throw new HttpsError(
            "failed-precondition", "Reservation dates are invalid.",
        );
      }

      const campsite = await transaction.get(campsites.doc(campsiteId));
      const campsiteName = booking.get("campsiteName") ||
        campsite.get("name") || "your campsite";
      const affectedLotteries = await availabilityLotteries(
          transaction, campsiteId,
      );
      const cancelledAt = Timestamp.now();
      if (start <= cancelledAt.toMillis()) {
        throw new HttpsError(
            "failed-precondition", "This reservation has already started.",
        );
      }

      transaction.update(booking.ref, {
        cancelled: true,
        status: "cancelled",
        cancelledBy: accountId,
        cancelledByRole: "entrant",
        cancelledAt,
      });
      for (const ref of affectedLotteries) {
        transaction.update(ref, {
          availabilityUpdatedAt: FieldValue.serverTimestamp(),
        });
      }
      // AI Citation [AI-21-Bhav]
      // OpenAI, Codex, 2026-11-29. Logs each entrant cancellation once.
      // See Bhav's entry in the team AI Documentation.
      const enabled = notificationsEnabled(account);
      const log = db.collection("reservationNotificationLogs")
          .doc("reservation-cancelled-" + reservationId);
      transaction.create(log, {
        type: "reservation_cancellation",
        reservationId,
        campsiteId,
        senderAccountId: "system",
        recipientAccountId: accountId,
        message: `Your reservation at ${campsiteName} has been cancelled.`,
        sentAt: cancelledAt,
        status: enabled ? "device-unverified" : "suppressed",
        failureReason: enabled ? "Device delivery is unverified." :
          "Recipient disabled notifications.",
      });
      return {cancelledAtMillis: cancelledAt.toMillis()};
    });
  });

  /**
   * Rejects an upcoming owner reservation after checking ownership and the
   * server-side check-in cutoff. The transaction preserves the booking record
   * and records an in-app notice for entrants who have notifications enabled.
   */
  const rejectOwnerReservation = authenticated(async (data, auth) => {
    const reservationId = id(data.reservationId);
    const suppliedReason = data.reason;
    if (suppliedReason !== undefined && typeof suppliedReason !== "string") {
      throw new HttpsError("invalid-argument", "Invalid rejection reason.");
    }
    const reason = suppliedReason?.trim() ?? "";
    if (reason.length > MAX_REJECTION_REASON_LENGTH) {
      throw new HttpsError(
          "invalid-argument",
          "Use 500 characters or fewer for the rejection reason.",
      );
    }

    const ownerId = "auth_" + auth.uid;
    return db.runTransaction(async (transaction) => {
      const [owner, revoked, booking] = await transaction.getAll(
          accounts.doc(ownerId),
          revokedOwners.doc(ownerId),
          reservations.doc(reservationId),
      );
      if (!owner.exists || owner.get("deletionPending") === true) {
        throw new HttpsError(
            "permission-denied", "This account is unavailable.",
        );
      }
      const roles = owner.get("userType");
      if (revoked.exists || !Array.isArray(roles) || !roles.includes("owner")) {
        throw new HttpsError("permission-denied", "Owner access is required.");
      }
      if (!booking.exists) {
        throw new HttpsError("not-found", "Reservation not found.");
      }

      const campsiteId = booking.get("campsiteId");
      if (typeof campsiteId !== "string" || !/^[^/]{1,128}$/.test(campsiteId)) {
        throw new HttpsError(
            "failed-precondition", "Reservation is incomplete.",
        );
      }
      const campsite = await transaction.get(campsites.doc(campsiteId));
      if (!campsite.exists || campsite.get("ownerID") !== ownerId) {
        throw new HttpsError(
            "permission-denied",
            "This reservation belongs to another campsite owner.",
        );
      }

      const startMillis = booking.get("bookedPeriodStart")?.toMillis?.();
      const endMillis = booking.get("bookedPeriodEnd")?.toMillis?.();
      const previousStatus = reservationStatus(
          booking.get("status"), booking.get("cancelled"),
      );
      if (!(startMillis < endMillis)) {
        throw new HttpsError(
            "failed-precondition", "Reservation dates are invalid.",
        );
      }
      if (previousStatus === "cancelled" || previousStatus === "rejected") {
        throw new HttpsError(
            "failed-precondition",
            "This reservation has already been cancelled or rejected.",
        );
      }
      if (startMillis <= Date.now()) {
        throw new HttpsError(
            "failed-precondition",
            "This reservation has already started and cannot be rejected.",
        );
      }

      const entrantId = booking.get("accountId");
      const entrant = typeof entrantId === "string" &&
          /^auth_[^/]{1,123}$/.test(entrantId) ?
        await transaction.get(accounts.doc(entrantId)) : null;
      const newStatus = previousStatus === "pending" ? "rejected" : "cancelled";
      const affectedLotteries = await availabilityLotteries(
          transaction, campsiteId,
      );
      const writeTime = FieldValue.serverTimestamp();
      // AI Citation [AI-18-Bhav] (Bhav Saluja).
      // OpenAI, Codex, 2026-11-29. Records owner rejection and refund status.
      // See the team AI Documentation.
      transaction.update(booking.ref, {
        cancelled: true,
        status: newStatus,
        cancelledBy: ownerId,
        cancelledByRole: "owner",
        cancelledAt: writeTime,
        rejectedByOwner: true,
        refundStatus: previousStatus === "pending" ? "not_applicable" :
          booking.get("refundStatus") ?? "not_processed",
        cancellationReason: reason || FieldValue.delete(),
      });

      // Entrants observing either a legacy or shared lottery reload private
      // booking ranges when this marker changes, freeing rejected dates.
      for (const ref of affectedLotteries) {
        transaction.update(ref, {availabilityUpdatedAt: writeTime});
      }

      const delivered = entrant !== null && entrant.exists &&
          entrant.get("deletionPending") !== true &&
          notificationsEnabled(entrant);
      if (entrant !== null && entrant.exists) {
        const campsiteName = typeof campsite.get("name") === "string" ?
          campsite.get("name") : "Campsite";
        const notification = notifications.doc(
            `reservation-rejection-${reservationId}`,
        );
        transaction.create(notification, {
          lotteryId: "",
          lotteryName: campsiteName.trim() || "Campsite reservation",
          campsiteId,
          reservationId,
          senderAccountId: ownerId,
          message: rejectionMessage(campsiteName, previousStatus, reason),
          allEntrants: false,
          intendedRecipientIds: [entrantId],
          recipientNames: {
            [entrantId]: typeof entrant.get("name") === "string" &&
              entrant.get("name").trim() ?
                entrant.get("name").trim() : "Entrant",
          },
          deliveredRecipientIds: delivered ? [entrantId] : [],
          sentAt: writeTime,
        });
      }
      return {status: newStatus, delivered: delivered ? 1 : 0};
    });
  });

  /**
   * Plans a draw update that keeps survivor positions synchronized.
   * @param {FirebaseFirestore.Transaction} transaction Active transaction.
   * @param {FirebaseFirestore.DocumentSnapshot} lottery Lottery settings.
   * @param {FirebaseFirestore.DocumentSnapshot} result Previous draw result.
   * @param {string} accountId Declining or deleted account.
   * @return {Promise<Object|null>} Draw changes, if the account is in the draw.
   */
  async function planDrawChange(transaction, lottery, result, accountId) {
    if (!lottery.exists || !result.exists) return null;
    const originalWinners = result.get("winnerIds") ?? [];
    const originalBackups = result.get("backupIds") ?? [];
    const wasWinner = originalWinners.includes(accountId);
    if (!wasWinner && !originalBackups.includes(accountId)) return null;
    const winners = originalWinners.filter((id) => id !== accountId);
    const backups = originalBackups.filter((id) => id !== accountId);
    const declined = result.get("declinedIds") ?? [];
    const changes = [];
    let promoted = false;
    const refs = backups.map((backupId) =>
      waitlist.doc(lottery.id + "_" + id(backupId)),
    );
    const entries = refs.length ? await transaction.getAll(...refs) : [];
    for (const [index, entry] of entries.entries()) {
      const backupId = backups[index];
      if (
        entry.get("accountId") !== backupId ||
        entry.get("lotteryId") !== lottery.id ||
        entry.get("drawStatus") !== "BACKUP"
      ) {
        continue;
      }
      if (
        wasWinner &&
        !promoted &&
        winners.length < lottery.get("numberOfWinners") &&
        !winners.includes(backupId) &&
        !declined.includes(backupId)
      ) {
        const candidate = await transaction.get(accounts.doc(backupId));
        if (candidate.exists && candidate.get("deletionPending") !== true) {
          winners.push(backupId);
          changes.push([
            entry.ref,
            {drawStatus: "WINNER", backupPosition: 0},
          ]);
          promoted = true;
          continue;
        }
      }
      const position = index + (promoted ? 0 : 1);
      if (entry.get("backupPosition") !== position) {
        changes.push([entry.ref, {backupPosition: position}]);
      }
    }
    const remaining = promoted ?
      backups.filter((id) => id !== winners.at(-1)) :
      backups;
    return {
      changes,
      fields: {
        winnerIds: winners,
        backupIds: remaining,
        winnerCount: winners.length,
        backupCount: remaining.length,
      },
    };
  }

  /** Declines only the authenticated entrant's unbooked winning offer. */
  const declineLotteryOffer = authenticated(async (data, auth) => {
    const accountId = id(data.accountId);
    const lotteryId = id(data.lotteryId);
    await db.runTransaction(async (transaction) => {
      verify(auth, accountId);
      const [account, lottery, result, entry] = await transaction.getAll(
          accounts.doc(accountId),
          lotteries.doc(lotteryId),
          results.doc(lotteryId),
          waitlist.doc(lotteryId + "_" + accountId),
      );
      if (
        !account.exists ||
        account.get("deletionPending") === true ||
        lottery.get("drawCompleted") !== true ||
        lottery.get("drawStatus") === "CANCELLED" ||
        entry.get("drawStatus") !== "WINNER" ||
        entry.get("accountId") !== accountId ||
        entry.get("lotteryId") !== lotteryId ||
        !result.get("winnerIds")?.includes(accountId) ||
        result.get("declinedIds")?.includes(accountId)
      ) {
        throw new HttpsError(
            "failed-precondition",
            "No winning offer is available to decline.",
        );
      }
      const bookings = await transaction.get(
          reservations.where("accountId", "==", accountId),
      );
      // Hiral - [AI-08] OpenAI ChatGPT Implement US-02.04.02
      if (
        bookings.docs.some((booking) =>
          usesLotteryOffer(booking, lotteryId, lottery.data()))
      ) {
        throw new HttpsError(
            "failed-precondition",
            "Cancel your existing reservation instead.",
        );
      }
      const plan = await planDrawChange(
          transaction,
          lottery,
          result,
          accountId,
      );
      transaction.update(entry.ref, {
        drawStatus: "DECLINED",
        backupPosition: 0,
      });
      transaction.update(result.ref, {
        ...plan.fields,
        declinedIds: [
          ...new Set([...(result.get("declinedIds") ?? []), accountId]),
        ],
        lastDeclinedAccountId: accountId,
      });
      for (const [ref, fields] of plan.changes) {
        transaction.update(ref, fields);
      }
    });
    return {};
  });

  /**
   * Replaces one score while preserving legacy aggregate entries.
   * @param {FirebaseFirestore.DocumentSnapshot} campsite Scored campsite.
   * @param {number|undefined} previous One saved score to remove.
   * @param {number|undefined} next New score to append.
   * @return {Object} Updated score list and average.
   */
  function ratingAggregate(campsite, previous, next) {
    const scores = [...(campsite.get("rating") ?? [])];
    if (!scores.every((score) => Number.isInteger(score))) {
      throw new HttpsError(
          "failed-precondition",
          "Invalid campsite rating aggregate.",
      );
    }
    if (previous !== undefined) {
      const index = scores.indexOf(previous);
      if (index < 0) {
        throw new HttpsError(
            "failed-precondition",
            "Campsite rating aggregate needs repair.",
        );
      }
      scores.splice(index, 1);
    }
    if (next !== undefined) scores.push(next);
    return {
      rating: scores,
      averageRating: scores.length ?
        scores.reduce((total, score) => total + score, 0) / scores.length :
        FieldValue.delete(),
    };
  }

  /** Saves feedback for an actual completed stay owned by the caller. */
  const saveCampsiteFeedback = authenticated(async (data, auth) => {
    const accountId = id(data.accountId);
    const campsite = campsites.doc(id(data.campsiteId));
    const reservation = reservations.doc(id(data.reservationId));
    const rating = campsite.collection("ratings").doc(accountId);
    const {score, review} = data;
    if (
      (score !== undefined &&
        (!Number.isInteger(score) || score < 1 || score > 5)) ||
      typeof review !== "string" ||
      (score === undefined && !review.trim())
    ) {
      throw new HttpsError(
          "invalid-argument",
          "Enter a valid rating or review.",
      );
    }
    await db.runTransaction(async (transaction) => {
      verify(auth, accountId);
      const [profile, site, booking, previous] = await transaction.getAll(
          accounts.doc(accountId),
          campsite,
          reservation,
          rating,
      );
      const start = booking.get("bookedPeriodStart")?.toMillis?.();
      const end = booking.get("bookedPeriodEnd")?.toMillis?.();
      const roles = profile.get("userType");
      if (
        !site.exists ||
        !profile.exists ||
        profile.get("deletionPending") === true ||
        !(
          roles === "entrant" ||
          (Array.isArray(roles) && roles.includes("entrant"))
        ) ||
        booking.get("accountId") !== accountId ||
        booking.get("campsiteId") !== campsite.id ||
        booking.get("cancelled") !== false ||
        !(start < end && end <= Date.now())
      ) {
        throw new HttpsError(
            "failed-precondition",
            "A non-cancelled stay must have ended.",
        );
      }
      const fields = {
        accountId,
        campsiteId: campsite.id,
        reservationId: reservation.id,
        review: review.trim(),
        updatedAt: FieldValue.serverTimestamp(),
      };
      if (score !== undefined) {
        fields.score = score;
        transaction.update(
            campsite,
            ratingAggregate(site, previous.get("score"), score),
        );
      }
      transaction.set(rating, fields, {merge: true});
    });
    return {};
  });

  /** Removes a score and its aggregate entry for a verified admin. */
  const removeCampsiteFeedback = authenticated(async (data, auth) => {
    if (!await hasAdminAccess(db, auth)) {
      throw new HttpsError(
          "permission-denied",
          "Administrator access is required.",
      );
    }
    verify(auth, id(data.adminAccountId));
    const campsite = campsites.doc(id(data.campsiteId));
    const rating = campsite.collection("ratings").doc(id(data.accountId));
    const {seconds, nanoseconds} = data.updatedAt ?? {};
    if (
      !Number.isInteger(seconds) ||
      !Number.isInteger(nanoseconds) ||
      nanoseconds < 0 ||
      nanoseconds >= 1000000000
    ) {
      throw new HttpsError(
          "invalid-argument",
          "Reload the rating and try again.",
      );
    }
    await db.runTransaction(async (transaction) => {
      const [site, previous] = await transaction.getAll(campsite, rating);
      if (!site.exists || !previous.exists) {
        throw new HttpsError(
            "failed-precondition",
            "This rating is no longer available.",
        );
      }
      const saved = previous.get("updatedAt");
      if (
        saved?.seconds !== seconds ||
        saved?.nanoseconds !== nanoseconds
      ) {
        throw new HttpsError(
            "failed-precondition",
            "This rating has changed. Review it again.",
        );
      }
      const score = previous.get("score");
      if (!Number.isInteger(score) || score < 1 || score > 5) {
        throw new HttpsError(
            "failed-precondition",
            "This entry has no rating to remove.",
        );
      }
      transaction.update(campsite, ratingAggregate(site, score));
      const review = previous.get("review");
      if (typeof review === "string" && review.trim() !== "") {
        transaction.update(rating, {score: FieldValue.delete()});
      } else {
        transaction.delete(rating);
      }
    });
    return {};
  });

  // OpenAI, Codex, US 03.10.01 review moderation, 2026-11-28.
  /** Removes the selected written review for a verified admin. */
  const removeCampsiteReview = authenticated(async (data, auth) => {
    if (!await hasAdminAccess(db, auth)) {
      throw new HttpsError(
          "permission-denied",
          "Administrator access is required.",
      );
    }
    verify(auth, id(data.adminAccountId));
    if (typeof data.review !== "string" || !data.review.trim()) {
      throw new HttpsError("invalid-argument", "Select a written review.");
    }

    const campsite = campsites.doc(id(data.campsiteId));
    const rating = campsite.collection("ratings").doc(id(data.accountId));
    await db.runTransaction(async (transaction) => {
      const [site, previous] = await transaction.getAll(campsite, rating);
      if (!site.exists || !previous.exists) {
        throw new HttpsError(
            "failed-precondition",
            "This review is no longer available.",
        );
      }
      const saved = previous.get("updatedAt");
      // Older feedback can lack a timestamp. Match its exact text as well.
      if (
        previous.get("review") !== data.review ||
        saved?.seconds !== data.updatedAt?.seconds ||
        saved?.nanoseconds !== data.updatedAt?.nanoseconds
      ) {
        throw new HttpsError(
            "failed-precondition",
            "This review has changed. Review it again.",
        );
      }
      const score = previous.get("score");
      if (Number.isInteger(score) && score >= 1 && score <= 5) {
        transaction.update(rating, {
          review: FieldValue.delete(),
          updatedAt: FieldValue.serverTimestamp(),
        });
      } else {
        transaction.delete(rating);
      }
    });
    return {};
  });

  /** Deletes the profile and its references in one transaction. */
  const deleteProfile = authenticated(async (data, auth) => {
    const accountId = id(data.accountId);
    const imagePath = await db.runTransaction(async (transaction) => {
      if (accountId !== "auth_" + auth.uid &&
          !await hasAdminAccess(db, auth, transaction)) {
        verify(auth, accountId);
      }
      const profile = await transaction.get(accounts.doc(accountId));
      if (!profile.exists) return null;
      // AI Citation [AI-23-Bhav]. See the team AI Documentation.
      // Keep the cleanup path until Storage has removed the retired JPEG.
      const pending = profile.get("pendingImageDeletion");
      if (pending) {
        const bucket = getStorage().bucket();
        const path = objectPath(
            pending, bucket.name, "profile_images/" + accountId,
        );
        await bucket.file(path).delete({ignoreNotFound: true});
      }
      const [entries, bookings, ratings] = await Promise.all([
        transaction.get(waitlist.where("accountId", "==", accountId)),
        transaction.get(reservations.where("accountId", "==", accountId)),
        transaction.get(
            db.collectionGroup("ratings").where("accountId", "==", accountId),
        ),
      ]);
      const entryGroups = new Map();
      for (const entry of entries.docs) {
        const lotteryId = id(entry.get("lotteryId"));
        entryGroups.set(lotteryId, (entryGroups.get(lotteryId) ?? 0) + 1);
      }
      const drawUpdates = [];
      for (const [lotteryId, count] of entryGroups) {
        const [lottery, result] = await transaction.getAll(
            lotteries.doc(lotteryId),
            results.doc(lotteryId),
        );
        if (!lottery.exists) continue;
        const draw = await planDrawChange(
            transaction,
            lottery,
            result,
            accountId,
        );
        drawUpdates.push({lottery, result, count, draw});
      }
      const campsiteUpdates = [];
      for (const rating of ratings.docs) {
        const score = rating.get("score");
        if (score === undefined) continue;
        const site = await transaction.get(rating.ref.parent.parent);
        if (site.exists) {
          campsiteUpdates.push([site.ref, ratingAggregate(site, score)]);
        }
      }

      for (const {lottery, result, count, draw} of drawUpdates) {
        transaction.update(lottery.ref, {
          entrantCount: Math.max(
              0,
              (lottery.get("entrantCount") ?? 0) - count,
          ),
        });
        if (draw) {
          transaction.update(result.ref, draw.fields);
          for (const [ref, fields] of draw.changes) {
            transaction.update(ref, fields);
          }
        }
      }
      for (const entry of entries.docs) transaction.delete(entry.ref);
      for (const rating of ratings.docs) transaction.delete(rating.ref);
      for (const [ref, fields] of campsiteUpdates) {
        transaction.update(ref, fields);
      }
      for (const booking of bookings.docs) {
        const fields = {accountId: FieldValue.delete()};
        const checkout = booking.get("bookedPeriodEnd")?.toMillis?.();
        if (
          booking.get("cancelled") !== true &&
          !(checkout <= Date.now())
        ) {
          Object.assign(fields, {
            cancelled: true,
            status: "cancelled",
            cancelledBy: accountId,
            cancelledByRole: "entrant",
            cancelledAt: FieldValue.serverTimestamp(),
            cancellationReason: "Profile deleted.",
          });
        }
        transaction.update(booking.ref, fields);
      }
      const imagePath = profile.get("imagePath");
      // AI Citation [AI-15-Bhav]
      // OpenAI, Codex, US 01.03.01, 2026-11-28. Removes the push token.
      // See the team AI Documentation.
      transaction.delete(db.collection("lotteryPushTokens").doc(accountId));
      transaction.delete(profile.ref);
      return typeof imagePath === "string" ? imagePath : null;
    });
    // Storage is independent of Firestore. Only remove the profile's own file.
    const path = imagePath?.replace(/^\//, "").split("/");
    if (
      path?.length === 3 &&
      path[0] === "profile_images" &&
      path[1] === accountId &&
      path[2]
    ) {
      try {
        await getStorage().bucket().file(path.join("/")).delete({
          ignoreNotFound: true,
        });
      } catch (error) {
        logger.warn("Profile image cleanup failed.", {accountId, error});
      }
    }
    return {};
  });

  return {
    getAccountDisplayName,
    listOwnerReservations,
    rejectOwnerReservation,
    cancelEntrantReservation,
    declineLotteryOffer,
    saveCampsiteFeedback,
    removeCampsiteFeedback,
    removeCampsiteReview,
    removeOwnerPrivileges,
    removeRegisteredCampsite,
    deleteProfile,
  };
};
