// Verifies notification callables and client access on local Firebase.
// AI Citation [AI-01-Bhav]
// OpenAI, Codex, US 02.10.01 integration tests, 2026-11-27.
// See the team AI Documentation.
const assert = require("node:assert/strict");
const {createHash, randomUUID} = require("node:crypto");
const {before, test} = require("node:test");
const {initializeApp} = require("firebase-admin/app");
const {getAuth} = require("firebase-admin/auth");
const {getFirestore, Timestamp} = require("firebase-admin/firestore");
const {getStorage} = require("firebase-admin/storage");
const lotteryNotifications = require("../lotteryNotifications");

const projectId = "demo-zephyr-notifications";
const auth = "http://127.0.0.1:9099";
const functions = `http://127.0.0.1:5001/${projectId}/us-central1`;
const documents = `projects/${projectId}/databases/(default)/documents`;
const firestore = `http://127.0.0.1:8082/v1/${documents}`;
const app = initializeApp({projectId});
const db = getFirestore(app);
const suffix = randomUUID();
const lotteryId = `pines-${suffix}`;
const campsiteId = `site-${suffix}`;
const emptyLotteryId = `empty-${suffix}`;
const accounts = {};

before(async () => {
  assert.equal(process.env.FIRESTORE_EMULATOR_HOST, "127.0.0.1:8082");
  const roles = [
    "owner",
    "allowed",
    "optedOut",
    "late",
    "outsider",
    "winner",
    "reviewer",
    "deleting",
    "admin",
    "otherBackup",
    "revokedOwner",
    "revocationEntrant",
  ];
  for (const key of roles) {
    const response = await fetch(
        auth +
        "/identitytoolkit.googleapis.com/v1/" +
        "accounts:signUp?key=local-test",
        {
          method: "POST",
          headers: {"Content-Type": "application/json"},
          body: JSON.stringify({returnSecureToken: true}),
        },
    );
    assert.equal(response.ok, true);
    const user = await response.json();
    const accountId = `auth_${user.localId}`;
    accounts[key] = {...user, accountId};
    assert.equal(
        (
          await patch(accounts[key], `accounts/${accountId}`, {
            id: accountId,
            userType: ["entrant", "owner"],
            notificationsEnabled: true,
          })
        ).status,
        200,
    );
    assert.equal(
        (
          await patch(
              accounts[key],
              `accounts/${accountId}`,
              {
                name: key,
              },
              true,
          )
        ).status,
        200,
    );
  }
  await getAuth(app).setCustomUserClaims(accounts.admin.localId, {
    admin: true,
  });
  const refreshed = await fetch(
      auth + "/securetoken.googleapis.com/v1/token?key=local-test",
      {
        method: "POST",
        headers: {"Content-Type": "application/x-www-form-urlencoded"},
        body: new URLSearchParams({
          grant_type: "refresh_token",
          refresh_token: accounts.admin.refreshToken,
        }),
      },
  );
  assert.equal(refreshed.status, 200);
  accounts.admin.idToken = (await refreshed.json()).id_token;
  const optedOut = accounts.optedOut;
  assert.equal(
      (
        await patch(
            optedOut,
            `accounts/${optedOut.accountId}`,
            {
              notificationsEnabled: false,
            },
            true,
        )
      ).status,
      200,
  );
  const owner = accounts.owner;
  assert.equal(
      (
        await patch(owner, `campsite/${campsiteId}`, {
          ownerID: owner.accountId,
        })
      ).status,
      200,
  );
  const now = Date.now();
  // The rules block client lottery creates, so fixtures use admin access.
  for (const id of [lotteryId, emptyLotteryId]) {
    await db.doc(`lottery/${id}`).set({
      campsiteId,
      lotteryName: "Whispering Pines",
      registrationStart: now - 60000,
      registrationEnd: now + 600000,
      waitlistCapacity: 2,
      entrantCount: 0,
    });
  }
  assert.equal((await registration(accounts.allowed, 1, true)).status, 200);
  assert.equal(
      (await registration(accounts.optedOut, 2, true)).status,
      200,
  );
  await db
      .doc(`waitingList/${lotteryId}_${accounts.winner.accountId}`)
      .set({
        lotteryId,
        accountId: accounts.winner.accountId,
        drawStatus: "WINNER",
      });
});

/**
 * Encodes the scalar and list fields used by the Firestore REST fixtures.
 * @param {Object} data Document fields.
 * @return {Object} Typed Firestore fields.
 */
function fields(data) {
  return Object.fromEntries(
      Object.entries(data).map(([key, value]) => [
        key,
      typeof value === "boolean" ?
        {booleanValue: value} :
        Number.isInteger(value) ?
          {integerValue: String(value)} :
          Array.isArray(value) ?
            {arrayValue: {values: value.map((v) => ({stringValue: v}))}} :
            {stringValue: value},
      ]),
  );
}

/**
 * Writes Firestore through client rules using the chosen Firebase identity.
 * @param {Object} user Auth emulator user.
 * @param {string} path Firestore document path.
 * @param {Object} data Document fields.
 * @param {boolean} merge Whether to update just the supplied fields.
 * @return {Promise<Response>} Firestore REST response.
 */
function patch(user, path, data, merge = false) {
  const query = new URLSearchParams();
  if (merge) {
    for (const key of Object.keys(data)) {
      query.append("updateMask.fieldPaths", key);
    }
  }
  return fetch(`${firestore}/${path}?${query}`, {
    method: "PATCH",
    headers: {
      ...(user.idToken ? {Authorization: `Bearer ${user.idToken}`} : {}),
      "Content-Type": "application/json",
    },
    body: JSON.stringify({fields: fields(data)}),
  });
}

/**
 * Pairs a real client registration or withdrawal with its count update.
 * @param {Object} user Auth emulator user.
 * @param {number} count Expected next count.
 * @param {boolean} join Whether to create the registration.
 * @param {string} id Lottery to change.
 * @param {boolean} withMarker Whether the client includes an account marker.
 * @return {Promise<Response>} Firestore REST response.
 */
function registration(
    user,
    count,
    join,
    id = lotteryId,
    withMarker = true,
) {
  const path = `${documents}/waitingList/${id}_${user.accountId}`;
  const entryWrite = join ?
    {
      update: {
        name: path,
        fields: fields({
          lotteryId: id,
          accountId: user.accountId,
          joinedAt: Date.now(),
          drawStatus: "WAITING",
        }),
      },
      currentDocument: {exists: false},
    } :
    {delete: path, currentDocument: {exists: true}};
  const counter = {entrantCount: count};
  if (withMarker) {
    counter.waitlistChangeAccountId = user.accountId;
  }
  return commit(user, [entryWrite, update(`lottery/${id}`, counter)]);
}

/**
 * Writes related client changes together through the Firestore rules.
 * @param {Object} user Auth emulator user.
 * @param {Array<Object>} writes Typed Firestore mutations.
 * @return {Promise<Response>} Firestore REST response.
 */
function commit(user, writes) {
  return fetch(`${firestore}:commit`, {
    method: "POST",
    headers: {
      ...(user.idToken ? {Authorization: `Bearer ${user.idToken}`} : {}),
      "Content-Type": "application/json",
    },
    body: JSON.stringify({writes}),
  });
}

/**
 * Builds a targeted update to an existing record.
 * @param {string} path Firestore document path.
 * @param {Object} data Fields to update.
 * @return {Object} Typed Firestore mutation.
 */
function update(path, data) {
  return {
    update: {name: `${documents}/${path}`, fields: fields(data)},
    updateMask: {fieldPaths: Object.keys(data)},
    currentDocument: {exists: true},
  };
}

/**
 * Calls an endpoint with the chosen Auth emulator identity.
 * @param {string} endpoint Callable function name.
 * @param {Object|null} user Auth emulator user, if signed in.
 * @param {Object} data Callable parameters.
 * @return {Promise<Object>} Callable response.
 */
async function call(endpoint, user, data) {
  const headers = {"Content-Type": "application/json"};
  if (user) {
    headers.Authorization = `Bearer ${user.idToken}`;
  }
  const response = await fetch(`${functions}/${endpoint}`, {
    method: "POST",
    headers,
    body: JSON.stringify({
      data: {accountId: user && user.accountId, ...data},
    }),
  });
  return response.json();
}

/**
 * Sends through the same callable as the app.
 * @param {Object|null} user Auth emulator user, if signed in.
 * @param {Object} options Overrides for the send parameters.
 * @return {Promise<Object>} Callable response.
 */
function send(user, options = {}) {
  return call("sendLotteryNotification", user, {
    requestId: randomUUID(),
    lotteryId,
    allEntrants: true,
    recipientIds: [],
    message: "The south access road is closed.",
    ...options,
  });
}

/**
 * Reads the same recipient-only view used by the app inbox.
 * @param {Object} user Auth emulator user.
 * @return {Promise<Object>} Callable response.
 */
function inbox(user) {
  return call("listReceivedLotteryNotifications", user, {});
}

