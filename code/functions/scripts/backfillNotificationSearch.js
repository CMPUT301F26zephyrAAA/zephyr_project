// Run after deploying source triggers and the Firestore composite index.
const {applicationDefault, deleteApp, initializeApp} =
  require("firebase-admin/app");
const {getFirestore, FieldPath} = require("firebase-admin/firestore");
const {READY, SOURCES, syncSource} = require("../indexedNotificationLogs");

/** Backfills existing notification documents into the searchable index. */
async function main() {
  const projectId = process.argv[2];
  if (!/^--project=[a-z][a-z0-9-]{4,29}$/.test(projectId || "") ||
      process.argv.length !== 3) {
    throw new Error("Usage: node scripts/backfillNotificationSearch.js " +
      "--project=your-project-id");
  }
  const app = initializeApp({
    credential: applicationDefault(),
    projectId: projectId.slice("--project=".length),
  });
  try {
    const db = getFirestore(app);
    for (const collection of Object.keys(SOURCES)) {
      const query = db.collection(collection)
          .orderBy(FieldPath.documentId()).limit(100);
      let cursor;
      let count = 0;
      let hasMore = true;
      while (hasMore) {
        const {docs} = await (cursor ? query.startAfter(cursor) : query).get();
        if (!docs.length) {
          break;
        }
        for (const doc of docs) {
          await syncSource(db, doc.ref);
          count++;
        }
        cursor = docs.at(-1);
        hasMore = docs.length === 100;
      }
      console.log(collection + ": indexed " + count + " source documents");
    }
    await db.doc(READY).set({ready: true});
  } finally {
    await deleteApp(app);
  }
}
main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
