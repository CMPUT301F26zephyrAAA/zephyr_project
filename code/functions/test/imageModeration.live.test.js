// Hiral - [AI-16] OpenAI ChatGPT Implement admin assigning roles functionality
// Verifies the deployed callable against disposable cloud Firebase fixtures.
const assert = require("node:assert/strict");
const {createHash, randomUUID} = require("node:crypto");
const {test} = require("node:test");
const {initializeApp, deleteApp} = require("firebase-admin/app");
const {getFirestore} = require("firebase-admin/firestore");
const {getStorage} = require("firebase-admin/storage");

const projectId = process.env.ZEPHYR_IMAGE_TEST_PROJECT;
const bucketName = process.env.ZEPHYR_IMAGE_TEST_BUCKET;
const adminToken = process.env.ZEPHYR_IMAGE_TEST_ADMIN_TOKEN;
const ordinaryToken = process.env.ZEPHYR_IMAGE_TEST_ENTRANT_TOKEN;
const enabled = !!(projectId && bucketName && adminToken && ordinaryToken);

test("live image moderation removes references and bytes with a private audit",
    {skip: !enabled}, async () => {
      for (const variable of [
        "FIRESTORE_EMULATOR_HOST", "FIREBASE_STORAGE_EMULATOR_HOST",
        "STORAGE_EMULATOR_HOST", "FIREBASE_AUTH_EMULATOR_HOST",
      ]) {
        assert.equal(process.env[variable], undefined, variable);
      }
      assert.match(projectId, /^[a-z0-9-]+$/);
      const app = initializeApp({projectId, storageBucket: bucketName});
      const db = getFirestore(app);
      const bucket = getStorage(app).bucket();
      const ownerId = "image-test-" + randomUUID();
      const path = "campsites/" + ownerId + "/test.png";
      const file = bucket.file(path);
      const site = db.collection("campsite").doc(ownerId);
      const inlineImage = Buffer.from("inline fixture").toString("base64");
      const digest = (value) =>
        createHash("sha256").update(value).digest("hex");
      const audits = [];
      const endpoint = "https://us-central1-" + projectId +
        ".cloudfunctions.net/moderateUploadedImage";
      const call = async (data, token) => fetch(endpoint, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          ...(token ? {Authorization: "Bearer " + token} : {}),
        },
        body: JSON.stringify({data}),
      });
      try {
        const firebaseToken = randomUUID();
        await file.save(Buffer.from("storage fixture"), {
          metadata: {metadata: {firebaseStorageDownloadTokens: firebaseToken}},
        });
        const url = "https://firebasestorage.googleapis.com/v0/b/" +
          bucketName + "/o/" + encodeURIComponent(path) +
          "?alt=media&token=" + firebaseToken;
        assert.equal((await fetch(url)).status, 200);
        await site.create({
          name: "Image moderation test",
          imagePath: "/" + path,
          promoImagePaths: ["/" + path],
          compressedImages: [inlineImage],
        });

        const [metadata] = await file.getMetadata();
        for (const [value, compressed] of [
          ["/" + path, false], [inlineImage, true],
        ]) {
          const payload = {
            ownerId, type: "campsite", compressed, digest: digest(value),
            ...(compressed ? {} : {generation: metadata.generation}),
          };
          const imageId = digest(JSON.stringify(
              ["campsite", ownerId, compressed, payload.digest],
          ));
          const audit = db.collection("imageModeration").doc(imageId);
          audits.push(audit);
          assert.equal((await call(payload)).status, 401);
          assert.equal((await call(payload, ordinaryToken)).status, 403);
          assert.equal((await audit.get()).exists, false);
          assert.equal((await call(payload, adminToken)).status, 200);
          assert.equal((await call(payload, adminToken)).status, 200);

          const record = (await audit.get()).data();
          assert.equal(record.imageId, imageId);
          assert.equal(record.status, "REMOVED");
          const claims = JSON.parse(Buffer.from(
              adminToken.split(".")[1], "base64url").toString());
          assert.equal(record.adminId, claims.sub);
          assert.ok(record.removedAt?.toMillis() > 0);
          const attempts = await audit.collection("attempts").get();
          assert.equal(attempts.size, 1);

          const privateAudit = await fetch(
              "https://firestore.googleapis.com/v1/projects/" + projectId +
              "/databases/(default)/documents/imageModeration/" + imageId,
              {headers: {Authorization: "Bearer " + ordinaryToken}},
          );
          assert.equal(privateAudit.status, 403);
        }
        const currentSite = (await site.get()).data();
        assert.equal(currentSite.imagePath, "");
        assert.deepEqual(currentSite.promoImagePaths, []);
        assert.deepEqual(currentSite.compressedImages, []);
        assert.equal((await file.exists())[0], false);
        assert.ok([401, 403, 404].includes((await fetch(url)).status));
      } finally {
        try {
          await Promise.all([
            site.delete(),
            file.delete({ignoreNotFound: true}),
            ...audits.map((audit) => db.recursiveDelete(audit)),
          ]);
        } finally {
          await deleteApp(app);
        }
      }
    });
