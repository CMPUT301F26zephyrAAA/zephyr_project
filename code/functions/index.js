// AI Citation [AI-32], [AI-36]
// OpenAI, ChatGPT assisted with entrant eligibility validation,
// interrupted draw recovery, scheduling, and failure handling.
// AI usage and citations documented in the GitHub Wiki.
// Hiral - [AI-10] OpenAI ChatGPT Add admin owner removal flow
// Hiral - [AI-16] OpenAI ChatGPT Implement admin assigning roles functionality
const {setGlobalOptions} = require("firebase-functions/v2");
const {onSchedule} = require("firebase-functions/v2/scheduler");
const logger = require("firebase-functions/logger");
const admin = require("firebase-admin");
const {FieldValue} = require("firebase-admin/firestore");

// Connect the Cloud Function to our Firebase project.
admin.initializeApp();

const db = admin.firestore();

// Limit how many function instances can run at once.
setGlobalOptions({maxInstances: 1});

Object.assign(exports, require("./lotteryNotifications")(db));
Object.assign(exports, require("./accountActions")(db));
Object.assign(exports, require("./campsiteAvailability")(db));
exports.manageAdminRoles = require("./adminRoles")(db);
Object.assign(exports, require("./imageModeration")(db));
Object.assign(exports, require("./adminMessageLogs")(db));
Object.assign(exports, require("./adminNotificationLogs")(db));
Object.assign(exports,
    require("./indexedNotificationLogs").indexedNotificationHandlers(db));
Object.assign(exports, require("./sharedLotteries")(db));
Object.assign(exports, require("./lotteryActions")(db));
Object.assign(exports, require("./lotteryWinnerPush")(db, admin.messaging()));

/**
 * Returns canonical, unique waiting-list registrations for a lottery.
 *
 * Excludes invalid account IDs, mismatched lottery IDs, noncanonical
 * document IDs, duplicate accounts, and entrants not in WAITING status.
 *
 * @param {Array<Object>} entrantDocs Firestore registration documents.
 * @param {string} lotteryId ID of the lottery.
 * @return {Array<Object>} Eligible registration candidates.
 */
function getEligibleEntrants(entrantDocs, lotteryId) {
  const eligibleEntrants = new Map();

  for (const entrantDoc of entrantDocs) {
    const entrant = entrantDoc.data();
    const accountId = entrant.accountId;

    // Exclude invalid registrations.
    if (entrant.lotteryId !== lotteryId ||
    typeof accountId !== "string" ||
    accountId.trim() === "" ||
    accountId.includes("/") ||
    accountId === "." ||
    accountId === ".." ||
    /^__.*__$/.test(accountId) ||
    Buffer.byteLength(accountId, "utf8") > 1500 ||
    entrant.drawStatus !== "WAITING") {
      continue;
    }

    // Match the registration ID used by the Android application.
    if (entrantDoc.id !== `${lotteryId}_${accountId}`) {
      continue;
    }

    // Keep only one registration per account.
    if (!eligibleEntrants.has(accountId)) {
      eligibleEntrants.set(accountId, {
        ...entrant,
        id: entrantDoc.id,
      });
    }
  }

  return Array.from(eligibleEntrants.values());
}

/**
 * Excludes entrants whose accounts are missing or pending deletion.
 *
 * Supports both standalone Firestore reads and transactional reads
 * when validating eligibility before saving lottery results.
 *
 * @param {Array<Object>} entrants Valid registration candidates.
 * @param {Object|null} transaction Optional Firestore transaction.
 * @return {Promise<Array<Object>>} Entrants with eligible accounts.
 */
