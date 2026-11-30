// Tests token registration and winner delivery against local Firestore.
// AI Citation [AI-15-Bhav]
// OpenAI, Codex, US 01.03.01, 2026-11-28.
// See the team AI Documentation.
// Hiral - [AI-14] OpenAI ChatGPT Implementing Notification Logs
const {test, after} = require("node:test");
const assert = require("node:assert/strict");
const {randomUUID} = require("node:crypto");
const {initializeApp, deleteApp} = require("firebase-admin/app");
const {getFirestore, Timestamp} = require("firebase-admin/firestore");
const lotteryWinnerPush = require("../lotteryWinnerPush");
const {lotteryWinnerPushHandlers} = lotteryWinnerPush;
const accountActions = require("../accountActions");
const {sharedLotteryHandlers} = require("../sharedLotteries");

if (!/^127\.0\.0\.1:\d+$/.test(process.env.FIRESTORE_EMULATOR_HOST ?? "")) {
  throw new Error("Winner push tests require the local Firestore emulator.");
}
const app = initializeApp({projectId: "demo-zephyr-winner-push"});
const db = getFirestore(app);
after(() => deleteApp(app));

/**
 * Creates an isolated test fixture that cleans up its documents.
 * @param {Object} t Node test context.
 * @return {Function} Factory for documents in this fixture.
 */
function fixtureDocs(t) {
  const suffix = randomUUID();
  const refs = [];
  t.after(() => Promise.all(refs.map((ref) => ref.delete())));
  return (collection, key) => {
    const ref = db.collection(collection).doc(key + "-" + suffix);
    refs.push(ref);
    return ref;
  };
}

test("registers only the signed-in profile and replaces a rotated token",
    async (t) => {
      const doc = fixtureDocs(t);
      const profile = doc("accounts", "auth_entrant");
      const token = doc("lotteryPushTokens", "auth_entrant");
      const {registerLotteryPushToken: register} =
        lotteryWinnerPushHandlers(db, {});
      const auth = {uid: profile.id.slice("auth_".length)};
      const data = {accountId: profile.id, token: "first-token"};

      await profile.set({notificationsEnabled: true});
      await assert.rejects(register({data}), {code: "unauthenticated"});
      await assert.rejects(register({
        auth, data: {...data, accountId: "auth_someone_else"},
      }), {code: "permission-denied"});
      await register({auth, data});
      assert.equal((await token.get()).get("token"), "first-token");
      await register({auth, data: {...data, token: "rotated-token"}});
      assert.equal((await token.get()).get("token"), "rotated-token");

      await profile.update({notificationsEnabled: false});
      await register({auth, data: {...data, token: "ignored-token"}});
      assert.equal((await token.get()).get("token"), "rotated-token");
    });

