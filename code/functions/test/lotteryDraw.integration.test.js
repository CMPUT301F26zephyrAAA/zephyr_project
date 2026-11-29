// AI Citation [AI-38]
// OpenAI, ChatGPT assisted with Cloud Function integration tests,
// Firestore test fixtures, and regression testing.
// AI usage and citation documented in the GitHub Wiki.
const {test} = require("node:test");
const assert = require("node:assert/strict");
const {randomUUID} = require("node:crypto");
const admin = require("firebase-admin");

// Never allow these tests to connect to production Firestore.
if (process.env.FIRESTORE_EMULATOR_HOST !== "127.0.0.1:8080" ||
    process.env.GCLOUD_PROJECT !== "demo-zephyr") {
  throw new Error("Integration tests require the local demo-zephyr emulator.");
}

admin.initializeApp({projectId: "demo-zephyr"});

const db = admin.firestore();
const schedulerUrl =
    "http://127.0.0.1:5001/demo-zephyr/us-central1/" +
    "automaticLotteryDraw-0";

/**
 * Invokes the scheduled lottery function locally.
 * @return {Promise<void>}
 */
async function runDraw() {
  const response = await fetch(schedulerUrl, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      "X-CloudScheduler": "true",
    },
    body: "{}",
  });

  assert.equal(response.status, 200);
}

/**
 * Creates an isolated lottery fixture.
 * @param {Object} t Node test context.
 * @param {Object} options Lottery configuration.
 * @return {Promise<Object>} Created fixture.
 */
async function createLottery(t, options = {}) {
  const lotteryId = `integration-${randomUUID()}`;
  const entrantCount = options.entrantCount == null ?
      5 : options.entrantCount;
  const numberOfWinners = options.numberOfWinners == null ?
      2 : options.numberOfWinners;

  const lotteryRef = db.collection("lottery").doc(lotteryId);
  const resultRef = db.collection("lotteryDrawResults").doc(lotteryId);
  const refs = [lotteryRef, resultRef];
  const entrants = [];

  t.after(async () => {
    for (const ref of refs.reverse()) {
      await ref.delete();
    }
  });

  const lottery = {
    id: lotteryId,
    campsiteId: `campsite-${lotteryId}`,
    registrationStart: Date.now() - 3600000,
    registrationEnd: Date.now() - 60000,
    numberOfWinners,
    entrantCount,
    drawStatus: "PENDING",
    drawCompleted: false,
    drawStartedAt: 0,
    drawAttemptId: "",
    ...options.lottery,
  };

  if (options.omitStartTime) {
    delete lottery.drawStartedAt;
  }

  await lotteryRef.set(lottery);

  for (let i = 0; i < entrantCount; i++) {
    const accountId = options.accountIds ?
        options.accountIds[i] : `${lotteryId}-entrant-${i}`;
    const registrationId = `${lotteryId}_${accountId}`;

    const accountRef = db.collection("accounts").doc(accountId);
    const registrationRef =
        db.collection("waitingList").doc(registrationId);
    const notificationRef = db.collection("lotteryNotifications")
        .doc(`${lotteryId}-not-selected-${accountId}`);

    refs.push(accountRef, registrationRef, notificationRef);

    await accountRef.set({
      id: accountId,
      userType: ["entrant", "owner"],
      deletionPending: false,
      notificationsEnabled: true,
    });

    await registrationRef.set({
      id: registrationId,
      lotteryId,
      accountId,
      joinedAt: Date.now() - 120000,
      drawStatus: "WAITING",
      backupPosition: 0,
    });

    entrants.push({
      accountId,
      accountRef,
      registrationRef,
      notificationRef,
    });
  }

  return {
    lotteryId,
    lotteryRef,
    resultRef,
    entrants,
    refs,
  };
}

/**
 * Checks persisted lottery results and registration statuses.
 * @param {Object} fixture Lottery fixture.
 * @param {Array<Object>} eligible Eligible entrants.
 * @param {number} winnerCount Expected winners.
 * @return {Promise<Object>} Saved result.
 */