async function filterEligibleAccounts(entrants, transaction = null) {
  if (entrants.length === 0) {
    return [];
  }

  const accountRefs = entrants.map(
      (entrant) => db.collection("accounts").doc(entrant.accountId),
  );

  const accountDocs = transaction ?
      await transaction.getAll(...accountRefs) :
      await db.getAll(...accountRefs);

  const eligibleAccountIds = new Set(
      accountDocs
          .filter((accountDoc) =>
            accountDoc.exists &&
            accountDoc.data().deletionPending !== true,
          )
          .map((accountDoc) => accountDoc.id),
  );

  return entrants.filter((entrant) =>
    eligibleAccountIds.has(entrant.accountId),
  );
}
/**
 * Randomly selects winners and puts the remaining entrants in backup order.
 *
 * @param {Array<Object>} entrants Eligible lottery entrants.
 * @param {number} numberOfWinners Maximum number of winners.
 * @return {{winners: Array<Object>, backups: Array<Object>}} Draw results.
 */
function selectWinners(entrants, numberOfWinners) {
  // Shuffle a copy so the original entrant list stays unchanged.
  const shuffled = [...entrants];

  for (let i = shuffled.length - 1; i > 0; i--) {
    const randomIndex = Math.floor(Math.random() * (i + 1));
    [shuffled[i], shuffled[randomIndex]] =
        [shuffled[randomIndex], shuffled[i]];
  }

  // Make sure the winner count is not negative.
  const winnerCount = Math.max(0, numberOfWinners);

  // Pick winners and keep everyone else as backups.
  const winners = shuffled.slice(0, winnerCount);
  const backups = shuffled.slice(winnerCount);

  return {winners, backups};
}


/**
 * Claims a lottery before starting the draw.
 * This prevents two processes from drawing the same lottery.
 *
 * @param {string} lotteryId ID of the lottery.
 * @return {Promise<string|null>} Attempt ID, or null if not ready.
 */
async function claimLotteryDraw(lotteryId) {
  const lotteryRef = db.collection("lottery").doc(lotteryId);
  const resultRef = db.collection("lotteryDrawResults").doc(lotteryId);
  const attemptId = require("crypto").randomUUID();

  return db.runTransaction(async (transaction) => {
    // Read the latest lottery and results before making changes.
    const lotteryDoc = await transaction.get(lotteryRef);
    const resultDoc = await transaction.get(resultRef);

    if (!lotteryDoc.exists || resultDoc.exists) {
      return null;
    }

    const lottery = lotteryDoc.data();

    // Only claim lotteries whose registration period has ended.
    if (lottery.drawCompleted === true ||
        lottery.drawStatus !== "PENDING" ||
        !Number.isFinite(lottery.registrationEnd) ||
        lottery.registrationEnd > Date.now() ||
        await lotteryOwnerRevoked(transaction, lottery)) {
      return null;
    }

    // Mark this draw as processing.
    transaction.update(lotteryRef, {
      drawStatus: "PROCESSING",
      drawAttemptId: attemptId,
      drawStartedAt: Date.now(),
    });

    return attemptId;
  });
}


/**
 * Reads the owner revocation within the draw transaction.
 * @param {FirebaseFirestore.Transaction} transaction Current draw transaction.
 * @param {Object} lottery Saved lottery.
 * @return {Promise<boolean>} Whether this campsite's owner was revoked.
 */
async function lotteryOwnerRevoked(transaction, lottery) {
  const campsiteId = lottery.campsiteId;
  if (
    typeof campsiteId !== "string" || !campsiteId || campsiteId.includes("/")
  ) {
    return false;
  }
  const site = await transaction.get(db.collection("campsite").doc(campsiteId));
  const ownerId = site.get("ownerID");
  if (typeof ownerId !== "string" || !ownerId || ownerId.includes("/")) {
    return false;
  }
  const flag = await transaction.get(
      db.collection("revokedCampsiteOwners").doc(ownerId),
  );
  return flag.exists;
}

/**
 * Releases a lottery claim if the draw fails.
 * Only the attempt that claimed the lottery can release it.
 *
 * @param {string} lotteryId ID of the lottery.
 * @param {string} attemptId ID of the draw attempt.
 * @return {Promise<boolean>} True if the claim was released.
 */
