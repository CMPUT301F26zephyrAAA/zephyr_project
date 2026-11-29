// Verifies the admin message log against local Auth, Firestore, and Functions.
// AI Citation [AI-52] (Bhav Saluja)
// OpenAI, Codex, November 28, 2026. Tested access and historical logs.
// See Bhav's entry in the team's AI Documentation Google Doc.
const assert = require("node:assert/strict");
const {randomUUID} = require("node:crypto");
const {after, before, test} = require("node:test");
const {initializeApp} = require("firebase-admin/app");
const {getAuth} = require("firebase-admin/auth");
const {getFirestore, Timestamp} = require("firebase-admin/firestore");

const PROJECT_ID = "demo-zephyr-notifications";
const AUTH = "http://127.0.0.1:9099";
const BASE = `http://127.0.0.1:5001/${PROJECT_ID}/us-central1`;
const TAG = randomUUID().slice(0, 8);
const RESERVATION = `golden-lake-${TAG}`;
const CAMPSITE = `site-${TAG}`;
const SENT_AT = Date.now() - 60 * 60 * 1000;
const users = {};

/**
 * Signs in to the local Auth emulator.
 * @param {boolean} admin Whether to grant and refresh the demo admin claim.
 * @return {Promise<Object>} Test user with an ID token.
 */
async function signIn(admin = false) {
  const response = await fetch(
      AUTH + "/identitytoolkit.googleapis.com/v1/accounts:signUp?key=local",
      {
        method: "POST",
        headers: {"Content-Type": "application/json"},
        body: JSON.stringify({returnSecureToken: true}),
      },
  );
  assert.equal(response.status, 200);
  const user = await response.json();
  if (admin) {
    await getAuth().setCustomUserClaims(user.localId, {admin: true});
    const endpoint = AUTH + "/securetoken.googleapis.com/v1/token?key=local";
    const renewed = await fetch(endpoint, {
      method: "POST",
      body: new URLSearchParams({
        grant_type: "refresh_token",
        refresh_token: user.refreshToken,
      }),
    });
    assert.equal(renewed.status, 200);
    user.idToken = (await renewed.json()).id_token;
  }
  return user;
}

/**
 * Calls the local message log endpoint.
 * @param {?Object} user Local Auth user, if signed in.
 * @param {Object} data Filter and pagination parameters.
 * @return {Promise<Object>} Callable response.
 */
async function list(user, data = {}) {
  const headers = {"Content-Type": "application/json"};
  if (user) {
    headers.Authorization = "Bearer " + user.idToken;
  }
  const response = await fetch(BASE + "/listAdminMessageLogs", {
    method: "POST",
    headers,
    body: JSON.stringify({data}),
  });
  return response.json();
}

before(async () => {
  assert.equal(process.env.FIRESTORE_EMULATOR_HOST, "127.0.0.1:8082");
  assert.equal(process.env.FIREBASE_AUTH_EMULATOR_HOST, "127.0.0.1:9099");
  initializeApp({projectId: PROJECT_ID});
  [users.admin, users.owner, users.entrant, users.outsider] =
    await Promise.all([signIn(true), signIn(), signIn(), signIn()]);
  const db = getFirestore();
  const batch = db.batch();
  const ownerId = "auth_" + users.owner.localId;
  const entrantId = "auth_" + users.entrant.localId;
  batch.set(db.doc("accounts/" + ownerId), {name: "Casey Morgan"});
  batch.set(db.doc("accounts/" + entrantId), {name: "Taylor North"});
  batch.set(db.doc("campsite/" + CAMPSITE), {
    name: "Golden Lake",
    ownerID: ownerId,
  });
  batch.set(db.doc("reservation/" + RESERVATION), {
    accountId: entrantId,
    campsiteId: CAMPSITE,
    cancelled: true,
  });
  // Keeping cancelled bookings in the audit log is intentional.
  const chat = db.doc("reservationChat/" + RESERVATION);
  batch.set(chat, {
    ownerAccountId: ownerId, entrantAccountId: entrantId, campsiteId: CAMPSITE,
  });
  const messages = chat.collection("messages");
  const ownerMessage = {
    text: "The gate code is in your booking notes.",
    senderUid: users.owner.localId,
    senderAccountId: ownerId,
    recipientAccountId: entrantId,
    reservationId: RESERVATION,
    sentAt: Timestamp.fromMillis(SENT_AT),
  };
  batch.set(messages.doc("current"), ownerMessage);
  batch.set(messages.doc("reply"), {
    ...ownerMessage,
    senderUid: users.entrant.localId,
    senderAccountId: entrantId,
    recipientAccountId: ownerId,
    text: "Thanks for the directions.",
    sentAt: Timestamp.fromMillis(SENT_AT + 20),
  });
  batch.set(messages.doc("wrong-recipient"), {
    ...ownerMessage, recipientAccountId: "auth_other",
  });
  batch.set(messages.doc("legacy"), {
    senderUid: users.owner.localId,
    text: "The water tap is beside the trailhead.",
    sentAt: Timestamp.fromMillis(SENT_AT - 20),
  });
  for (let index = 0; index < 101; index++) {
    batch.set(messages.doc(`archive-${String(index).padStart(3, "0")}`), {
      ...ownerMessage, sentAt: Timestamp.fromMillis(SENT_AT - 1000),
    });
  }
  await batch.commit();
});