test("sends only to opted-in winners and retries only unfinished deliveries",
    async (t) => {
      const doc = fixtureDocs(t);
      const lottery = doc("lottery", "pines");
      const result = doc("lotteryDrawResults", "pines");
      const receipt = doc("lotteryWinPushReceipts", "pines");
      const site = doc("campsite", "north");
      const secondSite = doc("campsite", "south");
      const labels = ["winner", "retry", "invalid", "opted-out", "backup"];
      const profiles = labels.map((label) => doc("accounts", "auth_" + label));
      const registrations = labels.map((label) =>
        doc("lotteryPushTokens", "auth_" + label),
      );
      await Promise.all([
        site.set({name: "Whispering Pines"}),
        secondSite.set({name: "South Shore"}),
        lottery.set({
          drawCompleted: true,
          bookingEnd: Date.now() + 3600000,
          campsiteId: site.id,
          campsiteIds: [site.id, secondSite.id],
        }),
        ...profiles.map((profile) => profile.set({notificationsEnabled: true})),
        ...registrations.map((ref, index) => ref.set({token: labels[index]})),
      ]);
      await profiles[3].update({notificationsEnabled: false});
      await result.set({
        completedAt: Date.now(),
        winnerIds: profiles.slice(0, 4).map((profile) => profile.id),
        backupIds: [profiles[4].id],
      });

      const audit = db.collection("lotteryPushNotificationLogs")
          .where("lotteryId", "==", lottery.id);
      t.after(async () => {
        const {docs} = await audit.get();
        await Promise.all(docs.map((row) => row.ref.delete()));
      });
      const firstAttempts = new Map();
      const attempted = [];
      const sent = [];
      const {sendLotteryWinnerPush: send} =
        lotteryWinnerPushHandlers(db, {send: async (message) => {
          attempted.push(message.token);
          if (!firstAttempts.has(message.token)) {
            const {docs} = await audit.get();
            const rows = docs.filter((row) =>
              row.get("recipientAccountId") === message.data.accountId);
            assert.equal(rows.length, 1);
            const [row] = rows;
            assert.equal(row.get("status"), "pending");
            assert.equal(row.get("senderAccountId"), "system");
            assert.equal(row.get("message"), message.data.body);
            assert.ok(row.get("sentAt") instanceof Timestamp);
            firstAttempts.set(message.token, row);
          }
          if (message.token === "retry" &&
              attempted.filter((token) => token === "retry").length === 1) {
            throw Object.assign(new Error("Try again"), {
              code: "messaging/server-unavailable",
            });
          }
          if (message.token === "invalid") {
            throw Object.assign(new Error("Stale token"), {
              code: "messaging/registration-token-not-registered",
            });
          }
          sent.push(message);
        }});
      const event = {data: await result.get(), params: {lotteryId: lottery.id}};
      await assert.rejects(send(event), /will retry/);
      const firstPage = await audit.get();
      assert.equal(firstPage.size, 4);
      const first = new Map(firstPage.docs.map((row) =>
        [row.get("recipientAccountId"), row]));
      assert.equal(first.get(profiles[0].id).get("status"), "accepted");
      const retry = first.get(profiles[1].id);
      assert.equal(retry.get("status"), "failed");
      assert.equal(retry.get("failureReason"), "messaging/server-unavailable");
      const invalid = first.get(profiles[2].id);
      assert.equal(invalid.get("status"), "failed");
      assert.equal(invalid.get("failureReason"),
          "messaging/registration-token-not-registered");
      const suppressed = first.get(profiles[3].id);
      assert.equal(suppressed.get("status"), "suppressed");
      assert.equal(suppressed.get("failureReason"),
          "Recipient disabled notifications.");

      await send(event);
      const retried = await retry.ref.get();
      assert.equal(retried.get("status"), "accepted");
      assert.equal(retried.get("failureReason"), undefined);
      assert.ok(retried.get("sentAt").isEqual(retry.get("sentAt")));
      await send(event);

      assert.equal((await audit.get()).size, 4);
      assert.deepEqual(attempted, ["winner", "retry", "invalid", "retry"]);
      assert.deepEqual(sent.map((message) => message.data.accountId), [
        profiles[0].id, profiles[1].id,
      ]);
      assert.equal(sent[0].data.lotteryId, lottery.id);
      assert.match(sent[0].data.body, /Whispering Pines, South Shore/);
      assert.ok(sent[0].android.ttl > 0 && sent[0].android.ttl <= 3600000);
      assert.equal((await registrations[2].get()).get("token"), undefined);
      assert.deepEqual((await receipt.get()).get("sentTo"), [
        profiles[0].id, profiles[1].id,
      ]);
      assert.equal((await result.get()).get("pushSentTo"), undefined);
    });

// AI Citation [AI-15-Bhav]
// OpenAI, Codex, 2026-11-28. Tests late tokens and failed receipt commits.
// See the US 01.03.01 entry in the team AI Documentation.
/**
 * Saves the draw and one opted-in winner without a registered device.
 * @param {Object} doc Fixture document factory.
 * @param {Object} profile Winning account document reference.
 * @param {string} key Unique name for this offer within the fixture.
 * @return {Promise<Object>} Lottery, receipt, and stored draw event.
 */