async function releaseLotteryDraw(lotteryId, attemptId) {
  const lotteryRef = db.collection("lottery").doc(lotteryId);
  const resultRef = db.collection("lotteryDrawResults").doc(lotteryId);

  return db.runTransaction(async (transaction) => {
    // Read the lottery and results before updating anything.
    const lotteryDoc = await transaction.get(lotteryRef);
    const resultDoc = await transaction.get(resultRef);

    if (!lotteryDoc.exists || resultDoc.exists) {
      return false;
    }

    const lottery = lotteryDoc.data();

    // Only reset an unfinished draw owned by this attempt.
    if (lottery.drawStatus !== "PROCESSING" ||
        lottery.drawCompleted === true ||
        lottery.drawAttemptId !== attemptId) {
      return false;
    }

    // Allow the scheduler to retry the draw later.
    transaction.update(lotteryRef, {
      drawStatus: "PENDING",
      drawAttemptId: "",
      drawStartedAt: 0,
    });

    return true;
  });
}

/**
 * Recovers unfinished draws with expired or invalid start timestamps.
 *
 * Resets PROCESSING lotteries to PENDING when their processing
 * timeout has expired or their start timestamp is missing or invalid.
 * Preserves completed draws and draws with existing saved results.
 *
 * @param {string} lotteryId ID of the lottery.
 * @return {Promise<boolean>} True if the draw was reset.
 */
async function recoverExpiredLotteryDraw(lotteryId) {
  const lotteryRef = db.collection("lottery").doc(lotteryId);
  const resultRef = db.collection("lotteryDrawResults").doc(lotteryId);
  const timeout = 5 * 60 * 1000;

  return db.runTransaction(async (transaction) => {
    // Check the latest lottery and saved results.
    const lotteryDoc = await transaction.get(lotteryRef);
    const resultDoc = await transaction.get(resultRef);

    if (!lotteryDoc.exists || resultDoc.exists) {
      return false;
    }

    const lottery = lotteryDoc.data();

    // Only recover unfinished draws.
    if (lottery.drawStatus !== "PROCESSING" ||
        lottery.drawCompleted === true) {
      return false;
    }

    // Check whether the draw has a valid start timestamp.
    const hasValidStartTime =
        Number.isFinite(lottery.drawStartedAt) &&
        lottery.drawStartedAt > 0;

    // Do not interrupt a draw within its processing timeout.
    if (hasValidStartTime &&
        Date.now() - lottery.drawStartedAt < timeout) {
      return false;
    }

    // Reset the draw so it can be attempted again.
    transaction.update(lotteryRef, {
      drawStatus: "PENDING",
      drawAttemptId: "",
      drawStartedAt: 0,
    });

    return true;
  });
}


// AI Citation [AI-44]
// Anthropic, Claude Code assisted with the US 01.03.02 not-selected
// notification saved by the lottery draw.
// AI usage and citation documented in the team AI Documentation.
// Limits keep each notification small, so a long name cannot make the
// draw's write fail. The lottery limit matches saveLotterySettings.
const MAX_LOTTERY_NAME_LENGTH = 200;
const MAX_CAMPSITE_NAME_LENGTH = 100;
const MAX_LISTED_CAMPSITES = 3;

/**
 * Shortens text to a maximum number of characters, ending with "…".
 *
 * @param {string} text Text to shorten.
 * @param {number} maxLength Maximum number of characters.
 * @return {string} The text, shortened if needed.
 */
function shorten(text, maxLength) {
  // Count characters, not UTF-16 units, so emoji are not split.
  const characters = Array.from(text);
  if (characters.length <= maxLength) {
    return text;
  }
  return characters.slice(0, maxLength - 1).join("").trimEnd() + "…";
}

/**
 * Joins campsite names for a sentence, such as "A, B, and C".
 *
 * Lists at most three names, each shortened, and counts the rest.
 *
 * @param {Array<string>} names Campsite names.
 * @return {string} Names joined for the message.
 */