async function verifyResults(fixture, eligible, winnerCount) {
  const lotteryDoc = await fixture.lotteryRef.get();
  const resultDoc = await fixture.resultRef.get();

  assert.equal(lotteryDoc.get("drawCompleted"), true);
  assert.equal(lotteryDoc.get("drawStatus"), "COMPLETED");
  assert.equal(lotteryDoc.get("drawStartedAt"), 0);
  assert.equal(resultDoc.exists, true);

  const result = resultDoc.data();

  assert.equal(result.winnerIds.length, winnerCount);
  assert.equal(result.backupIds.length, eligible.length - winnerCount);
  assert.equal(result.winnerCount, result.winnerIds.length);
  assert.equal(result.backupCount, result.backupIds.length);

  const selectedIds = [...result.winnerIds, ...result.backupIds];

  assert.equal(new Set(selectedIds).size, selectedIds.length);

  assert.deepEqual(
      [...selectedIds].sort(),
      eligible.map((entrant) => entrant.accountId).sort(),
  );

  for (const entrant of eligible) {
    const registration = await entrant.registrationRef.get();

    if (result.winnerIds.includes(entrant.accountId)) {
      assert.equal(registration.get("drawStatus"), "WINNER");
      assert.equal(registration.get("backupPosition"), 0);
    } else {
      assert.equal(registration.get("drawStatus"), "BACKUP");
      assert.equal(
          registration.get("backupPosition"),
          result.backupIds.indexOf(entrant.accountId) + 1,
      );
    }
  }

  return result;
}

test("draws configured winners and persists backups", async (t) => {
  const fixture = await createLottery(t);

  await runDraw();

  await verifyResults(fixture, fixture.entrants, 2);
});

test("does not repeat a completed draw", async (t) => {
  const fixture = await createLottery(t);

  await runDraw();

  const first = await verifyResults(fixture, fixture.entrants, 2);

  await runDraw();

  const second = await verifyResults(fixture, fixture.entrants, 2);

  assert.deepEqual(second, first);
});

test("handles fewer entrants than available spots", async (t) => {
  const fixture = await createLottery(t, {
    entrantCount: 2,
    numberOfWinners: 5,
  });

  await runDraw();

  await verifyResults(fixture, fixture.entrants, 2);
});

test("completes a lottery with no entrants", async (t) => {
  const fixture = await createLottery(t, {
    entrantCount: 0,
  });

  await runDraw();

  await verifyResults(fixture, [], 0);
});

test("does not draw before registration closes", async (t) => {
  const fixture = await createLottery(t, {
    lottery: {
      registrationEnd: Date.now() + 3600000,
    },
  });

  await runDraw();

  const lottery = await fixture.lotteryRef.get();
  const result = await fixture.resultRef.get();

  assert.equal(lottery.get("drawStatus"), "PENDING");
  assert.equal(lottery.get("drawCompleted"), false);
  assert.equal(result.exists, false);
});

test("never draws or recovers a cancelled lottery", async (t) => {
  const fixture = await createLottery(t, {
    lottery: {
      drawStatus: "CANCELLED",
      drawStartedAt: Date.now() - 3600000,
      drawAttemptId: "cancelled-attempt",
    },
  });

  await runDraw();

  const lottery = await fixture.lotteryRef.get();
  assert.equal(lottery.get("drawStatus"), "CANCELLED");
  assert.equal(lottery.get("drawCompleted"), false);
  assert.equal((await fixture.resultRef.get()).exists, false);
  for (const entrant of fixture.entrants) {
    const registration = await entrant.registrationRef.get();
    assert.equal(registration.get("drawStatus"), "WAITING");
  }
});

test("excludes registrations with blank account IDs", async (t) => {
  const fixture = await createLottery(t);

  await fixture.entrants[0].registrationRef.update({
    accountId: "",
  });

  await runDraw();

  await verifyResults(fixture, fixture.entrants.slice(1), 2);
});

test("excludes noncanonical duplicate registrations", async (t) => {
  const fixture = await createLottery(t);

  const duplicateRef = db.collection("waitingList")
      .doc(`duplicate-${fixture.lotteryId}`);

  fixture.refs.push(duplicateRef);

  const original = await fixture.entrants[0].registrationRef.get();

  await duplicateRef.set({
    ...original.data(),
    id: duplicateRef.id,
  });

  await runDraw();

  await verifyResults(fixture, fixture.entrants, 2);

  const duplicate = await duplicateRef.get();

  assert.equal(duplicate.get("drawStatus"), "WAITING");
});

