// Bind the real Node relay to a random loopback port. Only Firebase is in memory.
import { once } from "node:events";
import { appFrom } from "../src/app.js";
import { serve } from "../src/node.js";
import { setUp } from "../src/setup.js";
import { makeTestKey } from "./fixture.js";
import { account, google, services } from "./google.js";

const key = await makeTestKey();
const firebase = google();
const inbox = firebase.phone("cH3kZs8wQ0aB1cD2eF3gH4");
const relay = await setUp(
  { RELAY_KEYS: key, SERVICE_ACCOUNT: JSON.stringify(account), PASSWORD: "test-password", APP: JSON.stringify(appFrom(services)) },
  { caller: () => "127.0.0.1", fetch: firebase.fetch, now: Date.now },
);
const server = serve(request => new URL(request.url).pathname === "/inbox" ? Response.json(inbox) : relay(request));
server.listen(0, "127.0.0.1");
await once(server, "listening");
console.log(server.address().port);
process.stdin.resume();
process.stdin.on("end", () => { server.close(); server.closeAllConnections(); });
