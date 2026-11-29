// Hiral - [AI-16] OpenAI ChatGPT Implement admin assigning roles functionality
const assert = require("node:assert/strict");
const {createHash} = require("node:crypto");
const {test} = require("node:test");
const build = require("../imageModeration");

/**
 * Simulates an overwrite immediately after the pending audit commits.
 * @param {boolean} replace Whether a new Storage generation should be written.
 * @param {Object} initialAudit Optional pre-existing removal audit.
 * @param {boolean} revoked Whether the admin has a revocation marker.
 * @return {Object} Callable and observable fake state.
 */
function fixture(replace, initialAudit = {}, revoked = false) {
  const path = "/campsites/site/photo.jpg";
  const parent = {imagePath: path};
  const records = {...initialAudit};
  const parentRef = {};
  const attempt = {id: "attempt"};
  const audit = {collection: () => ({doc: () => attempt})};
  const deletes = [];
  let generation = "17000000000000001";
  let reads = 0;
  let replaced = false;
  const snapshot = (value) => ({
    data: () => value,
    get: (key) => value[key],
  });
  const db = {
    collection: (name) => ({
      doc: (id) => {
        if (name === "revokedAdmins") {
          assert.equal(id, "auth_admin");
          return {get: async () => ({exists: revoked})};
        }
        return name === "campsite" ? parentRef : audit;
      },
    }),
    runTransaction: async (run) => {
      let created = false;
      const result = await run({
        getAll: async () => [snapshot(parent), snapshot(records)],
        get: async () => snapshot(records),
        set: (ref, data) => {
          if (ref === audit) {
            Object.assign(records, data);
            created = true;
          }
        },
        update: (ref, data) => {
          if (ref === parentRef) Object.assign(parent, data);
          if (ref === audit) Object.assign(records, data);
        },
      });
      if (created && replace && !replaced) {
        generation = "17000000000000002";
        replaced = true;
      }
      return result;
    },
  };
  const bucket = {
    name: "test-bucket",
    file: () => ({
      getMetadata: async () => {
        reads++;
        return [{generation}];
      },
      delete: async ({ifGenerationMatch}) => {
        deletes.push(ifGenerationMatch);
        if (ifGenerationMatch !== generation) {
          throw Object.assign(new Error("Generation changed"), {code: 412});
        }
        generation = null;
      },
    }),
  };
  const callable = build(db, () => bucket).moderateUploadedImage;
  const run = (selected = "17000000000000001") => callable.run({
    auth: {uid: "admin", token: {admin: true}},
    data: {
      ownerId: "site",
      type: "campsite",
      compressed: false,
      generation: selected,
      digest: createHash("sha256").update(path).digest("hex"),
    },
  });
  return {
    run, parent, records, deletes,
    generation: () => generation,
    reads: () => reads,
  };
}

test("preserves same-path replacements, including on retry", async () => {
  const state = fixture(true);
  await assert.rejects(state.run, {code: "failed-precondition"});
  await assert.rejects(state.run, {code: "failed-precondition"});
  assert.equal(state.reads(), 2);
  assert.deepEqual(state.deletes, ["17000000000000001"]);
  assert.equal(state.generation(), "17000000000000002");
  assert.equal(state.parent.imagePath, "/campsites/site/photo.jpg");
  assert.equal(state.records.status, "SUPERSEDED");
  await state.run("17000000000000002");
  assert.deepEqual(state.deletes, ["17000000000000001", "17000000000000002"]);
  assert.equal(state.records.status, "REMOVED");
});

test("deletes the selected generation and finalizes the audit", async () => {
  const state = fixture(false);
  await state.run();
  assert.deepEqual(state.deletes, ["17000000000000001"]);
  assert.equal(state.generation(), null);
  assert.equal(state.parent.imagePath, "");
  assert.equal(state.records.status, "REMOVED");
});

test("an explicit selection can replace a legacy pending attempt", async () => {
  const state = fixture(false, {status: "PENDING", attempt: "legacy"});
  await state.run();
  assert.equal(state.reads(), 1);
  assert.deepEqual(state.deletes, ["17000000000000001"]);
  assert.equal(state.records.status, "REMOVED");
});

test("rejects a revoked admin before touching Storage", async () => {
  const state = fixture(false, {}, true);
  await assert.rejects(state.run, {code: "permission-denied"});
  assert.equal(state.reads(), 0);
  assert.deepEqual(state.deletes, []);
  assert.deepEqual(state.records, {});
});
