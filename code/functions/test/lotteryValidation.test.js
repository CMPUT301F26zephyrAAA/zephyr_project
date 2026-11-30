// Exercises the capacity limits shared by the current and legacy writers.
// AI Citation [AI-22-Bhav]. See Bhav's entry in the team AI Documentation.
const assert = require("node:assert/strict");
const {test} = require("node:test");
const {validateCapacity} = require("../lotteryValidation");

test("capacity fits a positive Android integer or is unlimited", () => {
  for (const capacity of [1, 2147483647, null]) {
    assert.doesNotThrow(() => validateCapacity(capacity));
  }
  for (const capacity of [0, -1, 1.5, 2147483648, NaN, Infinity, "2"]) {
    assert.throws(() => validateCapacity(capacity),
        {code: "invalid-argument"});
  }
});

test("open registration preserves unlimited or raises a limit", () => {
  assert.doesNotThrow(() => validateCapacity(null, null, 2, true));
  assert.doesNotThrow(() => validateCapacity(3, 3, 3, true));
  assert.doesNotThrow(() => validateCapacity(4, 3, 3, true));
  for (const [next, previous] of [[2, 3], [null, 3], [4, null]]) {
    assert.throws(() => validateCapacity(next, previous, 2, true),
        {code: "failed-precondition"});
  }
});
