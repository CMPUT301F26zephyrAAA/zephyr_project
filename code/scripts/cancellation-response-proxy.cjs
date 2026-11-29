// Drops the cancellation response after the local Firebase emulator commits it.
// AI Citation [AI-57]
// OpenAI, Codex, US 01.07.02, 2026-11-29. Simulates the lost response in the Android reconnect test.
// See Bhav's entry in the team's AI Documentation Google Doc.
//
// Usage: node code/scripts/cancellation-response-proxy.cjs [listen port] [Functions emulator port]
// Point the device's Functions reverse mapping at the proxy: adb reverse tcp:5001 tcp:5002
// Run OwnerReservationChatNavigationTest#reconnectShowsOneReceiptAfterTheCancellationResponseAndReadFail
// with ownerChatEmulator=true and cancellationReconnect=true.
const http = require("node:http");

const port = Number(process.argv[2] ?? 5002);
const functionsPort = Number(process.argv[3] ?? 5001);
const projectPath = "/demo-zephyr-notifications/us-central1/";

http.createServer((incoming, outgoing) => {
  if (!incoming.url.startsWith(projectPath)) {
    outgoing.writeHead(404).end();
    return;
  }

  const request = http.request({
    hostname: "127.0.0.1",
    port: functionsPort,
    method: incoming.method,
    path: incoming.url,
    headers: {...incoming.headers, host: `127.0.0.1:${functionsPort}`},
  }, (response) => {
    if (incoming.url !== projectPath + "cancelEntrantReservation" || response.statusCode !== 200) {
      outgoing.writeHead(response.statusCode, response.headers);
      response.pipe(outgoing);
      return;
    }

    response.on("end", () => {
      process.stdout.write("Discarded a committed cancellation response.\n");
      outgoing.writeHead(503, {"content-type": "application/json"});
      outgoing.end(JSON.stringify({
        error: {status: "UNAVAILABLE", message: "The committed response was lost in the test."},
      }));
    });
    response.resume();
  });
  request.on("error", () => outgoing.writeHead(502).end());
  incoming.pipe(request);
}).listen(port, "127.0.0.1", () => {
  process.stdout.write(`Cancellation response proxy listening on ${port}.\n`);
});