test("requires a verified owner and denies direct client writes", async () => {
  const owner = accounts.owner;
  const outsider = accounts.outsider;
  assert.equal((await send(null)).error.status, "UNAUTHENTICATED");
  const spoof = await send(outsider, {accountId: owner.accountId});
  assert.equal(spoof.error.status, "PERMISSION_DENIED");
  assert.equal((await send(outsider)).error.status, "PERMISSION_DENIED");
  const campsite = db.doc(`campsite/${campsiteId}`);
  await campsite.update({ownerID: outsider.accountId});
  assert.equal((await send(owner)).error.status, "PERMISSION_DENIED");
  await campsite.update({ownerID: owner.accountId});

  for (const path of [
    `notificationAccountLinks/${owner.accountId}`,
    `notificationLotteryOwners/${lotteryId}`,
    "lotteryNotifications/client-created",
  ]) {
    const response = await fetch(`${firestore}/${path}`, {
      method: "PATCH",
      headers: {
        "Authorization": `Bearer ${outsider.idToken}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({
        fields: {uid: {stringValue: outsider.localId}},
      }),
    });
    assert.equal(response.status, 403);
  }
});

/**
 * Reads a document through Firestore's client rules.
 * @param {Object|null} user Auth emulator identity.
 * @param {string} path Document or collection to read.
 * @return {Promise<Response>} Firestore REST response.
 */
function read(user, path) {
  return fetch(firestore + "/" + path, {
    headers: user ? {Authorization: "Bearer " + user.idToken} : {},
  });
}

/**
 * Runs the same lottery-scoped waitlist query used by the owner screen.
 * @param {Object|null} user Auth emulator identity.
 * @param {string} id Lottery to query.
 * @return {Promise<Response>} Firestore REST response.
 */
function listWaitlist(user, id) {
  return fetch(firestore + ":runQuery", {
    method: "POST",
    headers: {
      ...(user ? {Authorization: "Bearer " + user.idToken} : {}),
      "Content-Type": "application/json",
    },
    body: JSON.stringify({
      structuredQuery: {
        from: [{collectionId: "waitingList"}],
        where: {
          fieldFilter: {
            field: {fieldPath: "lotteryId"},
            op: "EQUAL",
            value: {stringValue: id},
          },
        },
      },
    }),
  });
}

const validBooking = {
  cancelled: false,
  bookedPeriodStart: Timestamp.fromMillis(1000),
  bookedPeriodEnd: Timestamp.fromMillis(2000),
};

test("deleting a campsite does not make its issued QR number reusable",
    async () => {
      const {owner} = accounts;
      const path = "campsite/issued-" + suffix;
      const marker = path + "/identity/registration";
      const create = (path, data) => ({
        update: {name: documents + "/" + path, fields: fields(data)},
        currentDocument: {exists: false},
      });
      const site = create(path, {ownerID: owner.accountId});
      const identity = create(marker, {issued: true});
      assert.equal((await commit(owner, [site, identity])).status, 200);
      await db.doc(path).delete();
      assert.equal((await db.doc(marker).get()).exists, true);
      assert.equal((await commit(owner, [site])).status, 403);
      assert.equal((await db.doc(path).get()).exists, false);
    });

test("campsite date searches and edits respect held reservations", async () => {
  const {owner, outsider} = accounts;
  const site = db.collection("campsite").doc(
      String(1000000000 + Math.floor(Math.random() * 1100000000)));
  const day = 86400000;
  const start = Date.now() + day;
  const arrival = start + day;
  const checkout = arrival + day;
  const end = checkout + day;
  await site.create({ownerID: owner.accountId, name: "Original",
    maxOccupancy: 8,
    bookingPeriodStart: Timestamp.fromMillis(start),
    bookingPeriodEnd: Timestamp.fromMillis(end), compressedImages: ["old"]});
  const reservation = db.collection("reservation").doc();
  await reservation.set({campsiteId: site.id, numberOfGuests: 4,
    bookedPeriodStart: Timestamp.fromMillis(arrival),
    bookedPeriodEnd: Timestamp.fromMillis(checkout)});
  const occupied = async (start, end) => {
    const response = await call("listOccupiedCampsites", outsider,
        {start, end});
    return response.result.includes(site.id);
  };
  assert.equal(await occupied(start, arrival), false);
  assert.equal(await occupied(arrival, checkout), true);
  assert.equal(await occupied(checkout, end), false);
  const data = {id: site.id, name: "Updated", location: "Lake", description: "",
    maxOccupancy: 4, pricePerNight: 10, rules: "", tags: [], latitude: 53,
    longitude: -114, start: arrival, end: checkout, images: []};
  const edit = (user, changes) => call("saveCampsiteDetails", user,
      {...data, ...changes});
  assert.equal((await edit(outsider, {})).error.status, "PERMISSION_DENIED");
  for (const change of [{maxOccupancy: 3}, {start: checkout}, {end: arrival}]) {
    const refused = await edit(owner, change);
    assert.equal(refused.error.status, "FAILED_PRECONDITION");
    assert.equal((await site.get()).get("name"), "Original");
  }
  assert.equal((await patch(owner, site.path, {maxOccupancy: 2}, true))
      .status, 403);
  assert.deepEqual((await edit(owner, {})).result, {});
  assert.deepEqual((await site.get()).get("compressedImages"), ["old"]);
  assert.deepEqual((await edit(owner, {images: ["new"]})).result, {});
  const imageDates = (await site.get()).get("imageUploadDates");
  assert.deepEqual((await edit(owner, {images: ["new"]})).result, {});
  assert.deepEqual((await site.get()).get("compressedImages"), ["old", "new"]);
  assert.deepEqual((await site.get()).get("imageUploadDates"), imageDates);
  await reservation.update({status: "rejected"});
  assert.equal(await occupied(arrival, checkout), false);
  assert.deepEqual((await edit(owner, {maxOccupancy: 2})).result, {});
});

test("admin removal cancels stays, notifies holders and keeps shared listings",
    async (t) => {
      const {admin, otherBackup, optedOut, reviewer, outsider,
        allowed, winner} = accounts;
      const site = db.doc("campsite/remove-" + suffix);
      const removalNotices = db.collection("lotteryNotifications")
          .where("campsiteId", "==", site.id);
      t.after(async () => {
        const records = await removalNotices.get();
        await Promise.all(records.docs.map((doc) => doc.ref.delete()));
      });
      const solo = db.doc("lottery/remove-solo-" + suffix);
      const shared = db.doc("lottery/remove-shared-" + suffix);
      const entry = db.doc("waitingList/remove-optout-" + suffix);
      await site.set({ownerID: otherBackup.accountId, name: "Removal fixture"});
      const now = Date.now();
      const settings = {campsiteId: site.id, bookingEnd: now + 3600000,
        registrationStart: now - 60000, registrationEnd: now + 3600000,
        drawStatus: "PENDING", drawCompleted: false, entrantCount: 0,
        ownerId: otherBackup.accountId};
      await solo.set({...settings, lotteryName: "Solo Pines"});
      assert.equal((await registration(outsider, 1, true, solo.id)).status,
          200);
      assert.equal((await registration(outsider, 0, false, solo.id)).status,
          200);
      const past = db.doc("lottery/remove-past-" + suffix);
      const pastEntry = db.doc("waitingList/" + past.id + "_" +
          outsider.accountId);
      const pastResult = db.doc("lotteryDrawResults/" + past.id);
      const pastRows = [
        [past, {...settings, bookingEnd: now - 1,
          drawStatus: "COMPLETED", drawCompleted: true}],
        [pastEntry, {lotteryId: past.id, accountId: outsider.accountId,
          drawStatus: "WINNER"}],
        [pastResult, {winnerIds: [outsider.accountId]}],
      ];
      await Promise.all(pastRows.map(([ref, fields]) => ref.set(fields)));
      await shared.set({...settings, lotteryName: "Shared Lakes",
        campsiteIds: [site.id, campsiteId]});
      await entry.set({lotteryId: solo.id, accountId: optedOut.accountId});
      const result = db.doc("lotteryDrawResults/" + solo.id);
      const drawHistory = {winnerIds: [winner.accountId]};
      await result.set(drawHistory);
      const sharedEntry = db.doc("waitingList/" + shared.id + "_" +
          allowed.accountId);
      const sharedRow = {lotteryId: shared.id, accountId: allowed.accountId,
        drawStatus: "WAITING"};
      await sharedEntry.set(sharedRow);
      const batch = db.batch();
      for (let i = 0; i < 501; i++) {
        batch.set(db.collection("waitingList").doc(),
            {lotteryId: solo.id, accountId: optedOut.accountId});
      }
      await batch.commit();
      const remove = (user) =>
        call("removeRegisteredCampsite", user, {campsiteId: site.id});
      const stay = db.doc("reservation/remove-active-" + suffix);
      const upcoming = db.doc("reservation/remove-upcoming-" + suffix);
      const history = db.doc("reservation/remove-history-" + suffix);
      t.after(() => Promise.all([stay, upcoming, history]
          .map((ref) => ref.delete())));
      const booking = {campsiteId: site.id, accountId: reviewer.accountId,
        bookedPeriodStart: Timestamp.fromMillis(now - 86400000),
        bookedPeriodEnd: Timestamp.fromMillis(now + 86400000),
        status: "confirmed", cancelled: false};
      const futureBooking = {...booking, accountId: optedOut.accountId,
        bookedPeriodStart: Timestamp.fromMillis(now + 3600000)};
      const pastBooking = {...booking, accountId: outsider.accountId,
        bookedPeriodEnd: Timestamp.fromMillis(now - 1)};
      await Promise.all([stay.set(booking), upcoming.set(futureBooking),
        history.set(pastBooking)]);
      assert.equal((await remove(otherBackup)).error.status,
          "PERMISSION_DENIED");
      assert.equal((await removalNotices.get()).empty, true);
      assert.equal((await site.get()).exists, true);
      assert.equal((await entry.get()).exists, true);
      assert.equal((await stay.get()).get("status"), "confirmed");
      assert.deepEqual((await remove(admin)).result, {});
      assert.deepEqual((await remove(admin)).result, {});
      assert.equal((await site.get()).exists, false);
      const closed = await solo.get();
      assert.equal(closed.get("drawStatus"), "CANCELLED");
      assert.deepEqual((await result.get()).data(), drawHistory);
      for (const [ref, fields] of pastRows) {
        assert.deepEqual((await ref.get()).data(), fields);
      }
      const entries = await db.collection("waitingList")
          .where("lotteryId", "==", solo.id).get();
      assert.equal(entries.size, 502);
      for (const row of entries.docs) {
        assert.equal(row.get("drawStatus"), "CANCELLED");
        assert.equal(row.get("cancelledBy"), admin.accountId);
        assert.equal(row.get("cancellationReason"),
            closed.get("cancellationReason"));
        assert.deepEqual(row.get("cancelledAt"), closed.get("cancelledAt"));
      }
      assert.deepEqual((await shared.get()).get("campsiteIds"), [campsiteId]);
      assert.equal((await shared.get()).get("drawStatus"), "PENDING");
      assert.deepEqual((await sharedEntry.get()).data(), sharedRow);
      const signup = await registration(outsider, 1, true, solo.id);
      assert.equal(signup.status, 403);
      const notices = await removalNotices.get();
      const sentAt = closed.get("cancelledAt");
      assert.ok(sentAt instanceof Timestamp);
      for (const [ref, original] of [[stay, booking],
        [upcoming, futureBooking]]) {
        assert.deepEqual((await ref.get()).data(), {...original,
          status: "cancelled", cancelled: true, cancelledAt: sentAt,
          cancelledBy: admin.accountId, cancelledByRole: "administrator",
          cancellationReason: "Campsite removed by an administrator."});
      }
      assert.deepEqual((await history.get()).data(), pastBooking);
      for (const [user, expected] of [[otherBackup, []], [reviewer,
        ["Your reservation"]], [winner, ["Solo Pines", "waiting-list"]],
      [allowed, ["Shared Lakes", "continues"]], [optedOut,
        ["Your reservation", "Solo Pines", "waiting-list"]]]) {
        const addressed = notices.docs.filter((doc) =>
          doc.get("intendedRecipientIds").includes(user.accountId));
        assert.equal(addressed.length, 1);
        const [notice] = addressed;
        assert.deepEqual(notice.get("sentAt"), sentAt);
        const message = notice.get("message");
        assert.match(message, /Removal fixture was removed/);
        for (const phrase of ["Your reservation", "Solo Pines", "waiting-list",
          "Shared Lakes", "continues"]) {
          assert.equal(message.includes(phrase), expected.includes(phrase),
              user.accountId + ": " + message);
        }
        assert.equal(notice.get("deliveredRecipientIds")
            .includes(user.accountId), user !== optedOut);
        const inboxRows = (await inbox(user)).result;
        assert.equal(inboxRows.some((row) => row.id === notice.id),
            user !== optedOut);
      }
      assert.ok(notices.docs.every((doc) =>
        !doc.get("intendedRecipientIds").includes(outsider.accountId)));
      assert.equal((await site.collection("identity").doc("registration")
          .get()).exists, true);
    });

test("fresh profile reads and writes require ownership", async () => {
  const {admin, reviewer, outsider} = accounts;
  const profile = "accounts/" + reviewer.accountId;
  assert.equal((await read(null, profile)).status, 403);
  assert.equal((await read(outsider, profile)).status, 403);
  assert.equal((await read(outsider, "accounts")).status, 403);
  assert.equal((await read(admin, "accounts")).status, 200);
  assert.equal((await read(reviewer, profile)).status, 200);
  assert.equal(
      (await patch(outsider, profile, {notificationsEnabled: false}, true))
          .status,
      403,
  );
  assert.equal(
      (await patch(admin, profile, {notificationsEnabled: false}, true))
          .status,
      403,
  );
  assert.equal(
      (await patch(reviewer, profile, {notificationsEnabled: false}, true))
          .status,
      200,
  );
  assert.equal(
      (await patch(reviewer, profile, {userType: ["admin"]}, true)).status,
      403,
  );
  assert.equal(
      (await patch(reviewer, profile, {compressedImage: "data"}, true))
          .status,
      200,
  );
  assert.equal(
      (await patch(outsider, profile, {compressedImage: ""}, true)).status,
      403,
  );
  assert.equal(
      (
        await patch(reviewer, "accounts/old-device", {
          id: "old-device",
          userType: ["entrant", "owner"],
          notificationsEnabled: true,
        })
      ).status,
      403,
  );
  assert.equal((await read(reviewer, "unlisted/example")).status, 403);
  assert.deepEqual(
      (await call("getAccountDisplayName", outsider, {campsiteId})).result,
      {name: "owner"},
  );
  assert.equal((await read(null, "campsite/" + campsiteId)).status, 200);
  assert.equal((await read(null, "lottery/" + emptyLotteryId)).status, 200);
  assert.equal(
      (
        await registration(
            {...outsider, accountId: reviewer.accountId},
            1,
            true,
            emptyLotteryId,
        )
      ).status,
      403,
  );
  assert.equal(
      (await registration(reviewer, 1, true, emptyLotteryId)).status,
      200,
  );
  assert.equal(
      (await registration(reviewer, 0, false, emptyLotteryId)).status,
      200,
  );
});

test(
    "owner waitlist is scoped, private, and reflects current registrations",
    async () => {
      const {allowed, outsider, owner, winner} = accounts;
      const currentLotteryId = "waitlist-" + suffix;
      await db.doc("lottery/" + currentLotteryId).set({
        campsiteId,
        lotteryName: "Live waitlist",
        entrantCount: 2,
      });
      await db.doc("waitingList/" + currentLotteryId + "_" + allowed.accountId)
          .set({
            lotteryId: currentLotteryId,
            accountId: allowed.accountId,
            joinedAt: 100,
            drawStatus: "WAITING",
            backupPosition: 0,
          });
      const winnerRegistration = db.doc(
          "waitingList/" + currentLotteryId + "_" + winner.accountId,
      );
      await winnerRegistration.set({
        lotteryId: currentLotteryId,
        accountId: winner.accountId,
        joinedAt: 200,
        drawStatus: "BACKUP",
        backupPosition: 1,
      });

      assert.equal(
          (await call(
              "getOwnerLotteryWaitlist", null, {lotteryId: currentLotteryId},
          ))
              .error.status,
          "UNAUTHENTICATED",
      );
      assert.equal(
          (await call(
              "getOwnerLotteryWaitlist",
              outsider,
              {lotteryId: currentLotteryId},
          )).error.status,
          "PERMISSION_DENIED",
      );
      assert.equal(
          (await call(
              "getOwnerLotteryWaitlist", allowed, {lotteryId: currentLotteryId},
          )).error.status,
          "PERMISSION_DENIED",
      );

      const initial = await call(
          "getOwnerLotteryWaitlist",
          owner,
          {lotteryId: currentLotteryId},
      );
      assert.deepEqual(initial.result, [
        {
          id: currentLotteryId + "_" + allowed.accountId,
          name: "allowed",
          lotteryId: currentLotteryId,
          accountId: allowed.accountId,
          joinedAt: 100,
          drawStatus: "WAITING",
          backupPosition: 0,
        },
        {
          id: currentLotteryId + "_" + winner.accountId,
          name: "winner",
          lotteryId: currentLotteryId,
          accountId: winner.accountId,
          joinedAt: 200,
          drawStatus: "BACKUP",
          backupPosition: 1,
        },
      ]);
      assert.equal((await listWaitlist(owner, currentLotteryId)).status, 200);
      assert.equal(
          (await listWaitlist(outsider, currentLotteryId)).status,
          403,
      );
      assert.equal((await listWaitlist(allowed, currentLotteryId)).status, 403);
      assert.equal(
          (
            await read(
                allowed,
                "waitingList/missing-" + suffix + "_" + allowed.accountId,
            )
          ).status,
          404,
      );
      assert.equal(
          (
            await read(
                outsider,
                "waitingList/missing-" + suffix + "_" + allowed.accountId,
            )
          ).status,
          403,
      );
      assert.equal(
          (await read(owner, "accounts/" + allowed.accountId)).status,
          403,
      );

      await db.doc("accounts/" + owner.accountId).update({
        deletionPending: true,
      });
      assert.equal((await listWaitlist(owner, currentLotteryId)).status, 403);
      assert.equal(
          (await call(
              "getOwnerLotteryWaitlist", owner, {lotteryId: currentLotteryId},
          )).error.status,
          "PERMISSION_DENIED",
      );
      await db.doc("accounts/" + owner.accountId).update({
        deletionPending: false,
      });

      await winnerRegistration.update({
        drawStatus: "WINNER",
        backupPosition: 0,
      });
      const updated = await call(
          "getOwnerLotteryWaitlist",
          owner,
          {lotteryId: currentLotteryId},
      );
      assert.equal(updated.result[1].drawStatus, "WINNER");
      assert.equal(updated.result[1].backupPosition, 0);
    },
);

test("owner rejection uses callable; entrants cancel", async () => {
  const {owner, outsider, reviewer} = accounts;
  await db.doc("accounts/" + reviewer.accountId).update({
    notificationsEnabled: true,
  });
  const secondSite = "other-site-" + suffix;
  await db.doc("campsite/" + secondSite).set({ownerID: outsider.accountId});
  const future = db.doc("reservation/future-owner-" + suffix);
  const entrantBooking = db.doc("reservation/entrant-owner-" + suffix);
  const rejected = db.doc("reservation/rejected-owner-" + suffix);
  const checkedIn = db.doc("reservation/checked-in-" + suffix);
  const other = db.doc("reservation/other-owner-" + suffix);
  const soon = Timestamp.fromMillis(Date.now() + 60000);
  const later = Timestamp.fromMillis(Date.now() + 120000);
  const next = {
    accountId: reviewer.accountId,
    campsiteId,
    cancelled: false,
    bookedPeriodStart: soon,
    bookedPeriodEnd: later,
  };
  await Promise.all([
    future.set(next),
    entrantBooking.set(next),
    rejected.set(next),
    checkedIn.set({...next, bookedPeriodStart: Timestamp.now()}),
    other.set({...next, campsiteId: secondSite}),
  ]);
  assert.equal(
      (await call("listOwnerReservations", null, {})).error.status,
      "UNAUTHENTICATED",
  );
  const list = (
    await call("listOwnerReservations", owner, {
      accountId: outsider.accountId,
    })
  ).result;
  assert.deepEqual(
      new Set(list.reservations.map((row) => row.id)),
      new Set([future.id, entrantBooking.id, rejected.id, checkedIn.id]),
  );
  assert.equal(list.reservations[0].entrantName, "reviewer");
  assert.ok(list.serverMillis > 0);
  assert.deepEqual(
      (
        await call("listOwnerReservations", outsider, {})
      ).result.reservations.map((row) => row.id),
      [other.id],
  );
  // AI Citation [AI-05-Bhav] (Bhav Saluja)
  // OpenAI, Codex, November 27, 2026. Verified owner chat's campsite scope.
  // See the team AI Documentation.
  const scopedList = (
    await call("listOwnerReservations", owner, {campsiteId})
  ).result.reservations;
  assert.deepEqual(
      new Set(scopedList.map((row) => row.id)),
      new Set([future.id, entrantBooking.id, rejected.id, checkedIn.id]),
  );
  assert.ok(scopedList.every(
      (row) => row.entrantAccountId === reviewer.accountId,
  ));
  assert.equal(
      (await call("listOwnerReservations", outsider, {campsiteId}))
          .error.status,
      "PERMISSION_DENIED",
  );
  const outsiderProfile = db.doc("accounts/" + outsider.accountId);
  await outsiderProfile.update({userType: ["entrant"]});
  assert.equal(
      (await call("listOwnerReservations", outsider, {})).error.status,
      "PERMISSION_DENIED",
  );
  await outsiderProfile.update({
    userType: ["entrant", "owner"],
    deletionPending: true,
  });
  assert.equal(
      (await call("listOwnerReservations", outsider, {})).error.status,
      "PERMISSION_DENIED",
  );
  await outsiderProfile.update({deletionPending: false});
  assert.equal((await read(owner, other.path)).status, 403);
  assert.equal((await read(owner, future.path)).status, 200);
  const cancel = (actor, booking) => {
    const write = update(booking.path, {
      cancelled: true,
      status: "cancelled",
      cancelledBy: actor.accountId,
      cancelledByRole: "entrant",
    });
    write.updateTransforms = [
      {fieldPath: "cancelledAt", setToServerValue: "REQUEST_TIME"},
    ];
    return commit(actor, [write]);
  };
  assert.equal((await cancel(outsider, future)).status, 403);
  assert.equal((await cancel(owner, other)).status, 403);
  assert.equal((await cancel(owner, checkedIn)).status, 403);
  assert.equal((await cancel(owner, future)).status, 403);
  assert.equal((await future.get()).get("cancelled"), false);

  assert.equal((await cancel(reviewer, entrantBooking)).status, 200);
  const saved = (await entrantBooking.get()).data();
  assert.equal(saved.cancelled, true);
  assert.equal(saved.cancelledBy, reviewer.accountId);
  assert.equal(saved.cancelledByRole, "entrant");
  assert.equal(saved.bookedPeriodStart.isEqual(soon), true);
  assert.equal(saved.cancelledAt.toMillis() < soon.toMillis(), true);
  assert.equal((await cancel(reviewer, entrantBooking)).status, 403);

  const legacyLottery = db.doc("lottery/legacy-rejection-" + suffix);
  const sharedLottery = db.doc("lottery/shared-rejection-" + suffix);
  await Promise.all([
    legacyLottery.set({campsiteId}),
    sharedLottery.set({
      campsiteId: secondSite,
      campsiteIds: [secondSite, campsiteId],
    }),
  ]);
  const response = await call("rejectOwnerReservation", owner, {
    reservationId: rejected.id,
    reason: "The access road is closed.",
  });
  assert.deepEqual(response.result, {status: "cancelled", delivered: 1});
  const rejectedSaved = (await rejected.get()).data();
  assert.equal(rejectedSaved.cancelled, true);
  assert.equal(rejectedSaved.cancelledBy, owner.accountId);
  assert.equal(rejectedSaved.cancelledByRole, "owner");
  assert.equal(rejectedSaved.status, "cancelled");
  assert.equal(rejectedSaved.rejectedByOwner, true);
  assert.equal(rejectedSaved.refundStatus, "not_processed");
  assert.equal(
      rejectedSaved.cancellationReason,
      "The access road is closed.",
  );
  const cancellationRows = (
    await call("listOwnerReservations", owner, {})
  ).result.reservations;
  const entrantCancelled = cancellationRows.find(
      (row) => row.id === entrantBooking.id,
  );
  const ownerCancelled = cancellationRows.find(
      (row) => row.id === rejected.id,
  );
  assert.equal(entrantCancelled.cancelledBy, reviewer.accountId);
  assert.equal(entrantCancelled.cancelledByRole, "entrant");
  assert.equal(
      entrantCancelled.cancelledAtMillis,
      saved.cancelledAt.toMillis(),
  );
  assert.equal(entrantCancelled.cancellationReason, null);
  assert.equal(ownerCancelled.cancelledBy, owner.accountId);
  assert.equal(ownerCancelled.cancelledByRole, "owner");
  assert.equal(
      ownerCancelled.cancelledAtMillis,
      rejectedSaved.cancelledAt.toMillis(),
  );
  assert.equal(
      ownerCancelled.cancellationReason,
      "The access road is closed.",
  );
  assert.ok((await legacyLottery.get()).get("availabilityUpdatedAt"));
  assert.ok((await sharedLottery.get()).get("availabilityUpdatedAt"));
});

// AI Citation [AI-18-Bhav] (Bhav Saluja).
// OpenAI, Codex, US 01.07.01, 2026-11-29. Tests cancellation and rebooking.
// See the team AI Documentation.
test("entrant cancellation releases only its dates and stays in history",
    async () => {
      const {owner, reviewer, winner} = accounts;
      const site = "cancellation-site-" + suffix;
      const otherSite = "cancellation-other-" + suffix;
      const sharedId = "cancellation-shared-" + suffix;
      const legacy = db.doc("lottery/cancellation-legacy-" + suffix);
      const shared = db.doc("lottery/" + sharedId);
      const day = 86400000;
      const start = (Math.floor(Date.now() / day) + 3) * day;
      const end = start + day;
      const otherEnd = end + day;
      const other = db.doc("reservation/cancellation-other-" + suffix);
      const started = db.doc("reservation/cancellation-started-" + suffix);
      const ended = db.doc("reservation/cancellation-ended-" + suffix);
      const fixture = {
        accountId: reviewer.accountId,
        campsiteId: site,
        status: "confirmed",
        cancelled: false,
        bookedPeriodStart: Timestamp.fromMillis(start),
        bookedPeriodEnd: Timestamp.fromMillis(end),
      };
      await Promise.all([
        db.doc("campsite/" + site).set({
          ownerID: owner.accountId,
          name: "Pine Lake",
          maxOccupancy: 4,
          pricePerNight: 65.25,
          rules: "Quiet hours start at 10 pm.",
        }),
        legacy.set({campsiteId: site}),
        shared.set({
          campsiteId: otherSite,
          campsiteIds: [otherSite, site],
          bookingStart: start,
          bookingEnd: otherEnd,
          drawCompleted: true,
        }),
        db.doc("lotteryDrawResults/" + sharedId).set({
          winnerIds: [reviewer.accountId, winner.accountId],
        }),
        ...[reviewer, winner].map(({accountId}) =>
          db.doc("waitingList/" + sharedId + "_" + accountId).set({
            lotteryId: sharedId, accountId, drawStatus: "WINNER",
          }),
        ),
        other.set({
          ...fixture,
          accountId: accounts.allowed.accountId,
          bookedPeriodStart: Timestamp.fromMillis(end),
          bookedPeriodEnd: Timestamp.fromMillis(otherEnd),
        }),
        started.set({
          ...fixture,
          accountId: reviewer.accountId,
          bookedPeriodStart: Timestamp.fromMillis(Date.now() - 1000),
          bookedPeriodEnd: Timestamp.fromMillis(start),
        }),
        ended.set({
          ...fixture,
          bookedPeriodStart: Timestamp.fromMillis(Date.now() - 2000),
          bookedPeriodEnd: Timestamp.fromMillis(Date.now() - 1000),
        }),
      ]);

      const availability = () => call(
          "listLotteryBookingAvailability", winner,
          {lotteryId: sharedId, campsiteId: site},
      );
      const book = (entrant, numberOfGuests, rulesVersion) =>
        call("confirmLotteryBooking", entrant, {
          lotteryId: sharedId, campsiteId: site, start, end,
          bookingTimeZone: "UTC", numberOfGuests,
          rulesAccepted: true, rulesVersion,
        });
      const rulesVersion = (await availability()).result.rules.version;
      const booked = await book(reviewer, 3, rulesVersion);
      assert.ok(booked.result?.reservationId, JSON.stringify(booked));
      const upcoming = db.doc("reservation/" + booked.result.reservationId);
      const originalRules = (await upcoming.get()).get("rulesAcknowledgment");

      const cancel = (user, booking) => call("cancelEntrantReservation", user, {
        reservationId: booking.id,
      });
      assert.equal((await cancel(winner, upcoming)).error.status,
          "PERMISSION_DENIED");
      for (const reservation of [started, ended]) {
        assert.equal((await cancel(reviewer, reservation)).error.status,
            "FAILED_PRECONDITION");
        assert.equal((await reservation.get()).get("cancelled"), false);
      }
      // Other reservations on the campsite keep their dates.
      const before = (await availability()).result;
      assert.ok(before.bookedPeriods.some((row) => row.start === start));
      assert.ok(before.bookedPeriods.some((row) => row.start === end));

      const {result} = await cancel(reviewer, upcoming);
      assert.ok(result.cancelledAtMillis < start);
      const saved = (await upcoming.get()).data();
      assert.equal(saved.status, "cancelled");
      assert.equal(saved.cancelled, true);
      assert.equal(saved.cancelledBy, reviewer.accountId);
      assert.equal(saved.cancelledByRole, "entrant");
      assert.equal(saved.cancelledAt.toMillis(), result.cancelledAtMillis);
      assert.ok(saved.bookedPeriodStart.isEqual(fixture.bookedPeriodStart));
      assert.ok(saved.bookedPeriodEnd.isEqual(fixture.bookedPeriodEnd));
      assert.equal(saved.numberOfGuests, 3);
      assert.equal(saved.totalPriceCents, 6525);
      assert.equal(saved.bookedNightlyPrice, 65.25);
      assert.equal(saved.bookingTimeZone, "UTC");
      assert.deepEqual(saved.rulesAcknowledgment, originalRules);

      const received = (await inbox(reviewer)).result;
      const receipt = received.find((notice) =>
        notice.confirmation?.reservationId === upcoming.id,
      )?.confirmation;
      assert.deepEqual(receipt, {...booked.result, cancelled: true});

      const legacyUpdated = (await legacy.get()).get("availabilityUpdatedAt");
      const sharedUpdated = (await shared.get()).get("availabilityUpdatedAt");
      assert.ok(legacyUpdated.isEqual(sharedUpdated));
      assert.deepEqual((await cancel(reviewer, upcoming)).result, result);
      assert.ok((await shared.get()).get("availabilityUpdatedAt")
          .isEqual(sharedUpdated));

      const after = (await availability()).result;
      assert.ok(after.bookedPeriods.every((row) => row.start !== start));
      assert.ok(after.bookedPeriods.some((row) => row.start === end));
      const rebooked = await book(winner, 2, after.rules.version);
      assert.ok(rebooked.result?.reservationId, JSON.stringify(rebooked));
      assert.equal(rebooked.result.totalPriceCents, 6525);
    });

test("entrant cancellation logs distinguish opt-out and unverified delivery",
    async () => {
      const {reviewer, optedOut, admin} = accounts;
      const site = "cancellation-log-site-" + suffix;
      await db.doc("campsite/" + site).set({name: "Pine Lake"});
      await db.doc("adminNotificationSearchState/v1").set({ready: true});
      for (const [entrant, status, delivery] of [
        [reviewer, "device-unverified", "DEVICE_UNVERIFIED"],
        [optedOut, "suppressed", "SUPPRESSED"],
      ]) {
        const reservationId = "cancel-log-" + entrant.accountId;
        const logPath = "reservationNotificationLogs/reservation-cancelled-" +
          reservationId;
        await db.doc("reservation/" + reservationId).set({
          accountId: entrant.accountId,
          campsiteId: site,
          status: "confirmed",
          bookedPeriodStart: Timestamp.fromMillis(Date.now() + 60000),
          bookedPeriodEnd: Timestamp.fromMillis(Date.now() + 120000),
        });
        const cancel = () => call("cancelEntrantReservation", entrant, {
          reservationId,
        });
        const [first, retry] = await Promise.all([cancel(), cancel()]);
        assert.ok(first.result, JSON.stringify(first));
        assert.deepEqual(retry.result, first.result);
        const log = (await db.doc(logPath).get()).data();
        assert.equal(log.status, status);
        assert.equal(log.sentAt.toMillis(), first.result.cancelledAtMillis);
        assert.equal(log.recipientAccountId, entrant.accountId);
        assert.equal(log.senderAccountId, "system");
        assert.match(log.message, /Pine Lake.*cancelled/);
        const history = await call("listAdminNotificationLogs", admin, {});
        assert.equal(history.result.logs.filter((row) => row.path === logPath)
            .length, 1);
        assert.equal((await call("listAdminNotificationLogs", entrant, {}))
            .error.status, "PERMISSION_DENIED");
        const filters = {
          sender: "system", recipient: entrant.accountId, delivery,
          fromMillis: first.result.cancelledAtMillis,
          untilMillis: first.result.cancelledAtMillis + 1,
        };
        let indexed = [];
        for (let attempt = 0; attempt < 20 && !indexed.length; attempt++) {
          const search = await call("searchAdminNotificationLogs", admin,
              filters);
          assert.ok(search.result, JSON.stringify(search));
          indexed = search.result.logs.filter((row) => row.path === logPath);
          if (!indexed.length) {
            await new Promise((resolve) => setTimeout(resolve, 250));
          }
        }
        assert.equal(indexed.length, 1);
        assert.equal(indexed[0].channel, "Reservation cancellation");
        assert.equal(indexed[0].delivery, delivery);
      }
    });

test("owner rejection denies a deletion-pending account", async () => {
  const site = "pending-owner-" + suffix;
  const reservation = db.doc("reservation/pending-owner-" + suffix);
  await db.doc("campsite/" + site).set({ownerID: accounts.owner.accountId});
  await reservation.set({
    accountId: accounts.reviewer.accountId,
    campsiteId: site,
    cancelled: false,
    status: "confirmed",
    bookedPeriodStart: Timestamp.fromMillis(Date.now() + 60000),
    bookedPeriodEnd: Timestamp.fromMillis(Date.now() + 120000),
  });
  const ownerProfile = db.doc("accounts/" + accounts.owner.accountId);
  await ownerProfile.update({deletionPending: true});
  try {
    const response = await call("rejectOwnerReservation", accounts.owner, {
      reservationId: reservation.id,
    });
    assert.equal(response.error.status, "PERMISSION_DENIED");
    assert.equal((await reservation.get()).get("cancelled"), false);
  } finally {
    await ownerProfile.update({deletionPending: false});
  }
});

test("moderation preserves reviews and updates the average", async () => {
  const {reviewer, outsider, admin} = accounts;
  const campsiteId = "rated-site-" + suffix;
  const reservationId = "completed-" + suffix;
  const site = db.doc("campsite/" + campsiteId);
  const reservation = db.doc("reservation/" + reservationId);
  await site.set({
    ownerID: accounts.owner.accountId,
    rating: [4],
    averageRating: 4,
  });
  const scoreOnly = site.collection("ratings").doc(outsider.accountId);
  const scoreOnlyVersion = Timestamp.now();
  await scoreOnly.set({score: 4, updatedAt: scoreOnlyVersion});
  await reservation.set({
    ...validBooking,
    accountId: reviewer.accountId,
    campsiteId,
  });
  const data = {
    accountId: reviewer.accountId,
    campsiteId,
    reservationId,
    score: 2,
    review: "Nice trail.",
  };
  const score = site.collection("ratings").doc(reviewer.accountId);
  assert.equal(
      (await call("saveCampsiteFeedback", outsider, data)).error.status,
      "PERMISSION_DENIED",
  );
  assert.equal(
      (await patch(accounts.owner, site.path, {rating: [5]}, true)).status,
      403,
  );
  assert.equal((await patch(reviewer, score.path, {score: 5})).status, 403);
  assert.equal((await read(outsider, reservation.path)).status, 403);
  assert.equal((await read(reviewer, reservation.path)).status, 200);
  assert.deepEqual(
      (await call("saveCampsiteFeedback", reviewer, data)).result,
      {},
  );
  assert.equal((await site.get()).get("averageRating"), 3);
  const original = (await score.get()).get("updatedAt");
  const removal = {
    campsiteId,
    accountId: reviewer.accountId,
    adminAccountId: admin.accountId,
    updatedAt: {
      seconds: original.seconds,
      nanoseconds: original.nanoseconds,
    },
  };
  assert.deepEqual(
      (
        await call("saveCampsiteFeedback", reviewer, {
          accountId: reviewer.accountId,
          campsiteId,
          reservationId,
          review: "Edited review.",
        })
      ).result,
      {},
  );
  assert.equal((await score.get()).get("score"), 2);
  assert.equal(
      (await call("removeCampsiteFeedback", reviewer, removal)).error.status,
      "PERMISSION_DENIED",
  );
  assert.equal(
      (await call("removeCampsiteFeedback", admin, removal)).error.status,
      "FAILED_PRECONDITION",
  );
  assert.equal((await score.get()).get("review"), "Edited review.");
  assert.deepEqual((await site.get()).get("rating"), [4, 2]);
  const latest = (await score.get()).get("updatedAt");
  removal.updatedAt = {
    seconds: latest.seconds,
    nanoseconds: latest.nanoseconds,
  };
  assert.deepEqual(
      (await call("removeCampsiteFeedback", admin, removal)).result,
      {},
  );
  assert.deepEqual((await site.get()).get("rating"), [4]);
  assert.equal((await site.get()).get("averageRating"), 4);
  const remaining = await score.get();
  assert.equal(remaining.get("score"), undefined);
  assert.equal(remaining.get("review"), "Edited review.");
  assert.equal(remaining.get("reservationId"), reservationId);
  assert.equal((await read(reviewer, score.path)).status, 200);
  assert.equal(
      (await call("removeCampsiteFeedback", admin, removal)).error.status,
      "FAILED_PRECONDITION",
  );
  assert.equal((await score.get()).get("review"), "Edited review.");
  assert.equal((await site.get()).get("averageRating"), 4);

  assert.deepEqual(
      (await call("removeCampsiteFeedback", admin, {
        ...removal,
        accountId: outsider.accountId,
        updatedAt: {
          seconds: scoreOnlyVersion.seconds,
          nanoseconds: scoreOnlyVersion.nanoseconds,
        },
      })).result,
      {},
  );
  assert.equal((await scoreOnly.get()).exists, false);
  const unrated = await site.get();
  assert.deepEqual(unrated.get("rating"), []);
  assert.equal(unrated.get("averageRating"), undefined);
});

test("verified admin can moderate managed campsite images", async () => {
  const {admin, outsider, otherBackup} = accounts;
  const site = db.doc("campsite/managed-images-" + suffix);
  const selected = "campsites/" + site.id + "/selected.png";
  const other = "campsites/" + site.id + "/other.png";
  const bucket = getStorage(app).bucket(projectId + ".appspot.com");
  await bucket.file(selected).save(Buffer.from("selected image"));
  await bucket.file(other).save(Buffer.from("another image"));
  await site.set({
    ownerID: accounts.owner.accountId,
    compressedImages: ["first", "keep"],
    imagePath: selected,
    promoImagePaths: [selected, other],
  });
  const deleteObject = (account) =>
    fetch(
        "http://127.0.0.1:9199/v0/b/" +
        bucket.name +
        "/o/" +
        encodeURIComponent(selected),
        {
          method: "DELETE",
          headers: {Authorization: "Firebase " + account.idToken},
        },
    );
  for (const user of [outsider, otherBackup]) {
    assert.equal(
        (await patch(user, site.path, {compressedImages: ["keep"]}, true))
            .status,
        403,
    );
    assert.equal(
        (
          await patch(
              user,
              site.path,
              {imagePath: "", promoImagePaths: [other]},
              true,
          )
        ).status,
        403,
    );
    assert.equal((await deleteObject(user)).status, 403);
  }
  assert.equal(
      (await patch(admin, site.path, {compressedImages: ["keep"]}, true))
          .status,
      200,
  );
  assert.deepEqual((await site.get()).get("compressedImages"), ["keep"]);
  assert.equal((await deleteObject(admin)).status, 204);
  assert.equal(
      (
        await patch(
            admin,
            site.path,
            {imagePath: "", promoImagePaths: [other]},
            true,
        )
      ).status,
      200,
  );
  assert.equal((await site.get()).get("imagePath"), "");
  assert.deepEqual((await site.get()).get("promoImagePaths"), [other]);
  assert.equal((await bucket.file(selected).exists())[0], false);
  assert.equal((await bucket.file(other).exists())[0], true);
  assert.equal(
      (await patch(admin, site.path, {ownerID: admin.accountId}, true)).status,
      403,
  );
});

// AI Citation [AI-22-Bhav]. See the team AI Documentation.
test("profile uploads enforce size, type and ownership on create and update",
    async () => {
      const {allowed, outsider, admin} = accounts;
      const bucket = getStorage(app).bucket(projectId + ".appspot.com");
      const path = "profile_images/" + allowed.accountId + "/boundary.jpg";
      const url = "http://127.0.0.1:9199/v0/b/" + bucket.name + "/o";
      const upload = (account, type, size) => fetch(
          url + "?name=" + encodeURIComponent(path), {
            method: "POST",
            headers: {"Authorization": "Firebase " + account.idToken,
              "Content-Type": type, "X-Goog-Upload-Protocol": "raw"},
            body: Buffer.alloc(size),
          });
      const remove = (account) => fetch(url + "/" + encodeURIComponent(path), {
        method: "DELETE",
        headers: {Authorization: "Firebase " + account.idToken},
      });
      const limit = 150 * 1024;
      assert.equal((await upload(outsider, "image/jpeg", 1)).status, 403);
      for (const existing of [false, true]) {
        assert.equal((await bucket.file(path).exists())[0], existing);
        assert.equal((await upload(allowed, "image/png", 32)).status, 403);
        assert.equal((await upload(allowed, "image/jpeg", 0)).status, 403);
        const oversized = await upload(allowed, "image/jpeg", limit + 1);
        assert.equal(oversized.status, 403);
        assert.equal((await upload(allowed, "image/jpeg", limit)).status, 200);
      }
      assert.equal((await remove(outsider)).status, 403);
      assert.equal((await remove(allowed)).status, 204);
      await bucket.file(path).save(Buffer.from("legacy image/png"));
      assert.equal((await remove(admin)).status, 204);
    });

test("profile moderation removes legacy and Storage photos with an audit",
    async () => {
      const {otherBackup, admin} = accounts;
      const ownerId = otherBackup.accountId;
      const profile = db.doc("accounts/" + ownerId);
      const path = "profile_images/" + ownerId + "/moderation.jpg";
      const bucket = getStorage(app).bucket(projectId + ".appspot.com");
      const file = bucket.file(path);
      const hash = (value) => createHash("sha256").update(value).digest("hex");
      for (const compressed of [true, false]) {
        const value = compressed ?
          Buffer.from("legacy photo").toString("base64") : path;
        const field = compressed ? "compressedImage" : "imagePath";
        const data = {
          ownerId, type: "profile", compressed, digest: hash(value),
        };
        if (!compressed) {
          await file.save(Buffer.from("stored photo"),
              {contentType: "image/jpeg"});
          const [metadata] = await file.getMetadata();
          data.generation = metadata.generation;
        }
        await profile.update({
          [field]: value, imageUploadedAt: Timestamp.now(),
        });
        assert.equal((await call("moderateUploadedImage", otherBackup, data))
            .error.status, "PERMISSION_DENIED");
        const audit = db.doc("imageModeration/" +
          hash(JSON.stringify(["profile", ownerId, compressed, data.digest])));
        for (let attempt = 0; attempt < 2; attempt++) {
          const removed = await call("moderateUploadedImage", admin, data);
          assert.deepEqual(removed.result, {});
        }
        const saved = await profile.get();
        assert.equal(saved.get(field), "");
        assert.equal(saved.get("imageUploadedAt"), undefined);
        assert.equal(saved.get("name"), "otherBackup");
        const record = await audit.get();
        assert.equal(record.get("status"), "REMOVED");
        assert.equal(record.get("adminId"), admin.localId);
        assert.ok(record.get("removedAt") instanceof Timestamp);
        assert.equal((await audit.collection("attempts").get()).size, 1);
        assert.equal((await file.exists())[0], false);
      }
    });

test("profile cleanup is atomic and can be retried", async () => {
  const {deleting, outsider} = accounts;
  const accountId = deleting.accountId;
  const profile = db.doc("accounts/" + accountId);
  const id = "cleanup-" + suffix;
  const campsiteId = "cleanup-site-" + suffix;
  const site = db.doc("campsite/" + campsiteId);
  const lottery = db.doc("lottery/" + id);
  const entry = db.doc("waitingList/" + id + "_" + accountId);
  const past = db.doc("reservation/past-" + suffix);
  const future = db.doc("reservation/future-" + suffix);
  const score = site.collection("ratings").doc(accountId);

  await Promise.all([
    profile.set({id: accountId, userType: "entrant"}),
    site.set({
      ownerID: accounts.owner.accountId,
      rating: [4],
      averageRating: 4,
    }),
    lottery.set({campsiteId, entrantCount: 2}),
    entry.set({accountId, lotteryId: id, drawStatus: "WAITING"}),
    past.set({...validBooking, accountId, campsiteId}),
    future.set({
      ...validBooking,
      accountId,
      campsiteId,
      bookedPeriodEnd: Timestamp.fromMillis(Date.now() + 60000),
    }),
    score.set({accountId, campsiteId, score: 5}),
  ]);

  const args = {accountId};
  assert.equal(
      (await call("deleteProfile", outsider, args)).error.status,
      "PERMISSION_DENIED",
  );
  assert.equal(
      (
        await fetch(firestore + "/" + profile.path, {
          method: "DELETE",
          headers: {Authorization: "Bearer " + deleting.idToken},
        })
      ).status,
      403,
  );

  // An inconsistent score makes cleanup fail before any state is committed.
  assert.equal(
      (await call("deleteProfile", deleting, args)).error.status,
      "FAILED_PRECONDITION",
  );
  assert.equal((await profile.get()).exists, true);
  assert.equal((await profile.get()).get("deletionPending"), undefined);
  assert.equal((await entry.get()).exists, true);
  assert.equal((await future.get()).get("cancelled"), false);
  assert.equal(
      (
        await patch(
            deleting,
            profile.path,
            {notificationsEnabled: false},
            true,
        )
      ).status,
      200,
  );

  await site.update({rating: [5, 4], averageRating: 4.5});
  assert.ok((await call("deleteProfile", deleting, args)).result);
  assert.equal((await profile.get()).exists, false);
  assert.equal((await entry.get()).exists, false);
  assert.equal((await score.get()).exists, false);
  assert.deepEqual((await site.get()).get("rating"), [4]);
  assert.equal((await site.get()).get("averageRating"), 4);
  assert.equal((await lottery.get()).get("entrantCount"), 1);
  assert.equal((await past.get()).get("cancelled"), false);
  assert.equal((await past.get()).get("accountId"), undefined);
  assert.equal((await future.get()).get("cancelled"), true);
  assert.equal((await future.get()).get("accountId"), undefined);
});

test("validates sends and delivers only to the chosen entrant", async () => {
  const owner = accounts.owner;
  const allowed = accounts.allowed;
  const recipients = await call(
      "listLotteryNotificationRecipients",
      owner,
      {lotteryId},
  );
  assert.deepEqual(
      new Set(recipients.result.map((recipient) => recipient.accountId)),
      new Set([allowed.accountId, accounts.optedOut.accountId]),
  );
  for (const invalid of [{message: "  \n"}, {allEntrants: false}]) {
    assert.equal(
        (await send(owner, invalid)).error.status,
        "INVALID_ARGUMENT",
    );
  }
  const empty = await send(owner, {lotteryId: emptyLotteryId});
  assert.equal(empty.error.status, "FAILED_PRECONDITION");
  assert.equal(
      (
        await send(owner, {
          allEntrants: false,
          recipientIds: [accounts.outsider.accountId],
        })
      ).error.status,
      "FAILED_PRECONDITION",
  );

  const request = {
    allEntrants: false,
    recipientIds: [allowed.accountId],
    requestId: randomUUID(),
  };
  const result = {result: {intended: 1, delivered: 1}};
  assert.deepEqual(await send(owner, request), result);
  assert.deepEqual(await send(owner, request), result);
  const {result: messages} = await inbox(allowed);
  assert.equal(messages.length, 1);
  assert.equal(messages[0].message, "The south access road is closed.");
  assert.equal(messages[0].lotteryName, "Whispering Pines");
  assert.ok(messages[0].sentAtMillis > 0);
  assert.deepEqual((await inbox(accounts.optedOut)).result, []);
  assert.deepEqual((await inbox(accounts.outsider)).result, []);
  const spoof = await call(
      "listReceivedLotteryNotifications",
      accounts.outsider,
      {accountId: allowed.accountId},
  );
  assert.equal(spoof.error.status, "PERMISSION_DENIED");
  const path = `${firestore}/lotteryNotifications/${messages[0].id}`;
  const response = await fetch(path, {
    headers: {Authorization: `Bearer ${allowed.idToken}`},
  });
  assert.equal(response.status, 403);
});

test("verified winner promotes first eligible backup in order", async () => {
  const {winner, otherBackup, outsider, allowed, late} = accounts;
  const id = "completed-" + suffix;
  const missing = "missing-" + suffix;
  const available = [
    allowed.accountId,
    otherBackup.accountId,
    late.accountId,
  ];
  const backupIds = [missing, ...available];
  const event = db.doc("lottery/" + id);
  const result = db.doc("lotteryDrawResults/" + id);
  const registrationRef = (accountId) =>
    db.doc("waitingList/" + id + "_" + accountId);
  await event.set({campsiteId, numberOfWinners: 1, drawCompleted: true});
  await result.set({
    winnerIds: [winner.accountId],
    backupIds,
    winnerCount: 1,
    backupCount: backupIds.length,
  });
  await registrationRef(winner.accountId).set({
    accountId: winner.accountId,
    lotteryId: id,
    drawStatus: "WINNER",
  });
  for (const [index, accountId] of backupIds.entries()) {
    await registrationRef(accountId).set({
      accountId,
      lotteryId: id,
      drawStatus: "BACKUP",
      backupPosition: index + 1,
    });
  }
  const args = {lotteryId: id, accountId: winner.accountId};
  assert.equal(
      (await call("declineLotteryOffer", otherBackup, args)).error.status,
      "PERMISSION_DENIED",
  );
  assert.equal(
      (await call("declineLotteryOffer", outsider, args)).error.status,
      "PERMISSION_DENIED",
  );
  assert.equal(
      (await commit(winner, [update(result.path, {backupIds: []})])).status,
      403,
  );
  assert.equal(
      (
        await commit(winner, [
          update(registrationRef(winner.accountId).path, {
            drawStatus: "DECLINED",
          }),
        ])
      ).status,
      403,
  );
  assert.deepEqual((await result.get()).get("backupIds"), backupIds);
  assert.deepEqual(
      (await call("declineLotteryOffer", winner, args)).result,
      {},
  );
  const updated = (await result.get()).data();
  assert.deepEqual(updated.winnerIds, [available[0]]);
  assert.deepEqual(updated.backupIds, [
    missing,
    available[1],
    available[2],
  ]);
  assert.deepEqual(updated.declinedIds, [winner.accountId]);
  assert.equal(
      (await registrationRef(winner.accountId).get()).get("drawStatus"),
      "DECLINED",
  );
  assert.equal(
      (await registrationRef(allowed.accountId).get()).get("drawStatus"),
      "WINNER",
  );
  assert.equal(
      (await registrationRef(otherBackup.accountId).get()).get(
          "backupPosition",
      ),
      2,
  );
  assert.equal(
      (await registrationRef(late.accountId).get()).get("backupPosition"),
      3,
  );
  assert.deepEqual(
      (await call("declineLotteryOffer", allowed, {lotteryId: id})).result,
      {},
  );
  assert.deepEqual((await result.get()).get("winnerIds"), [
    otherBackup.accountId,
  ]);
});

test("everyone uses current membership and honors opt-outs", async () => {
  const owner = accounts.owner;
  const allowed = accounts.allowed;
  const optedOut = accounts.optedOut;
  const late = accounts.late;
  const previousInbox = await inbox(allowed);
  assert.equal((await registration(allowed, 1, false)).status, 200);
  assert.equal((await registration(late, 2, true)).status, 200);
  await db
      .doc(`waitingList/${lotteryId}_${late.accountId}`)
      .update({drawStatus: "BACKUP"});
  assert.equal(
      (
        await send(owner, {
          allEntrants: false,
          recipientIds: [allowed.accountId],
        })
      ).error.status,
      "FAILED_PRECONDITION",
  );
  const message = "Use the north gate this weekend.";
  assert.deepEqual(await send(owner, {message}), {
    result: {intended: 2, delivered: 1},
  });
  assert.equal((await inbox(late)).result[0].message, message);
  assert.deepEqual(await inbox(allowed), previousInbox);
  assert.deepEqual((await inbox(optedOut)).result, []);

  const saved = await db
      .collection("lotteryNotifications")
      .where("lotteryId", "==", lotteryId)
      .get();
  const records = saved.docs
      .map((document) => document.data())
      .filter((data) => data.message === message);
  assert.equal(records.length, 1);
  const [record] = records;
  assert.ok(record.sentAt instanceof Timestamp);
  assert.equal(record.senderAccountId, owner.accountId);
  assert.deepEqual(
      new Set(record.intendedRecipientIds),
      new Set([late.accountId, optedOut.accountId]),
  );
  assert.deepEqual(record.deliveredRecipientIds, [late.accountId]);
  try {
    assert.equal((await patch(optedOut, `accounts/${optedOut.accountId}`,
        {notificationsEnabled: true}, true)).status, 200);
    assert.deepEqual((await inbox(optedOut)).result, []);
    assert.equal((await patch(late, `accounts/${late.accountId}`,
        {notificationsEnabled: false}, true)).status, 200);
    assert.deepEqual((await inbox(late)).result, []);
  } finally {
    await Promise.all([
      db.doc("accounts/" + optedOut.accountId)
          .update({notificationsEnabled: false}),
      db.doc("accounts/" + late.accountId).update({notificationsEnabled: true}),
    ]);
  }
});

// AI Citation [AI-02-Bhav]
// OpenAI, Codex, US 02.10.02, 2026-11-27. Generated history emulator tests.
// See Bhav's entry in the team's AI Documentation.
test("sent history returns only the owner's records in newest-first order",
    async () => {
      const {owner, allowed, optedOut, outsider, admin} = accounts;
      const saved = db.collection("lotteryNotifications");
      const history = "listSentLotteryNotifications";
      const details = "getSentLotteryNotification";
      const newest = {
        senderAccountId: owner.accountId,
        lotteryId,
        lotteryName: "Whispering Pines",
        campsiteId,
        message: "Check the updated arrival instructions.",
        allEntrants: true,
        intendedRecipientIds: [
          allowed.accountId, optedOut.accountId, `auth_deleted-${suffix}`,
        ],
        deliveredRecipientIds: [allowed.accountId],
        sentAt: new Timestamp(2, 2000),
      };
      const newestId = `history-z-new-${suffix}`;
      const oldestId = `history-a-old-${suffix}`;
      const privateId = `history-private-${suffix}`;
      await saved.doc(newestId).set(newest);
      await saved.doc(oldestId).set({
        ...newest,
        message: "The south gate is closed.",
        sentAt: new Timestamp(2, 1000),
      });
      await saved.doc(privateId).set({
        ...newest,
        senderAccountId: outsider.accountId,
      });

      const summary = {
        id: newestId,
        lotteryName: newest.lotteryName,
        message: newest.message,
        sentAtMillis: 2000,
        intended: 3,
        delivered: 1,
      };
      const {result: sent} = await call(history, owner, {});
      const ids = sent.map((notification) => notification.id);
      assert.deepEqual(ids.slice(-2), [newestId, oldestId]);
      assert.equal(ids.includes(privateId), false);
      assert.deepEqual(sent.at(-2), summary);
      assert.deepEqual(await call(details, owner, {notificationId: newestId}), {
        result: {
          ...summary,
          recipients: [
            {name: "allowed", delivered: true},
            {name: "optedOut", delivered: false},
            {name: "Unnamed entrant", delivered: false},
          ],
        },
      });

      assert.deepEqual(await call(history, admin, {}), {result: []});
      assert.equal((await call(history, null, {})).error.status,
          "UNAUTHENTICATED");
      assert.equal((await call(history, outsider, {
        accountId: owner.accountId,
      })).error.status, "PERMISSION_DENIED");
      for (const account of [outsider, admin]) {
        assert.equal((await call(details, account, {
          notificationId: newestId,
        })).error.status, "NOT_FOUND");
        assert.equal((await read(account,
            `lotteryNotifications/${newestId}`)).status, 403);
      }
      assert.equal((await read(owner, `lotteryNotifications/${newestId}`))
          .status, 403);
    });

// AI Citation [AI-03-Bhav]
// OpenAI, Codex, US 02.10.02, 2026-11-27. Generated failure and retry tests.
// See Bhav's entry in the team's AI Documentation.
test("records a failed send without delivering or exposing unrelated profiles",
    async () => {
      const {owner, allowed, outsider} = accounts;
      const id = `history-lottery-${suffix}`;
      const message = "Please use the marked parking bays.";
      const draft = {
        lotteryId: id,
        message,
        requestId: randomUUID(),
        allEntrants: false,
        recipientIds: [allowed.accountId, outsider.accountId],
      };
      await db.doc(`lottery/${id}`).set({
        lotteryName: "North Pines",
        campsiteId,
      });
      await db.doc(`waitingList/${id}_${allowed.accountId}`).set({
        lotteryId: id,
        accountId: allowed.accountId,
      });
      const previousInbox = await inbox(allowed);

      const {error} = await send(owner, draft);
      assert.equal(error.status, "FAILED_PRECONDITION");
      assert.equal(error.details.recordedFailure, true);
      assert.deepEqual(await send(owner, draft), {error});
      assert.equal((await send(owner, {...draft, message: "Changed"}))
          .error.status, "ALREADY_EXISTS");

      const history = "listSentLotteryNotifications";
      const {result} = await call(history, owner, {});
      const entries = result.filter((row) => row.message === message);
      assert.equal(entries.length, 1);
      const [failure] = entries;
      assert.equal(failure.failureReason, error.message);
      assert.equal(failure.delivered, 0);
      const details = "getSentLotteryNotification";
      const detail = await call(details, owner, {notificationId: failure.id});
      assert.deepEqual(detail.result.recipients, [
        {name: "allowed", delivered: false},
      ]);
      assert.deepEqual(await inbox(allowed), previousInbox);
      assert.equal((await call(details, outsider, {
        notificationId: failure.id,
      })).error.status, "NOT_FOUND");

      await db.doc(`waitingList/${id}_${outsider.accountId}`).set({
        lotteryId: id,
        accountId: outsider.accountId,
      });
      const delivered = {result: {intended: 2, delivered: 2}};
      assert.deepEqual(await send(owner, draft), delivered);
      assert.deepEqual(await send(owner, draft), delivered);
      const updated = (await call(history, owner, {})).result
          .filter((row) => row.message === message);
      assert.equal(updated.length, 2);
      assert.equal(updated[0].delivered, 2);
      assert.deepEqual(updated[1], failure);
    });

test("recovers failed transactions and preserves sends with a lost response",
    async () => {
      const {owner, allowed} = accounts;
      const id = `recovery-lottery-${suffix}`;
      await db.doc(`lottery/${id}`).set({
        lotteryName: "West Pines",
        campsiteId,
      });
      await db.doc(`waitingList/${id}_${allowed.accountId}`).set({
        lotteryId: id,
        accountId: allowed.accountId,
      });
      for (const committed of [false, true]) {
        let first = true;
        const client = {
          collection: (path) => db.collection(path),
          runTransaction: async (action) => {
            if (!first) {
              return db.runTransaction(action);
            }
            first = false;
            if (committed) {
              await db.runTransaction(action);
            }
            throw new Error("Simulated loss of the transaction response");
          },
        };
        const message = committed ? "Bring a flashlight." : "Pack out trash.";
        const request = {
          auth: {uid: owner.localId},
          data: {
            accountId: owner.accountId,
            lotteryId: id,
            message,
            requestId: randomUUID(),
            allEntrants: true,
            recipientIds: [],
          },
        };
        const {sendLotteryNotification: sendAttempt} =
          lotteryNotifications(client);
        if (committed) {
          assert.deepEqual(await sendAttempt.run(request), {
            intended: 1, delivered: 1,
          });
        } else {
          await assert.rejects(sendAttempt.run(request), {
            code: "failed-precondition",
            details: {recordedFailure: true},
          });
        }
        const history = await call("listSentLotteryNotifications", owner, {});
        const entries = history.result.filter((row) => row.message === message);
        assert.equal(entries.length, 1);
        assert.equal(Boolean(entries[0].failureReason), !committed);
        assert.equal(entries[0].delivered, committed ? 1 : 0);
      }
    });

// AI Citation [AI-04-Bhav]
// OpenAI, Codex, US 02.10.02, 2026-11-27. Tested new and legacy history names.
// See Bhav's entry in the team's AI Documentation.
test("sent names survive profile changes and older records still look them up",
    async () => {
      const {owner, allowed, optedOut} = accounts;
      const id = `history-names-${suffix}`;
      const message = "The gate opens at noon.";
      const allowedRef = db.doc(`accounts/${allowed.accountId}`);
      const optedOutRef = db.doc(`accounts/${optedOut.accountId}`);
      const originalProfiles = await db.getAll(allowedRef, optedOutRef);
      await db.doc(`lottery/${id}`).set({
        lotteryName: "East Pines",
        campsiteId,
      });
      for (const {accountId} of [allowed, optedOut]) {
        await db.doc(`waitingList/${id}_${accountId}`).set({
          lotteryId: id,
          accountId,
        });
      }

      try {
        await allowedRef.update({
          name: " Taylor North ",
          notificationsEnabled: true,
        });
        await optedOutRef.update({
          name: "Morgan Lake",
          notificationsEnabled: false,
        });
        assert.deepEqual(await send(owner, {lotteryId: id, message}), {
          result: {intended: 2, delivered: 1},
        });
        const history = await call("listSentLotteryNotifications", owner, {});
        const notification = history.result.find(
            (row) => row.message === message,
        );
        const saved = await db.collection("lotteryNotifications")
            .doc(notification.id).get();
        const {recipientNames, ...legacyRecord} = saved.data();
        assert.deepEqual(recipientNames, {
          [allowed.accountId]: "Taylor North",
          [optedOut.accountId]: "Morgan Lake",
        });
        const legacyId = `legacy-names-${suffix}`;
        await db.doc(`lotteryNotifications/${legacyId}`).set(legacyRecord);

        await allowedRef.update({name: "Taylor West"});
        await optedOutRef.delete();
        const details = "getSentLotteryNotification";
        const current = await call(details, owner, {
          notificationId: notification.id,
        });
        const legacy = await call(details, owner, {notificationId: legacyId});
        assert.deepEqual(new Set(current.result.recipients), new Set([
          {name: "Taylor North", delivered: true},
          {name: "Morgan Lake", delivered: false},
        ]));
        assert.deepEqual(new Set(legacy.result.recipients), new Set([
          {name: "Taylor West", delivered: true},
          {name: "Unnamed entrant", delivered: false},
        ]));
      } finally {
        for (const profile of originalProfiles) {
          await profile.ref.set(profile.data());
        }
      }
    });

test("owner revocation cancels activity and preserves history",
    async () => {
      const {admin, revokedOwner, revocationEntrant: entrant} = accounts;
      const site = db.doc("campsite/revocation-" + suffix);
      const lottery = db.doc("lottery/revocation-" + suffix);
      const booking = db.doc("reservation/revocation-" + suffix);
      const completed = db.doc("reservation/revocation-past-" + suffix);
      const optedOutBooking = db.doc("reservation/revocation-optout-" + suffix);
      const audit = db.doc("ownerRemovalAudit/" + revokedOwner.accountId);
      const marker = "revokedCampsiteOwners/" + revokedOwner.accountId;
      const now = Date.now();
      const request = {
        ownerId: revokedOwner.accountId,
        reason: "Policy violation",
      };
      const withoutSites = await call("removeOwnerPrivileges", admin, request);
      assert.equal(withoutSites.error.status, "FAILED_PRECONDITION");
      const profile = db.doc("accounts/" + revokedOwner.accountId);
      const beforeRemoval = await profile.get();
      assert.notEqual(beforeRemoval.get("ownerPrivilegesRevoked"), true);
      assert.equal((await audit.get()).exists, false);
      assert.equal((await db.doc(marker).get()).exists, false);

      await site.set({ownerID: revokedOwner.accountId});
      await lottery.set({
        campsiteId: site.id,
        entrantCount: 0,
        registrationStart: now - 60000,
        registrationEnd: now + 600000,
      });
      const bookingData = {
        accountId: entrant.accountId,
        campsiteId: site.id,
        cancelled: false,
        bookedPeriodStart: Timestamp.fromMillis(now + 3600000),
        bookedPeriodEnd: Timestamp.fromMillis(now + 7200000),
      };
      await booking.set(bookingData);
      await completed.set({
        ...bookingData,
        bookedPeriodStart: Timestamp.fromMillis(now - 7200000),
        bookedPeriodEnd: Timestamp.fromMillis(now - 3600000),
      });
      await optedOutBooking.set({
        ...bookingData,
        accountId: accounts.optedOut.accountId,
      });
      const joined = await registration(entrant, 1, true, lottery.id);
      assert.equal(joined.status, 200);
      const result = db.doc("lotteryDrawResults/" + lottery.id);
      await result.set({winnerIds: [entrant.accountId]});

      assert.equal(
          (await call("removeOwnerPrivileges", entrant, request)).error.status,
          "PERMISSION_DENIED",
      );
      assert.equal((await audit.get()).exists, false);
      assert.deepEqual(
          (await call("removeOwnerPrivileges", admin, request)).result, {},
      );
      assert.deepEqual((await read(admin, audit.path)).status, 200);
      assert.deepEqual((await read(entrant, audit.path)).status, 403);
      const directWrite = await patch(revokedOwner, marker, {revoked: false});
      assert.equal(directWrite.status, 403);

      const account = await db.doc("accounts/" + revokedOwner.accountId).get();
      assert.equal(account.get("ownerPrivilegesRevoked"), true);
      const entry = (await audit.get()).data();
      assert.equal(entry.adminId, admin.accountId);
      assert.equal(entry.ownerId, revokedOwner.accountId);
      assert.equal(entry.reason, request.reason);
      assert.ok(entry.timestamp instanceof Timestamp);
      await call("removeOwnerPrivileges", admin, {...request, reason: "Retry"});
      assert.deepEqual((await audit.get()).data(), entry);

      const cancelled = (await booking.get()).data();
      assert.equal(cancelled.status, "cancelled");
      assert.equal(cancelled.cancelled, true);
      assert.equal(cancelled.accountId, entrant.accountId);
      assert.equal(cancelled.cancelledBy, admin.accountId);
      assert.equal(cancelled.cancelledByRole, "administrator");
      assert.ok(cancelled.cancelledAt instanceof Timestamp);
      assert.equal((await completed.get()).get("cancelled"), false);
      assert.equal((await optedOutBooking.get()).get("cancelled"), true);
      assert.equal((await lottery.get()).get("drawStatus"), "CANCELLED");
      const winners = (await result.get()).get("winnerIds");
      assert.deepEqual(winners, [entrant.accountId]);
      const notices = (await inbox(entrant)).result.filter((notification) =>
        notification.message.includes("has been cancelled"),
      );
      assert.equal(notices.length, 2);
      const optedOutNotices = await db.collection("lotteryNotifications")
          .where("deliveredRecipientIds", "array-contains",
              accounts.optedOut.accountId).get();
      assert.ok(optedOutNotices.docs.every((notice) =>
        notice.get("campsiteId") !== site.id,
      ));

      const blockedJoin = await registration(admin, 2, true, lottery.id);
      assert.equal(blockedJoin.status, 403);
      const blockedEdit =
        await patch(revokedOwner, site.path, {name: "Changed"}, true);
      assert.equal(blockedEdit.status, 403);
      assert.equal(
          (await call("listOwnerReservations", revokedOwner, {})).error.status,
          "PERMISSION_DENIED",
      );
      assert.equal((await read(admin, booking.path)).status, 200);
      assert.equal((await lottery.get()).get("entrantCount"), 1);
      const entryId = `${lottery.id}_${entrant.accountId}`;
      assert.equal((await db.doc(`waitingList/${entryId}`).get()).exists, true);
    });