async function createOffer(doc, profile, key) {
  const lottery = doc("lottery", key);
  const result = doc("lotteryDrawResults", key);
  const receipt = doc("lotteryWinPushReceipts", key);
  const site = doc("campsite", key);
  const now = Date.now();
  const completedAt = now - 60000;
  await Promise.all([
    site.set({name: "Whispering Pines"}),
    lottery.set({
      drawCompleted: true, bookingStart: now, bookingEnd: now + 3600000,
      campsiteId: site.id,
    }),
    result.set({completedAt, winnerIds: [profile.id]}),
  ]);
  const event = {data: await result.get(), params: {lotteryId: lottery.id}};
  return {lottery, receipt, result, site, event};
}

test("token registration delivers only still-valid pending wins", async (t) => {
  const doc = fixtureDocs(t);
  const profile = doc("accounts", "auth_late");
  const tokenRef = doc("lotteryPushTokens", "auth_late");
  await profile.set({notificationsEnabled: true});
  const active = await createOffer(doc, profile, "active");
  const expired = await createOffer(doc, profile, "expired");
  const declined = await createOffer(doc, profile, "declined");
  const cancelled = await createOffer(doc, profile, "cancelled");
  const messages = [];
  const {registerLotteryPushToken: register, sendLotteryWinnerPush: send} =
    lotteryWinnerPushHandlers(db, {send: async (msg) => messages.push(msg)});
  for (const {event} of [active, expired, declined, cancelled]) {
    await send(event);
  }
  assert.equal(messages.length, 0);
  assert.equal((await tokenRef.get()).get("pendingWins").length, 4);
  await cancelled.lottery.update({drawStatus: "CANCELLED"});
  await expired.lottery.update({bookingEnd: Date.now() - 1});
  await declined.result.update({declinedIds: [profile.id]});

  const request = {
    auth: {uid: profile.id.slice("auth_".length)},
    data: {accountId: profile.id, token: "late-token"},
  };
  await profile.update({notificationsEnabled: false});
  await register(request);
  assert.equal(messages.length, 0);
  await profile.update({notificationsEnabled: true});
  await register(request);
  await register(request);
  await send(active.event);
  await send(cancelled.event);
  assert.deepEqual(messages.map((msg) => [msg.token, msg.data.lotteryId]), [
    ["late-token", active.lottery.id],
  ]);
  assert.deepEqual((await active.receipt.get()).get("sentTo"), [profile.id]);
  assert.deepEqual((await tokenRef.get()).get("pendingWins"), []);
});

