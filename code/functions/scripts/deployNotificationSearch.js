// Deploys the notification search index and functions, then runs the backfill.
const {spawnSync} = require("node:child_process");
const {join} = require("node:path");
const {applicationDefault, deleteApp, initializeApp} =
  require("firebase-admin/app");
const {FieldPath, getFirestore} = require("firebase-admin/firestore");
const {setTimeout: delay} = require("node:timers/promises");
const {INDEX} = require("../indexedNotificationLogs");

const functions = [
  "searchAdminNotificationLogs",
  "indexInAppNotification",
  "indexLotteryPushNotification",
  "indexReservationNotification",
];

/**
 * Runs a rollout step and stops the rollout if it fails.
 * @param {string} command Executable to run.
 * @param {Array<string>} args Arguments to pass.
 * @param {Object} options Child process options.
 */
function run(command, args, options = {}) {
  const result = spawnSync(command, args, {...options, stdio: "inherit"});
  if (result.error) {
    throw result.error;
  }
  if (result.status !== 0) {
    const outcome = result.signal ?? result.status;
    throw new Error(command + " failed (" + outcome + ")");
  }
}

/** Deploys and waits for the indexed query before enabling app search. */
async function main() {
  const project = process.argv[2];
  if (process.argv.length !== 3 ||
      !/^--project=[a-z][a-z0-9-]{4,29}$/.test(project || "")) {
    throw new Error("Usage: npm run deploy:notification-search -- " +
      "--project=your-project-id");
  }
  if (process.env.FIRESTORE_EMULATOR_HOST) {
    throw new Error("Unset FIRESTORE_EMULATOR_HOST before deploying.");
  }
  const app = initializeApp({
    credential: applicationDefault(),
    projectId: project.slice("--project=".length),
  });
  try {
    // Check ADC before deployment. Firebase CLI also needs its own login.
    await getFirestore(app).collection(INDEX).limit(1).get();
    const targets = ["firestore:indexes", ...functions.map((id) =>
      "functions:" + id)].join(",");
    run("firebase", [
      "deploy", "--config", "firebase.json", project, "--only", targets,
      "--non-interactive",
    ], {cwd: join(__dirname, "..", ".."), shell: process.platform === "win32"});

    // The query shape matches the callable's composite index.
    const probe = getFirestore(app).collection(INDEX)
        .where("keys", "array-contains", "__index_readiness_probe__")
        .orderBy("sentAt", "desc").orderBy(FieldPath.documentId(), "desc")
        .limit(1);
    const deadline = Date.now() + 10 * 60 * 1000;
    for (let attempt = 0; ; attempt++) {
      try {
        await probe.get();
        break;
      } catch (error) {
        if (error.code !== 9 || Date.now() >= deadline) {
          throw error;
        }
        if (attempt === 0) {
          console.log("Waiting for the Firestore search index to build.");
        }
        await delay(15000);
      }
    }
    const backfill = join(__dirname, "backfillNotificationSearch.js");
    run(process.execPath, [backfill, project]);
  } finally {
    await deleteApp(app);
  }
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