function joinCampsiteNames(names) {
  const listed = names.slice(0, MAX_LISTED_CAMPSITES)
      .map((name) => shorten(name, MAX_CAMPSITE_NAME_LENGTH));
  const remaining = names.length - listed.length;
  if (remaining > 0) {
    return `${listed.join(", ")}, and ${remaining} more ` +
      (remaining === 1 ? "campsite" : "campsites");
  }
  if (listed.length <= 2) {
    return listed.join(" and ");
  }
  return listed.slice(0, -1).join(", ") + ", and " + listed[listed.length - 1];
}

/**
 * Builds the message sent to entrants who were not selected.
 *
 * @param {string} lotteryName Lottery name.
 * @param {Array<string>} campsiteNames Names of the lottery's campsites.
 * @return {string} Notification message.
 */
function notSelectedMessage(lotteryName, campsiteNames) {
  const campsites = campsiteNames.length > 0 ?
    joinCampsiteNames(campsiteNames) : "your campsite";
  const name = shorten(lotteryName, MAX_LOTTERY_NAME_LENGTH);
  return `You were not selected in the "${name}" lottery for ` +
    `${campsites}. You are on the backup list in case a spot opens up.`;
}

// Entrants handled per read and per batch write. Each batch stays near
// 1 MB at most, far below Firestore's 10 MiB request limit.
const NOTIFICATION_BATCH_SIZE = 300;

/**
 * Sends the in-app notification to each entrant who was not selected.
 *
 * Runs after the draw is saved, so the number of entrants or the length
 * of names can never stop the draw from completing. The draw marks the
 * lottery with notSelectedNotified: false, and this sets it to true once
 * every notification is written. Each entrant's record has a fixed ID, so
 * a retry after a partial send rewrites the same records without
 * duplicates. Entrants who opted out are recorded as intended recipients
 * but not delivered the notification.
 *
 * @param {string} lotteryId ID of the completed lottery.
 * @return {Promise<number>} Number of notifications written.
 */
async function sendNotSelectedNotifications(lotteryId) {
  const lotteryRef = db.collection("lottery").doc(lotteryId);
  const [lotteryDoc, resultDoc] = await db.getAll(
      lotteryRef,
      db.collection("lotteryDrawResults").doc(lotteryId),
  );
  if (!lotteryDoc.exists || !resultDoc.exists ||
      lotteryDoc.get("drawStatus") !== "COMPLETED" ||
      lotteryDoc.get("notSelectedNotified") !== false) {
    return 0;
  }
  const lottery = lotteryDoc.data();

  // The saved result decides who lost.
  const backupIds = [...new Set(
      (resultDoc.get("backupIds") || []).filter((id) =>
        typeof id === "string" && id.trim() !== "" && !id.includes("/")),
  )];

  // Older lotteries only have campsiteId.
  const campsiteIds = [...new Set(
      (Array.isArray(lottery.campsiteIds) && lottery.campsiteIds.length > 0 ?
        lottery.campsiteIds : [lottery.campsiteId])
          .filter((id) => typeof id === "string" && id.trim() !== ""),
  )];
  const campsites = campsiteIds.length > 0 ?
      await db.getAll(...campsiteIds.map(
          (id) => db.collection("campsite").doc(id),
      )) : [];
  const campsiteNames = campsites
      .map((campsite) => campsite.get("name"))
      .filter((name) => typeof name === "string" && name.trim() !== "")
      .map((name) => name.trim());

  const hasLotteryName = typeof lottery.lotteryName === "string" &&
      lottery.lotteryName.trim() !== "";
  const lotteryName = hasLotteryName ?
      shorten(lottery.lotteryName.trim(), MAX_LOTTERY_NAME_LENGTH) :
      "Campsite lottery";

  // saveLotterySettings requires these, so a fallback means an older or
  // malformed record. Log it and still send the notification.
  if (!hasLotteryName) {
    logger.warn(`Lottery ${lotteryId} has no name for its notification.`);
  }
  if (campsiteNames.length < campsiteIds.length || campsiteIds.length === 0) {
    logger.warn(
        `Lottery ${lotteryId} is missing campsite names for its notification.`,
    );
  }

  const message = notSelectedMessage(lotteryName, campsiteNames);
  for (let i = 0; i < backupIds.length; i += NOTIFICATION_BATCH_SIZE) {
    const ids = backupIds.slice(i, i + NOTIFICATION_BATCH_SIZE);
    const profiles = await db.getAll(
        ...ids.map((id) => db.collection("accounts").doc(id)),
    );
    const batch = db.batch();
    for (const profile of profiles) {
      // A missing preference counts as enabled, as in lotteryNotifications.js.
      const preference = profile.get("notificationsEnabled");
      const enabled = profile.exists &&
        profile.get("deletionPending") !== true &&
        (preference === undefined || preference === null ||
          preference === true);
      batch.set(
          db.collection("lotteryNotifications")
              .doc(`${lotteryId}-not-selected-${profile.id}`),
          {
            lotteryId,
            lotteryName,
            campsiteId: campsiteIds[0] || "",
            // Keeps draw results out of every owner's sent history.
            senderAccountId: "system",
            message,
            allEntrants: false,
            intendedRecipientIds: [profile.id],
            deliveredRecipientIds: enabled ? [profile.id] : [],
            sentAt: FieldValue.serverTimestamp(),
          },
      );
    }
    await batch.commit();
  }

  await lotteryRef.update({notSelectedNotified: true});
  return backupIds.length;
}