// AI Citation [AI-15-Bhav]
// OpenAI, Codex, 2026-11-28. Covers booking before token registration.
// See the US 01.03.01 entry in the team AI Documentation.
test("late registration skips offers already used by the winner", async (t) => {
  const doc = fixtureDocs(t);
  const profile = doc("accounts", "auth_booked");
  const token = doc("lotteryPushTokens", "auth_booked");
  await profile.set({notificationsEnabled: true});
  const booked = await createOffer(doc, profile, "booked");
  const owner = doc("accounts", "auth_owner");
  await owner.set({id: owner.id, userType: ["owner"]});
  await booked.site.update({
    ownerID: owner.id, maxOccupancy: 4, pricePerNight: 65.25,
  });
  const legacy = await createOffer(doc, profile, "legacy");
  const unused = await createOffer(doc, profile, "unused");
  const day = 24 * 60 * 60 * 1000;
  const start = Math.ceil(Date.now() / day) * day + day;
  const end = start + day;
  await Promise.all([booked, legacy].map(({lottery}) =>
    lottery.update({bookingEnd: end})));
  const messages = [];
  const {registerLotteryPushToken: register, sendLotteryWinnerPush: send} =
    lotteryWinnerPushHandlers(db, {send: async (message) => {
      messages.push(message);
    }});
  for (const {event} of [booked, legacy, unused]) {
    await send(event);
  }
  assert.equal(messages.length, 0);
  assert.equal((await token.get()).get("pendingWins").length, 3);

  const auth = {uid: profile.id.slice("auth_".length)};
  const entry = db.collection("waitingList")
      .doc(booked.lottery.id + "_" + profile.id);
  const lock = db.collection("lotteryBookingLocks").doc(booked.site.id);
  t.after(() => Promise.all([entry.delete(), lock.delete()]));
  await entry.set({
    accountId: profile.id, lotteryId: booked.lottery.id, drawStatus: "WINNER",
  });
  const {confirmLotteryBooking, listLotteryBookingAvailability} =
    sharedLotteryHandlers(db);
  // AI Citation [AI-17-Bhav] (Bhav Saluja).
  // Accepts the site policy before booking.
  // See the team AI Documentation.
  const booking = {lotteryId: booked.lottery.id, campsiteId: booked.site.id};
  const {rules} = await listLotteryBookingAvailability({auth, data: booking});
  const {reservationId} = await confirmLotteryBooking({
    auth,
    data: {
      ...booking, start, end, numberOfGuests: 1, bookingTimeZone: "UTC",
      rulesAccepted: true, rulesVersion: rules.version,
    },
  });
  const reservation = db.collection("reservation").doc(reservationId);
  t.after(() => reservation.delete());
  assert.equal((await reservation.get()).get("status"), "confirmed");
  await doc("reservation", "legacy").set({
    accountId: profile.id,
    campsiteId: legacy.site.id,
    bookedPeriodStart: Timestamp.fromMillis(start),
    bookedPeriodEnd: Timestamp.fromMillis(end),
    cancelled: false,
  });

  const request = {auth, data: {accountId: profile.id, token: "late-token"}};
  await register(request);
  await send(booked.event);
  await send(legacy.event);
  await register(request);

  assert.deepEqual(messages.map((message) => message.data.lotteryId), [
    unused.lottery.id,
  ]);
  assert.equal((await booked.receipt.get()).exists, false);
  assert.equal((await legacy.receipt.get()).exists, false);
  assert.deepEqual((await token.get()).get("pendingWins"), []);
});

test("FCM retry after a failed receipt commit keeps its delivery identity",
    async (t) => {
      const doc = fixtureDocs(t);
      const profile = doc("accounts", "auth_receipt");
      const token = doc("lotteryPushTokens", "auth_receipt");
      await profile.set({notificationsEnabled: true});
      await token.set({token: "winner-token"});
      const {receipt, event} = await createOffer(doc, profile, "receipt");
      const messages = [];
      const batchFactory = db.batch.bind(db);
      const {sendLotteryWinnerPush: send} = lotteryWinnerPushHandlers(db, {
        send: async (message) => {
          messages.push(message);
          if (messages.length === 1) {
            t.mock.method(db, "batch", () => {
              const batch = batchFactory();
              t.mock.method(batch, "commit", async () => {
                throw new Error("Receipt write failed after FCM accepted");
              });
              return batch;
            }, {times: 1});
          }
        },
      });

      await assert.rejects(send(event), /will retry/);
      assert.equal((await receipt.get()).exists, false);
      assert.equal((await token.get()).get("pendingWins").length, 1);
      await send(event);
      await send(event);

      assert.equal(messages.length, 2);
      assert.equal(messages[0].data.deliveryId,
          String(event.data.get("completedAt")));
      assert.deepEqual(messages[0].data, messages[1].data);
      assert.deepEqual((await receipt.get()).get("sentTo"), [profile.id]);
      assert.deepEqual((await token.get()).get("pendingWins"), []);
    });