test("excludes entrants with deleted accounts", async (t) => {
  const fixture = await createLottery(t);

  await fixture.entrants[0].accountRef.delete();

  await runDraw();

  await verifyResults(fixture, fixture.entrants.slice(1), 2);
});

test("excludes accounts pending deletion", async (t) => {
  const fixture = await createLottery(t);

  await fixture.entrants[0].accountRef.update({
    deletionPending: true,
  });

  await runDraw();

  await verifyResults(fixture, fixture.entrants.slice(1), 2);
});

test("excludes registrations that are not WAITING", async (t) => {
  const fixture = await createLottery(t);

  await fixture.entrants[0].registrationRef.update({
    drawStatus: "DECLINED",
  });

  await runDraw();

  await verifyResults(fixture, fixture.entrants.slice(1), 2);
});

test("completes when all entrants are ineligible", async (t) => {
  const fixture = await createLottery(t);

  for (const entrant of fixture.entrants) {
    await entrant.accountRef.update({
      deletionPending: true,
    });
  }

  await runDraw();

  await verifyResults(fixture, [], 0);
});

test("recovers an expired processing draw", async (t) => {
  const fixture = await createLottery(t, {
    lottery: {
      drawStatus: "PROCESSING",
      drawAttemptId: "expired-attempt",
      drawStartedAt: Date.now() - 600000,
    },
  });

  await runDraw();

  await verifyResults(fixture, fixture.entrants, 2);
});

test("does not reset an active processing draw", async (t) => {
  const fixture = await createLottery(t, {
    lottery: {
      drawStatus: "PROCESSING",
      drawAttemptId: "active-attempt",
      drawStartedAt: Date.now(),
    },
  });

  await runDraw();

  const lottery = await fixture.lotteryRef.get();
  const result = await fixture.resultRef.get();

  assert.equal(lottery.get("drawStatus"), "PROCESSING");
  assert.equal(lottery.get("drawAttemptId"), "active-attempt");
  assert.equal(result.exists, false);
});

test("recovers a legacy draw with no start timestamp", async (t) => {
  const fixture = await createLottery(t, {
    omitStartTime: true,
    lottery: {
      drawStatus: "PROCESSING",
      drawAttemptId: "legacy-attempt",
    },
  });

  await runDraw();

  await verifyResults(fixture, fixture.entrants, 2);
});

test("recovers a legacy draw with zero start timestamp", async (t) => {
  const fixture = await createLottery(t, {
    lottery: {
      drawStatus: "PROCESSING",
      drawAttemptId: "legacy-attempt",
      drawStartedAt: 0,
    },
  });

  await runDraw();

  await verifyResults(fixture, fixture.entrants, 2);
});

test("excludes invalid Firestore account document IDs", async (t) => {
  const fixture = await createLottery(t);

  const invalidIds = [".", "..", "__invalid__"];

  for (const accountId of invalidIds) {
    const ref = db.collection("waitingList")
        .doc(`${fixture.lotteryId}_${accountId}`);

    fixture.refs.push(ref);

    await ref.set({
      lotteryId: fixture.lotteryId,
      accountId,
      drawStatus: "WAITING",
      backupPosition: 0,
    });
  }

  await runDraw();

  await verifyResults(fixture, fixture.entrants, 2);
});

test("repeated concurrent requests preserve unique results", async (t) => {
  const fixture = await createLottery(t);

  await Promise.all([runDraw(), runDraw()]);

  const first = await verifyResults(fixture, fixture.entrants, 2);

  await runDraw();

  const second = await verifyResults(fixture, fixture.entrants, 2);

  assert.deepEqual(first, second);
});

test("an invalid lottery does not block other lotteries", async (t) => {
  const invalid = await createLottery(t, {
    numberOfWinners: -1,
  });

  const valid = await createLottery(t);

  await runDraw();

  await verifyResults(valid, valid.entrants, 2);

  const invalidLottery = await invalid.lotteryRef.get();
  const invalidResult = await invalid.resultRef.get();

  assert.equal(invalidLottery.get("drawStatus"), "PENDING");
  assert.equal(invalidLottery.get("drawCompleted"), false);
  assert.equal(invalidLottery.get("drawAttemptId"), "");
  assert.equal(invalidResult.exists, false);
});