// Export the helpers so we can test them separately.
exports.selectWinners = selectWinners;
exports.notSelectedMessage = notSelectedMessage;

/**
 * Atomically saves winners, backups, and completed lottery results.
 *
 * Revalidates draw ownership, registration deadlines, winner limits,
 * entrant eligibility, and the current waiting-list contents before
 * committing the draw results and updating entrant statuses.
 *
 * @param {string} lotteryId ID of the lottery.
 * @param {string} attemptId ID of the current draw attempt.
 * @param {Array<Object>} winners Selected winners.
 * @param {Array<Object>} backups Selected backups.
 * @param {number} numberOfWinners Configured winner count.
 * @return {Promise<void>} Resolves when results are saved.
 */
async function saveLotteryDraw(
    lotteryId, attemptId, winners, backups, numberOfWinners) {
  const lotteryRef = db.collection("lottery").doc(lotteryId);
  const resultRef = db.collection("lotteryDrawResults").doc(lotteryId);

  // Save the lottery results in one transaction.
  return db.runTransaction(async (transaction) => {
    // Read the latest lottery and any existing results.
    const lotteryDoc = await transaction.get(lotteryRef);
    const resultDoc = await transaction.get(resultRef);

    // Do not save results if the lottery no longer exists
    // or if another draw has already saved results.
    if (!lotteryDoc.exists || resultDoc.exists) {
      throw new Error("Lottery missing or results already exist");
    }

    const lottery = lotteryDoc.data();

    // Make sure this attempt still owns the draw.
    if (lottery.drawStatus !== "PROCESSING" ||
        lottery.drawCompleted === true ||
        lottery.drawAttemptId !== attemptId) {
      throw new Error("Lottery draw claim is no longer valid");
    }

    // Check that registration has ended and the winner count is unchanged.
    if (!Number.isFinite(lottery.registrationEnd) ||
        lottery.registrationEnd > Date.now() ||
        lottery.numberOfWinners !== numberOfWinners ||
        await lotteryOwnerRevoked(transaction, lottery)) {
      throw new Error("Lottery settings changed during the draw");
    }

    // Combine winners and backups for validation.
    const selectedEntrants = [...winners, ...backups];

    // Make sure each account appears only once.
    const accountIds = selectedEntrants.map(
        (entrant) => entrant.accountId,
    );

    if (new Set(accountIds).size !== accountIds.length) {
      throw new Error("Duplicate accounts in lottery draw");
    }

    // Check the configured number of winners.
    if (!Number.isInteger(numberOfWinners) ||
        numberOfWinners < 0 ||
        winners.length !== Math.min(
            numberOfWinners, selectedEntrants.length,
        )) {
      throw new Error("Invalid winner selection");
    }

    // Read the latest waiting list records.
    const entrantRefs = selectedEntrants.map(
        (entrant) => db.collection("waitingList").doc(entrant.id),
    );

    // Only load entrant documents if the lottery has registrations.
    const entrantDocs = entrantRefs.length > 0 ?
        await transaction.getAll(...entrantRefs) : [];

    // Make sure every selected entrant is still eligible.
    for (let i = 0; i < entrantDocs.length; i++) {
      const entrantDoc = entrantDocs[i];
      const selected = selectedEntrants[i];

      if (!entrantDoc.exists) {
        throw new Error("Lottery entrant no longer exists");
      }

      const entrant = entrantDoc.data();

      if (entrant.lotteryId !== lotteryId ||
          entrant.accountId !== selected.accountId ||
          entrant.drawStatus !== "WAITING" ||
          typeof entrant.accountId !== "string" ||
          entrant.accountId.trim() === "") {
        throw new Error("Lottery entrant is no longer eligible");
      }
    }

    // Recheck the eligible waiting list inside the transaction.
    const currentEntrants = await transaction.get(
        db.collection("waitingList")
            .where("lotteryId", "==", lotteryId),
    );

    const currentRegistrationCandidates = getEligibleEntrants(
        currentEntrants.docs,
        lotteryId,
    );

    const currentEligibleEntrants = await filterEligibleAccounts(
        currentRegistrationCandidates,
        transaction,
    );

    const currentEligibleIds = new Map(
        currentEligibleEntrants.map(
            (entrant) => [entrant.id, entrant.accountId],
        ),
    );

    // Verify that the same eligible registrations are present.
    if (currentEligibleEntrants.length !== selectedEntrants.length ||
        selectedEntrants.some((entrant) =>
          currentEligibleIds.get(entrant.id) !== entrant.accountId,
        )) {
      throw new Error("Eligible waiting list changed during the draw");
    }

    // Update the selected winners.
    for (const winner of winners) {
      const winnerRef = db.collection("waitingList").doc(winner.id);

      transaction.update(winnerRef, {
        drawStatus: "WINNER",
        backupPosition: 0,
      });
    }

    // Save each backup's status and position.
    for (let i = 0; i < backups.length; i++) {
      const backupRef = db.collection("waitingList").doc(backups[i].id);

      transaction.update(backupRef, {
        drawStatus: "BACKUP",
        backupPosition: i + 1,
      });
    }

    // Record when the draw finished.
    const completedAt = Date.now();

    // Save the draw summary.
    transaction.set(resultRef, {
      lotteryId: lotteryId,
      winnerIds: winners.map((winner) => winner.accountId),
      backupIds: backups.map((backup) => backup.accountId),
      winnerCount: winners.length,
      backupCount: backups.length,
      completedAt: completedAt,
    });

    // Mark the lottery as completed. Losers' notifications are sent after
    // this transaction commits, so their size cannot affect the draw.
    transaction.update(lotteryRef, {
      drawCompleted: true,
      drawCompletedAt: completedAt,
      drawStatus: "COMPLETED",
      drawStartedAt: 0,
      ...(backups.length > 0 ? {notSelectedNotified: false} : {}),
    });
  });
}


