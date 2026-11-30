// Hiral - [AI-14] OpenAI ChatGPT Implementing Notification Logs
// Registers private FCM tokens and sends draw and promotion winner pushes.
// AI Citation [AI-15-Bhav]
// OpenAI, Codex, US 01.03.01, 2026-11-28.
// See the team AI Documentation.
const {onCall, HttpsError} = require("firebase-functions/v2/https");
const {onDocumentCreated, onDocumentUpdated} =
  require("firebase-functions/v2/firestore");
const {FieldValue} = require("firebase-admin/firestore");
const {createHash} = require("node:crypto");
const logger = require("firebase-functions/logger");
const {usesLotteryOffer} = require("./sharedLotteries");

const PUSH_TTL_MS = 24 * 60 * 60 * 1000;
const INVALID_TOKEN_ERRORS = new Set([
  "messaging/invalid-registration-token",
  "messaging/registration-token-not-registered",
]);

/**
 * Creates the handlers used by the callable and the draw-results trigger.
 * @param {Object} db Firestore used for profiles, tokens, and results.
 * @param {Object} messaging Sender for FCM data messages.
 * @return {Object} Registration and delivery handlers.
 */
function lotteryWinnerPushHandlers(db, messaging) {
  const accounts = db.collection("accounts");
  const tokens = db.collection("lotteryPushTokens");
  const reservations = db.collection("reservation");

  /**
   * Registers the installation and delivers any pending wins for its profile.
   * @param {Object} request Callable request containing the account and token.
   * @return {Promise<Object>} An empty success response.
   */
  async function registerLotteryPushToken(request) {
    if (!request.auth) {
      throw new HttpsError("unauthenticated", "Sign in to register.");
    }
    const accountId = "auth_" + request.auth.uid;
    const {token, accountId: expectedAccountId} = request.data || {};
    if (expectedAccountId !== accountId) {
      throw new HttpsError("permission-denied", "Profile does not match.");
    }
    if (typeof token !== "string" || token.length > 4096 ||
        !/^\S+$/.test(token)) {
      throw new HttpsError("invalid-argument", "Invalid notification token.");
    }

    // AI Citation [AI-15-Bhav]
    // OpenAI, Codex, 2026-11-28. Retries pending wins after token registration.
    // See the US 01.03.01 entry in the team AI Documentation.
    const tokenRef = tokens.doc(accountId);
    const pendingWins = await db.runTransaction(async (transaction) => {
      const [account, existing] = await transaction.getAll(
          accounts.doc(accountId), tokenRef,
      );
      if (!account.exists || account.get("deletionPending") === true) {
        throw new HttpsError("failed-precondition", "Profile unavailable.");
      }
      if (account.get("notificationsEnabled") === false) {
        return existing.get("pendingWins") ?? [];
      }
      if (existing.get("token") !== token) {
        transaction.set(tokenRef, {token}, {merge: true});
      }
      return existing.get("pendingWins") ?? [];
    });
    const deliveries = await Promise.allSettled(pendingWins.map(async (win) => {
      const offer = await loadOffer(win);
      await sendToWinner(accountId, win, offer);
    }));
    const failed = deliveries.find(({status}) => status === "rejected");
    if (failed) {
      throw failed.reason;
    }
    return {};
  }

  /**
   * Queues or delivers notifications to the winners of the initial draw.
   * @param {Object} event Firestore event for the committed draw result.
   * @return {Promise<void>} Resolves after attempted delivery.
   */
  async function sendLotteryWinnerPush(event) {
    await sendToWinners({
      lotteryId: event.params.lotteryId,
      completedAt: event.data?.get("completedAt"),
    }, event.data?.get("winnerIds") ?? []);
  }

  // AI Citation [AI-15-Bhav]
  // OpenAI, Codex, 2026-11-28. Sends the winner push on backup promotion.
  // See the US 01.03.01 entry in the team AI Documentation.
  /**
   * Finds backups who became winners in this result update.
   * @param {Object} event Firestore event with the before and after snapshots.
   * @return {Promise<void>} Resolves after attempted delivery.
   */
  async function sendLotteryPromotionPush(event) {
    if (!event.data) {
      return;
    }
    const {before, after} = event.data;
    const priorWinners = new Set(before.get("winnerIds") ?? []);
    const priorBackups = new Set(before.get("backupIds") ?? []);
    const promoted = (after.get("winnerIds") ?? []).filter((accountId) =>
      priorBackups.has(accountId) && !priorWinners.has(accountId),
    );
    if (!promoted.length) {
      return;
    }
    await sendToWinners({
      lotteryId: event.params.lotteryId,
      completedAt: after.get("completedAt"),
      promotedAt: after.updateTime.toMillis(),
    }, promoted);
  }

  /**
   * Uses the same delivery checks for initial and promoted winners.
   * @param {Object} win Lottery ID and the draw or promotion times.
   * @param {string[]} winners Entrants added by this draw or promotion.
   * @return {Promise<void>} Resolves after attempting every recipient.
   */
  async function sendToWinners(win, winners) {
    if (!winners.length) {
      return;
    }
    const offer = await loadOffer(win);
    let shouldRetry = false;
    for (const accountId of winners) {
      if (typeof accountId !== "string" || !accountId.startsWith("auth_")) {
        continue;
      }
      try {
        await sendToWinner(accountId, win, offer);
      } catch (error) {
        logger.warn("Lottery winner push could not be delivered.", {
          lotteryId: win.lotteryId, code: error.code,
        });
        shouldRetry = true;
      }
    }
    if (shouldRetry) {
      throw new Error("Lottery winner push delivery will retry.");
    }
  }

  /**
   * Loads the message and cutoff for the saved draw.
   * @param {Object} win Lottery ID, draw completion time, and promotion time.
   * @return {Promise<Object|null>} The current offer or null if unavailable.
   */
  async function loadOffer({lotteryId, completedAt, promotedAt = completedAt}) {
    const resultRef = db.collection("lotteryDrawResults").doc(lotteryId);
    const [result, lotteryDoc] = await db.getAll(
        resultRef, db.collection("lottery").doc(lotteryId),
    );
    const lottery = lotteryDoc.data();
    if (!lottery?.drawCompleted || !Number.isFinite(completedAt) ||
        !Number.isFinite(promotedAt) ||
        completedAt !== result.get("completedAt") ||
        !Number.isFinite(lottery.bookingEnd)) {
      return null;
    }
    const expiresAt = Math.min(promotedAt + PUSH_TTL_MS, lottery.bookingEnd);
    if (expiresAt <= Date.now()) {
      return null;
    }
    const siteIds = lottery.campsiteIds?.length ?
      lottery.campsiteIds : [lottery.campsiteId];
    const siteRefs = siteIds.filter((id) => typeof id === "string" && id)
        .map((id) => db.collection("campsite").doc(id));
    const sites = siteRefs.length ? await db.getAll(...siteRefs) : [];
    const names = sites.map((site) => site.get("name"))
        .filter((name) => typeof name === "string" && name.trim())
        .map((name) => name.trim());
    const uniqueNames = [...new Set(names)];
    const namedSites = uniqueNames.slice(0, 3)
        .map((name) => name.slice(0, 75)).join(", ");
    const more = uniqueNames.length > 3 ?
      ` and ${uniqueNames.length - 3} more` : "";
    const siteName = namedSites + more ||
      lottery.lotteryName || "your campsite";
    return {
      resultRef,
      lottery,
      expiresAt,
      body: "You won a reservation opportunity at " +
        siteName.slice(0, 250) + ".",
    };
  }

  /**
   * Keeps an unsent win while its reservation offer is still available.
   * @param {string} accountId Winning profile ID.
   * @param {Object} win Lottery ID, draw completion time, and promotion time.
   * @param {Object|null} offer Current offer and message.
   * @return {Promise<void>} Resolves after delivery, queuing, or a skip.
   */
  async function sendToWinner(accountId, win, offer) {
    const {lotteryId, completedAt} = win;
    const tokenRef = tokens.doc(accountId);
    const receiptRef = db.collection("lotteryWinPushReceipts").doc(lotteryId);
    const removePending = {pendingWins: FieldValue.arrayRemove(win)};
    const resultRef = db.collection("lotteryDrawResults").doc(lotteryId);
    const lottery = offer?.lottery ?? {};
    const expiresAt = offer?.expiresAt ?? 0;
    const body = offer?.body ?? "You won a reservation opportunity.";
    // OpenAI Codex, 2026-11-28, US 03.08.01. Generated push audit writes.
    const logId = createHash("sha256").update(JSON.stringify([
      lotteryId, accountId, completedAt, win.promotedAt ?? completedAt,
    ])).digest("hex");
    const auditRef = db.collection("lotteryPushNotificationLogs").doc(logId);
    const auditRecord = (status, reason) => ({
      lotteryId,
      lotteryName: lottery.lotteryName ?? "",
      campsiteId: lottery.campsiteId ?? "",
      senderAccountId: "system",
      recipientAccountId: accountId,
      message: body,
      sentAt: FieldValue.serverTimestamp(),
      status,
      ...(reason ? {failureReason: reason} : {}),
    });
    const token = await db.runTransaction(async (transaction) => {
      const [account, registration, result, receipt, audit, currentLottery] =
        await transaction.getAll(
            accounts.doc(accountId), tokenRef, resultRef, receiptRef, auditRef,
            db.collection("lottery").doc(lotteryId),
        );
      const pending = (registration.get("pendingWins") ?? []).some((entry) =>
        entry.lotteryId === lotteryId && entry.completedAt === completedAt &&
        entry.promotedAt === win.promotedAt,
      );
      const currentToken = registration.get("token");
      // AI Citation [AI-29-Bhav]. Suppress queued offers after cancellation.
      // See Bhav's entry in the team AI Documentation.
      let offerAvailable = currentLottery.exists &&
        currentLottery.get("drawStatus") !== "CANCELLED" && account.exists &&
        account.get("deletionPending") !== true &&
        result.get("completedAt") === completedAt &&
        result.get("winnerIds")?.includes(accountId) === true &&
        !result.get("declinedIds")?.includes(accountId) &&
        !receipt.get("sentTo")?.includes(accountId) &&
        expiresAt > Date.now();
      // AI Citation [AI-15-Bhav]
      // OpenAI, Codex, 2026-11-28. Skips offers consumed before delivery.
      // See the US 01.03.01 entry in the team AI Documentation.
      if (offerAvailable && currentToken) {
        const bookings = await transaction.get(
            reservations.where("accountId", "==", accountId),
        );
        offerAvailable = !bookings.docs.some((booking) =>
          usesLotteryOffer(booking, lotteryId, lottery),
        );
      }
      const suppression = account.get("notificationsEnabled") === false ?
        "Recipient disabled notifications." :
        (!offerAvailable ? "Reservation offer is no longer available." : null);
      if (receipt.get("sentTo")?.includes(accountId)) {
        return null;
      }
      if (suppression !== null) {
        if (!audit.exists) {
          transaction.create(auditRef, auditRecord("suppressed", suppression));
        } else if (audit.get("status") === "pending") {
          transaction.update(auditRef, {
            status: "suppressed",
            failureReason: suppression,
          });
        }
        if (pending) {
          transaction.update(tokenRef, removePending);
        }
        return null;
      }
      if (!pending) {
        // Use the same document as registration so neither path misses the win.
        transaction.set(tokenRef, {
          pendingWins: FieldValue.arrayUnion(win),
        }, {merge: true});
      }
      if (!audit.exists) {
        transaction.create(auditRef, auditRecord("pending"));
      }
      return currentToken;
    });
    const ttl = expiresAt - Date.now();
    if (!token || ttl <= 0) {
      return;
    }
    try {
      // Android uses the same delivery identity on every FCM handoff attempt.
      // https://firebase.google.com/docs/cloud-messaging/android/receive-messages
      await messaging.send({
        token,
        data: {
          type: "lottery_win", accountId, lotteryId, body,
          deliveryId: String(completedAt), expiresAt: String(expiresAt),
        },
        android: {priority: "high", ttl},
      });
    } catch (error) {
      await db.runTransaction(async (transaction) => {
        const audit = await transaction.get(auditRef);
        if (audit.get("status") !== "accepted") {
          transaction.update(auditRef, {
            status: "failed",
            failureReason: error.code ?? "messaging/unknown-error",
          });
        }
      });
      if (!INVALID_TOKEN_ERRORS.has(error.code)) {
        throw error;
      }
      await db.runTransaction(async (transaction) => {
        if ((await transaction.get(tokenRef)).get("token") === token) {
          transaction.update(tokenRef, {token: FieldValue.delete()});
        }
      });
      return;
    }
    await db.batch()
        .set(receiptRef, {sentTo: FieldValue.arrayUnion(accountId)},
            {merge: true})
        .update(auditRef, {
          status: "accepted",
          failureReason: FieldValue.delete(),
        })
        .update(tokenRef, removePending)
        .commit();
  }

  return {
    registerLotteryPushToken,
    sendLotteryWinnerPush,
    sendLotteryPromotionPush,
  };
}

module.exports = (db, messaging) => {
  const handlers = lotteryWinnerPushHandlers(db, messaging);
  return {
    registerLotteryPushToken: onCall(handlers.registerLotteryPushToken),
    sendLotteryWinnerPush: onDocumentCreated({
      document: "lotteryDrawResults/{lotteryId}",
      retry: true,
      concurrency: 1,
    }, handlers.sendLotteryWinnerPush),
    sendLotteryPromotionPush: onDocumentUpdated({
      document: "lotteryDrawResults/{lotteryId}",
      retry: true,
      concurrency: 1,
    }, handlers.sendLotteryPromotionPush),
  };
};
module.exports.lotteryWinnerPushHandlers = lotteryWinnerPushHandlers;