// AI Citation [AI-44]
// Anthropic, Claude Code assisted with the US 01.03.02 not-selected
// notification tests.
// AI usage and citation documented in the team AI Documentation.
/**
 * Creates a campsite for a lottery fixture.
 * @param {Object} t Node test context.
 * @param {string|undefined} name Campsite name, or undefined for none.
 * @return {Promise<string>} Campsite ID.
 */
async function createCampsite(t, name) {
  const ref = db.collection("campsite").doc(`campsite-${randomUUID()}`);
  t.after(() => ref.delete());
  await ref.set(name === undefined ? {} : {name});
  return ref.id;
}

/**
 * Reads the not-selected notification saved for an entrant.
 * @param {Object} entrant Fixture entrant.
 * @return {Promise<Object|undefined>} Saved notification, if any.
 */
async function notificationFor(entrant) {
  return (await entrant.notificationRef.get()).data();
}

/**
 * Splits fixture entrants by the saved draw result.
 * @param {Object} fixture Lottery fixture.
 * @param {Object} result Saved draw result.
 * @return {{winners: Array<Object>, losers: Array<Object>}} Entrants.
 */
function splitByResult(fixture, result) {
  return {
    winners: fixture.entrants.filter(
        (entrant) => result.winnerIds.includes(entrant.accountId)),
    losers: fixture.entrants.filter(
        (entrant) => result.backupIds.includes(entrant.accountId)),
  };
}

test("notifies each entrant who was not selected", async (t) => {
  const campsiteId = await createCampsite(t, "Lakeview");
  const fixture = await createLottery(t, {
    lottery: {lotteryName: "Spring Draw", campsiteId},
  });

  await runDraw();

  const result = await verifyResults(fixture, fixture.entrants, 2);
  const {winners, losers} = splitByResult(fixture, result);
  assert.equal(losers.length, 3);

  for (const loser of losers) {
    const notification = await notificationFor(loser);
    assert.deepEqual(notification.intendedRecipientIds, [loser.accountId]);
    assert.deepEqual(notification.deliveredRecipientIds, [loser.accountId]);
    assert.equal(notification.lotteryId, fixture.lotteryId);
    assert.equal(notification.lotteryName, "Spring Draw");
    assert.equal(notification.campsiteId, campsiteId);
    assert.equal(notification.senderAccountId, "system");
    assert.equal(
        notification.message,
        "You were not selected in the \"Spring Draw\" lottery for " +
        "Lakeview. You are on the backup list in case a spot opens up.",
    );
    assert.ok(notification.sentAt);
  }
  for (const winner of winners) {
    assert.equal(await notificationFor(winner), undefined);
  }
});

test("does not deliver the notification to opted-out entrants",
    async (t) => {
      const fixture = await createLottery(t, {
        entrantCount: 3,
        numberOfWinners: 1,
      });
      // Opt everyone out, so whoever loses has opted out.
      for (const entrant of fixture.entrants) {
        await entrant.accountRef.update({notificationsEnabled: false});
      }

      await runDraw();

      const result = await verifyResults(fixture, fixture.entrants, 1);
      const {losers} = splitByResult(fixture, result);
      assert.equal(losers.length, 2);
      for (const loser of losers) {
        const notification = await notificationFor(loser);
        assert.deepEqual(notification.intendedRecipientIds, [loser.accountId]);
        assert.deepEqual(notification.deliveredRecipientIds, []);

        // The result is still saved for the app to show.
        const registration = await loser.registrationRef.get();
        assert.equal(registration.get("drawStatus"), "BACKUP");
      }
    });

test("names every campsite and falls back when names are missing",
    async (t) => {
      const first = await createCampsite(t, "Lakeview");
      const second = await createCampsite(t, "Pine Ridge");
      const unnamed = await createCampsite(t);
      const shared = await createLottery(t, {
        entrantCount: 2,
        numberOfWinners: 1,
        lottery: {
          lotteryName: "Spring Draw",
          campsiteId: first,
          campsiteIds: [first, second, unnamed],
        },
      });
      const legacy = await createLottery(t, {
        entrantCount: 2,
        numberOfWinners: 1,
        lottery: {campsiteId: unnamed},
      });

      await runDraw();

      const sharedResult = await verifyResults(shared, shared.entrants, 1);
      const [sharedLoser] = splitByResult(shared, sharedResult).losers;
      assert.match(
          (await notificationFor(sharedLoser)).message,
          / for Lakeview and Pine Ridge\. /,
      );

      const legacyResult = await verifyResults(legacy, legacy.entrants, 1);
      const [legacyLoser] = splitByResult(legacy, legacyResult).losers;
      const legacyNotification = await notificationFor(legacyLoser);
      assert.equal(legacyNotification.lotteryName, "Campsite lottery");
      assert.match(
          legacyNotification.message,
          new RegExp("^You were not selected in the \"Campsite lottery\" " +
              "lottery for your campsite\\. "),
      );
    });