after(async () => {
  if (process.env.FIRESTORE_EMULATOR_HOST !== "127.0.0.1:8082" ||
      !users.owner || !users.entrant) {
    return;
  }
  const db = getFirestore();
  await Promise.all([
    db.recursiveDelete(db.doc("reservationChat/" + RESERVATION)),
    db.doc("reservation/" + RESERVATION).delete(),
    db.doc("campsite/" + CAMPSITE).delete(),
    db.doc("accounts/auth_" + users.owner.localId).delete(),
    db.doc("accounts/auth_" + users.entrant.localId).delete(),
  ]);
});

test("only a Firebase administrator can load all message logs", async () => {
  assert.equal((await list(null)).error.status, "UNAUTHENTICATED");
  for (const user of [users.owner, users.entrant, users.outsider]) {
    assert.equal((await list(user, {admin: true})).error.status,
        "PERMISSION_DENIED");
  }
});

test("filters combine and preserve owner and legacy chat history", async () => {
  const criteria = {
    sender: "CASEY",
    recipient: " " + "auth_" + users.entrant.localId + " ",
    campsite: "golden lake",
    reservation: TAG,
    fromMillis: SENT_AT - 20,
    untilMillis: SENT_AT + 1,
  };
  const {result} = await list(users.admin, criteria);
  assert.deepEqual(result.logs.map((log) => [
    log.path.split("/").pop(), log.sentAtMillis, log.reservationId,
    log.senderName, log.recipientName, log.campsiteName, log.text,
  ]), [
    ["current", SENT_AT, RESERVATION, "Casey Morgan", "Taylor North",
      "Golden Lake", "The gate code is in your booking notes."],
    ["legacy", SENT_AT - 20, RESERVATION, "Casey Morgan", "Taylor North",
      "Golden Lake", "The water tap is beside the trailhead."],
  ]);
  assert.equal(result.nextCursor, null);
  for (const field of ["sender", "recipient", "campsite", "reservation"]) {
    const unmatched = await list(users.admin, {
      ...criteria, [field]: "no-match",
    });
    assert.deepEqual(unmatched.result.logs, []);
  }
});

test("the upper date boundary is exclusive", async () => {
  const {result} = await list(users.admin, {
    reservation: RESERVATION,
    fromMillis: SENT_AT - 20,
    untilMillis: SENT_AT,
  });
  assert.equal(result.logs.length, 1);
  assert.equal(result.logs[0].sentAtMillis, SENT_AT - 20);
});

test("rejects negative cursor nanoseconds", async () => {
  const {error} = await list(users.admin, {
    cursor: {
      path: `reservationChat/${RESERVATION}/messages/current`,
      seconds: Timestamp.fromMillis(SENT_AT).seconds,
      nanoseconds: -1,
    },
  });
  assert.equal(error?.status, "INVALID_ARGUMENT");
});

test("the cursor retains messages sharing the same timestamp", async () => {
  const filters = {
    reservation: RESERVATION,
    fromMillis: SENT_AT - 1000,
    untilMillis: SENT_AT - 20,
  };
  const page1 = (await list(users.admin, filters)).result;
  assert.equal(page1.logs.length, 100);
  assert.ok(page1.nextCursor);
  const page2 = (await list(users.admin, {
    ...filters, cursor: page1.nextCursor,
  })).result;
  assert.equal(page2.logs.length, 1);
  assert.equal(page2.nextCursor, null);
  assert.equal(new Set([...page1.logs, ...page2.logs].map((log) => log.path))
      .size, 101);
});

test("retains message IDs after the related records are deleted", async (t) => {
  const db = getFirestore();
  const reservationId = `retained-${TAG}`;
  const campsiteId = `retained-site-${TAG}`;
  const ownerId = `auth_retained-owner-${TAG}`;
  const entrantId = `auth_retained-entrant-${TAG}`;
  const booking = db.doc("reservation/" + reservationId);
  const campsite = db.doc("campsite/" + campsiteId);
  const owner = db.doc("accounts/" + ownerId);
  const entrant = db.doc("accounts/" + entrantId);
  const chat = db.doc("reservationChat/" + reservationId);
  const message = chat.collection("messages").doc("arrival");
  const text = "The gate code is in your booking notes.";
  const related = [booking, campsite, owner, entrant];

  t.after(async () => {
    await Promise.all([message, chat, ...related].map((doc) => doc.delete()));
  });

  const fixtures = db.batch();
  fixtures.set(booking, {accountId: entrantId, campsiteId, cancelled: false});
  fixtures.set(campsite, {name: "Golden Lake", ownerID: ownerId});
  fixtures.set(owner, {name: "Casey Morgan"});
  fixtures.set(entrant, {name: "Taylor North"});
  fixtures.set(chat, {
    ownerAccountId: ownerId, entrantAccountId: entrantId, campsiteId,
  });
  fixtures.set(message, {
    senderAccountId: ownerId,
    recipientAccountId: entrantId,
    reservationId,
    text,
    sentAt: Timestamp.fromMillis(SENT_AT),
  });
  await fixtures.commit();

  const removal = db.batch();
  for (const doc of related) {
    removal.delete(doc);
  }
  await removal.commit();

  const {result} = await list(users.admin, {
    sender: ownerId, recipient: entrantId, campsite: campsiteId,
    reservation: reservationId,
  });
  assert.deepEqual(result.logs, [{
    path: message.path,
    senderId: ownerId,
    senderName: "",
    recipientId: entrantId,
    recipientName: "",
    campsiteId,
    campsiteName: "",
    reservationId,
    text,
    sentAtMillis: SENT_AT,
  }]);
});