// AI Citation [AI-15-Bhav]
// OpenAI, Codex, 2026-11-28. Tests both promotion paths and trigger replays.
// See the US 01.03.01 entry in the team AI Documentation.
for (const [action, lateToken, expiryHours] of [
  ["declineLotteryOffer", false, 72],
  ["deleteProfile", true, 1],
]) {
  test(action + " delivers only to the promoted backup", async (t) => {
    const doc = fixtureDocs(t);
    const winner = doc("accounts", "auth_winner");
    const retained = doc("accounts", "auth_retained");
    const backup = doc("accounts", "auth_promoted");
    const retainedToken = doc("lotteryPushTokens", "auth_retained");
    const backupToken = doc("lotteryPushTokens", "auth_promoted");
    const {lottery, result, receipt} = await createOffer(doc, winner, "old");
    const hour = 3600000;
    const bookingEnd = Date.now() + expiryHours * hour;
    const completedAt = Date.now() - 48 * hour;
    await Promise.all([
      ...[winner, retained, backup].map((profile) =>
        profile.set({notificationsEnabled: true}),
      ),
      retainedToken.set({token: "retained-token"}),
      lottery.update({numberOfWinners: 2, entrantCount: 3, bookingEnd}),
      result.update({
        completedAt,
        winnerIds: [winner.id, retained.id],
        backupIds: [backup.id],
      }),
    ]);
    if (!lateToken) {
      await backupToken.set({token: "promoted-token"});
    }
    const entries = [[winner, "WINNER"], [backup, "BACKUP"]];
    for (const [profile, drawStatus] of entries) {
      const entry = db.collection("waitingList")
          .doc(lottery.id + "_" + profile.id);
      t.after(() => entry.delete());
      await entry.set({
        lotteryId: lottery.id, accountId: profile.id, drawStatus,
      });
    }

    const messages = [];
    const {sendLotteryWinnerPush: draw, sendLotteryPromotionPush: promotion,
      registerLotteryPushToken: register} = lotteryWinnerPush(db, {
      send: async (message) => messages.push(message),
    });
    assert.equal(draw.__endpoint.eventTrigger.eventType,
        "google.cloud.firestore.document.v1.created");
    assert.equal(promotion.__endpoint.eventTrigger.eventType,
        "google.cloud.firestore.document.v1.updated");

    const params = {lotteryId: lottery.id};
    const original = await result.get();
    await draw.run({params, data: original});
    await result.update({winnerIds: [retained.id, winner.id]});
    const reordered = await result.get();
    await promotion.run({params, data: {before: original, after: reordered}});
    assert.equal(messages.length, 0);

    await accountActions(db)[action].run({
      auth: {uid: winner.id.slice("auth_".length), token: {}},
      data: {accountId: winner.id, lotteryId: lottery.id},
    });
    const after = await result.get();
    assert.deepEqual(after.get("winnerIds"), [retained.id, backup.id]);
    const promotedAt = after.updateTime.toMillis();
    const promotionEvent = {params, data: {before: reordered, after}};
    await promotion.run(promotionEvent);
    if (lateToken) {
      assert.equal(messages.length, 0);
      assert.deepEqual((await backupToken.get()).get("pendingWins"), [
        {lotteryId: lottery.id, completedAt, promotedAt},
      ]);
      await register.run({
        auth: {uid: backup.id.slice("auth_".length)},
        data: {accountId: backup.id, token: "promoted-token"},
      });
    }
    await promotion.run(promotionEvent);
    await result.update({observedAt: Date.now()});
    const unrelated = await result.get();
    await promotion.run({params, data: {before: after, after: unrelated}});

    const deliveredTokens = messages.map((message) => message.token);
    assert.deepEqual(deliveredTokens, ["promoted-token"]);
    assert.equal(messages[0].data.accountId, backup.id);
    assert.equal(messages[0].data.expiresAt,
        String(Math.min(promotedAt + 24 * hour, bookingEnd)));
    assert.deepEqual((await receipt.get()).get("sentTo"), [backup.id]);
    assert.equal((await retainedToken.get()).get("pendingWins"), undefined);
  });
}