test("a repeated draw keeps one notification per entrant", async (t) => {
  const fixture = await createLottery(t);

  await Promise.all([runDraw(), runDraw()]);
  const result = await verifyResults(fixture, fixture.entrants, 2);
  const {losers} = splitByResult(fixture, result);
  const first = await Promise.all(losers.map(notificationFor));
  await runDraw();
  const second = await Promise.all(losers.map(notificationFor));

  assert.deepEqual(second, first);
  const saved = await db.collection("lotteryNotifications")
      .where("lotteryId", "==", fixture.lotteryId).get();
  assert.equal(saved.size, losers.length);
});

test("sends no notification when every entrant wins", async (t) => {
  const fixture = await createLottery(t, {
    entrantCount: 2,
    numberOfWinners: 2,
  });

  await runDraw();

  await verifyResults(fixture, fixture.entrants, 2);
  const saved = await db.collection("lotteryNotifications")
      .where("lotteryId", "==", fixture.lotteryId).get();
  assert.equal(saved.size, 0);
});

test("the inbox shows the notification unless the entrant opted out",
    async (t) => {
      const uids = [randomUUID(), randomUUID(), randomUUID()];
      const fixture = await createLottery(t, {
        entrantCount: 3,
        numberOfWinners: 1,
        accountIds: uids.map((uid) => `auth_${uid}`),
        lottery: {lotteryName: "Spring Draw"},
      });

      await runDraw();

      const result = await verifyResults(fixture, fixture.entrants, 1);
      const {winners, losers} = splitByResult(fixture, result);
      const [enabled, optedOut] = losers;
      await optedOut.accountRef.update({notificationsEnabled: false});

      const fft =
          require("firebase-functions-test")({projectId: "demo-zephyr"});
      t.after(() => fft.cleanup());
      const {listReceivedLotteryNotifications} =
          require("../lotteryNotifications")(db);
      const listReceived = fft.wrap(listReceivedLotteryNotifications);
      const inbox = (entrant) => listReceived({
        data: {accountId: entrant.accountId},
        auth: {uid: entrant.accountId.slice("auth_".length)},
      });

      const received = await inbox(enabled);
      assert.deepEqual(
          received.map((entry) => [entry.id, entry.lotteryName]),
          [[enabled.notificationRef.id, "Spring Draw"]],
      );
      assert.match(received[0].message, /^You were not selected in the /);

      // Opting out after the draw also hides the notification.
      assert.deepEqual(await inbox(optedOut), []);
      assert.deepEqual(await inbox(winners[0]), []);
    });

test("completes the draw when names are very long", async (t) => {
  const campsiteIds = [];
  for (let i = 0; i < 5; i++) {
    campsiteIds.push(await createCampsite(t, `${i}`.repeat(250000)));
  }
  const fixture = await createLottery(t, {
    numberOfWinners: 1,
    lottery: {
      lotteryName: "L".repeat(5000),
      campsiteId: campsiteIds[0],
      campsiteIds,
    },
  });

  await runDraw();

  const result = await verifyResults(fixture, fixture.entrants, 1);
  const {losers} = splitByResult(fixture, result);
  for (const loser of losers) {
    const notification = await notificationFor(loser);
    assert.equal(Array.from(notification.lotteryName).length, 200);
    assert.match(notification.message, /, and 2 more campsites\. /);
    assert.ok(notification.message.length < 1000);
  }
});

/**
 * Creates a lottery with many entrants using batched writes.
 * @param {Object} t Node test context.
 * @param {number} entrantCount Number of entrants.
 * @param {Object} lottery Lottery fields to add.
 * @return {Promise<Object>} Lottery ID, its reference, and account IDs.
 */
