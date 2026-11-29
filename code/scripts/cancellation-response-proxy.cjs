// Simulates a lost cancellation response or request against the local Firebase emulator.
// AI Citation [AI-57]
// OpenAI, Codex, US 01.07.02, 2026-11-29. Simulates the lost response in the Android reconnect test.
// See Bhav's entry in the team's AI Documentation Google Doc.
//
// Usage: node code/scripts/cancellation-response-proxy.cjs [listen port] [Functions port] [drop-first]
// Point the device's Functions reverse mapping at the proxy: adb reverse tcp:5001 tcp:5002
// Run OwnerReservationChatNavigationTest#reconnectShowsOneReceiptAfterTheCancellationResponseAndReadFail
// with ownerChatEmulator=true and cancellationReconnect=true.
// With drop-first, restart the proxy for each test. Use cancellationRetry=true
// or cancellationLateCommit=true for the corresponding My Trips test.
const http = require("node:http");

const port = Number(process.argv[2] ?? 5002);
const functionsPort = Number(process.argv[3] ?? 5001);
const projectPath = "/demo-zephyr-notifications/us-central1/";
const dropFirst = process.argv[4] === "drop-first";
let dropped = false;

function rejectCancellation(outgoing, message) {
  outgoing.writeHead(503, {"content-type": "application/json"});
  outgoing.end(JSON.stringify({error: {status: "UNAVAILABLE", message}}));
}

http.createServer((incoming, outgoing) => {
  if (!incoming.url.startsWith(projectPath)) {
    outgoing.writeHead(404).end();
    return;
  }

  const isCancellation = incoming.url === projectPath + "cancelEntrantReservation";
  if (isCancellation && dropFirst && !dropped) {
    dropped = true;
    incoming.resume();
    process.stdout.write("Dropped the first cancellation request before forwarding it.\n");
    rejectCancellation(outgoing, "The cancellation request was lost in the test.");
    return;
  }

  const request = http.request({
    hostname: "127.0.0.1",
    port: functionsPort,
    method: incoming.method,
    path: incoming.url,
    headers: {...incoming.headers, host: `127.0.0.1:${functionsPort}`},
  }, (response) => {
    if (!isCancellation || dropFirst || response.statusCode !== 200) {
      outgoing.writeHead(response.statusCode, response.headers);
      response.pipe(outgoing);
      return;
    }

    response.on("end", () => {
      process.stdout.write("Discarded a committed cancellation response.\n");
      rejectCancellation(outgoing, "The committed response was lost in the test.");
    });
    response.resume();
  });
  request.on("error", () => outgoing.writeHead(502).end());
  incoming.pipe(request);
}).listen(port, "127.0.0.1", () => {
  process.stdout.write(`Cancellation response proxy listening on ${port}.\n`);
});
