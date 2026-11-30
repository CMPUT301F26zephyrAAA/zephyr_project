// Exercises the availability callable boundaries without a network connection.
// AI Citation [AI-22-Bhav]. See the team AI Documentation Google Doc.
const assert = require("node:assert/strict");
const {test} = require("node:test");
const availability = require("../campsiteAvailability");

test("date checks reject unsigned or invalid ranges", async () => {
  const {listOccupiedCampsites: dates} = availability({});
  await assert.rejects(dates.run({data: {start: 1, end: 2}}),
      {code: "unauthenticated"});
  for (const [start, end] of [[0, 0], [5, 1], [-1, 1], [0, Infinity],
    ["0", 1], [0, 253402300800000]]) {
    await assert.rejects(dates.run({auth: {uid: "user"}, data: {start, end}}),
        {code: "invalid-argument"});
  }
});

test("invalid site edits fail before opening a transaction", async () => {
  const {saveCampsiteDetails: save} = availability({});
  const data = {id: "103", name: "Pine", location: "Lake", description: "",
    maxOccupancy: 3, pricePerNight: 10, rules: "", tags: [], latitude: 45,
    longitude: -110, start: 1, end: 5, images: []};
  await assert.rejects(save.run({data}), {code: "unauthenticated"});
  for (const changes of [{id: "001"}, {name: "  "}, {maxOccupancy: 0},
    {maxOccupancy: 1.2}, {start: 6}, {pricePerNight: NaN}, {latitude: 91},
    {longitude: -181}, {tags: [1]}, {images: [null]}]) {
    await assert.rejects(save.run({auth: {uid: "owner"},
      data: {...data, ...changes}}), {code: "invalid-argument"});
  }
});