async function createLargeLottery(t, entrantCount, lottery) {
  const lotteryId = `integration-large-${randomUUID()}`;
  const lotteryRef = db.collection("lottery").doc(lotteryId);
  const refs = [lotteryRef, db.collection("lotteryDrawResults").doc(lotteryId)];
  const accountIds = [];
  await lotteryRef.set({
    id: lotteryId,
    registrationStart: Date.now() - 3600000,
    registrationEnd: Date.now() - 60000,
    numberOfWinners: 1,
    entrantCount,
    drawStatus: "PENDING",
    drawCompleted: false,
    drawStartedAt: 0,
    drawAttemptId: "",
    ...lottery,
  });
  for (let start = 0; start < entrantCount; start += 400) {
    const batch = db.batch();
    for (let i = start; i < Math.min(start + 400, entrantCount); i++) {
      const accountId = `${lotteryId}-entrant-${i}`;
      const registrationId = `${lotteryId}_${accountId}`;
      const accountRef = db.collection("accounts").doc(accountId);
      const registrationRef = db.collection("waitingList").doc(registrationId);
      const notificationRef = db.collection("lotteryNotifications")
          .doc(`${lotteryId}-not-selected-${accountId}`);
      refs.push(accountRef, registrationRef, notificationRef);
      accountIds.push(accountId);
      batch.set(accountRef, {
        id: accountId,
        userType: ["entrant", "owner"],
        deletionPending: false,
        notificationsEnabled: true,
      });
      batch.set(registrationRef, {
        id: registrationId,
        lotteryId,
        accountId,
        joinedAt: Date.now() - 120000,
        drawStatus: "WAITING",
        backupPosition: 0,
      });
    }
    await batch.commit();
  }
  t.after(async () => {
    for (let start = 0; start < refs.length; start += 400) {
      const batch = db.batch();
      refs.slice(start, start + 400).forEach((ref) => batch.delete(ref));
      await batch.commit();
    }
  });
  return {lotteryId, lotteryRef, accountIds};
}

test("completes a large draw whose notifications exceed one request",
    async (t) => {
      // Four-byte characters make each notification about 3 KB, so 4,000
      // losers need over 10 MiB, more than one Firestore request allows.
      // The emulator does not enforce that limit, so this checks that a
      // large draw completes and every loser gets exactly one notification.
      const campsiteIds = [];
      for (let i = 0; i < 3; i++) {
        campsiteIds.push(await createCampsite(t, "🏕".repeat(100)));
      }
      const fixture = await createLargeLottery(t, 4001, {
        lotteryName: "🏕".repeat(200),
        campsiteId: campsiteIds[0],
        campsiteIds,
      });

      await runDraw();

      const lottery = await fixture.lotteryRef.get();
      assert.equal(lottery.get("drawStatus"), "COMPLETED");
      assert.equal(lottery.get("notSelectedNotified"), true);
      const result = (await db.collection("lotteryDrawResults")
          .doc(fixture.lotteryId).get()).data();
      assert.equal(result.backupIds.length, 4000);
      const saved = await db.collection("lotteryNotifications")
          .where("lotteryId", "==", fixture.lotteryId).count().get();
      assert.equal(saved.data().count, 4000);
    });

test("a later run finishes notifications an earlier run did not send",
    async (t) => {
      const fixture = await createLottery(t, {
        entrantCount: 3,
        numberOfWinners: 1,
        lottery: {
          lotteryName: "Spring Draw",
          drawStatus: "COMPLETED",
          drawCompleted: true,
          notSelectedNotified: false,
        },
      });
      const [winner, ...losers] = fixture.entrants;
      // The draw saved its result, but its notifications were never sent.
      await fixture.resultRef.set({
        lotteryId: fixture.lotteryId,
        winnerIds: [winner.accountId],
        backupIds: losers.map((loser) => loser.accountId),
      });

      await runDraw();

      for (const loser of losers) {
        const notification = await notificationFor(loser);
        assert.deepEqual(notification.deliveredRecipientIds, [loser.accountId]);
      }
      assert.equal(await notificationFor(winner), undefined);
      assert.equal(
          (await fixture.lotteryRef.get()).get("notSelectedNotified"), true);

      // Sending again rewrites the same records instead of adding more.
      await fixture.lotteryRef.update({notSelectedNotified: false});
      await runDraw();
      const saved = await db.collection("lotteryNotifications")
          .where("lotteryId", "==", fixture.lotteryId).get();
      assert.equal(saved.size, losers.length);
    });