/**
 * Scheduled Cloud Function responsible for automatic lottery draws.
 *
 * Configured to run every minute independently of the Android app.
 * Recovers interrupted draws, identifies lotteries whose registration
 * periods have ended, claims each eligible lottery, randomly selects
 * winners and backups, and persists the results in Firestore.
 *
 * Handles individual lottery failures without interrupting the
 * processing of other lotteries and releases failed draw claims
 * so they can be retried during subsequent scheduled invocations.
 */
exports.automaticLotteryDraw = onSchedule(
    {
      schedule: "* * * * *",
      timeZone: "America/Edmonton",
      maxInstances: 1,
    },

    async () => {
      logger.info("Checking for lotteries ready for drawing.");

      // Get the current time in milliseconds.
      const currentTime = Date.now();

      // Find draws that were interrupted while processing.
      const processingSnapshot = await db.collection("lottery")
          .where("drawStatus", "==", "PROCESSING")
          .get();

      // Reset draws that have been stuck for too long.
      for (const document of processingSnapshot.docs) {
        try {
          const recovered = await recoverExpiredLotteryDraw(document.id);

          if (recovered) {
            logger.info(`Recovered interrupted lottery ${document.id}`);
          }
        } catch (error) {
          logger.error(
              `Failed to recover lottery ${document.id}:`,
              error,
          );
        }
      }

      // Finish not-selected notifications that an earlier run did not.
      const unsentSnapshot = await db.collection("lottery")
          .where("drawStatus", "==", "COMPLETED")
          .where("notSelectedNotified", "==", false)
          .get();

      for (const document of unsentSnapshot.docs) {
        try {
          const sent = await sendNotSelectedNotifications(document.id);
          logger.info(
              `Lottery ${document.id}: ${sent} not-selected ` +
              "notifications sent.",
          );
        } catch (error) {
          logger.error(
              `Failed to send notifications for lottery ${document.id}:`,
              error,
          );
        }
      }

      // Find lotteries that are still pending.
      const snapshot = await db.collection("lottery")
          .where("drawStatus", "==", "PENDING")
          .get();

      // Check which lotteries have finished registration.
      for (const document of snapshot.docs) {
        const lottery = document.data();

        if (lottery.registrationEnd <= currentTime &&
            lottery.drawCompleted !== true) {
          logger.info(`Lottery ${document.id} is ready for drawing.`);

          // Claim this lottery before preparing the draw.
          let attemptId;

          try {
            attemptId = await claimLotteryDraw(document.id);
          } catch (error) {
            logger.error(`Failed to claim lottery ${document.id}:`, error);
            continue;
          }

          // Skip if another process has already claimed the lottery.
          if (!attemptId) {
            logger.info(`Lottery ${document.id} was already claimed.`);
            continue;
          }

          try {
            // Load all registrations for this lottery.
            const entrantsSnapshot = await db.collection("waitingList")
                .where("lotteryId", "==", document.id)
                .get();

            // Only include valid, unique waiting-list registrations.
            const registrationCandidates = getEligibleEntrants(
                entrantsSnapshot.docs,
                document.id,
            );

            const eligibleEntrants = await filterEligibleAccounts(
                registrationCandidates,
            );

            // Log excluded registrations without failing the draw.
            const excludedCount =
                entrantsSnapshot.size - eligibleEntrants.length;

            if (excludedCount > 0) {
              logger.warn(
                  `Lottery ${document.id}: ` +
                  `${excludedCount} invalid registrations excluded.`,
              );
            }

            // Check that the winner count is valid.
            if (!Number.isInteger(lottery.numberOfWinners) ||
                lottery.numberOfWinners < 0) {
              throw new Error(
                  `Invalid winner count for lottery ${document.id}`);
            }

            // Randomly select winners and backups.
            const {winners, backups} = selectWinners(
                eligibleEntrants,
                lottery.numberOfWinners,
            );

            logger.info(
                `Lottery ${document.id}: ${winners.length} winners, ` +
                `${backups.length} backups selected.`,
            );

            // Save the winners, backups, and completed lottery.
            await saveLotteryDraw(
                document.id,
                attemptId,
                winners,
                backups,
                lottery.numberOfWinners,
            );

            logger.info(`Lottery ${document.id} draw completed successfully.`);
          } catch (error) {
            logger.error(`Lottery ${document.id} draw failed:`, error);

            // Release the claim so the scheduler can retry later.
            try {
              await releaseLotteryDraw(document.id, attemptId);
            } catch (releaseError) {
              logger.error("Failed to release lottery claim:", releaseError);
            }
            continue;
          }

          // The draw is saved. A failed send is retried on the next run.
          try {
            const sent = await sendNotSelectedNotifications(document.id);
            logger.info(
                `Lottery ${document.id}: ${sent} not-selected ` +
                "notifications sent.",
            );
          } catch (error) {
            logger.error(
                `Failed to send notifications for lottery ${document.id}:`,
                error,
            );
          }
        }
      }
    },
);
