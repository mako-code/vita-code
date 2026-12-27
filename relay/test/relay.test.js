import assert from "node:assert/strict";
import { createHmac, randomBytes } from "node:crypto";
import { once } from "node:events";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import { appFrom } from "../src/app.js";
import { fromBase64, toBase64Url } from "../src/bytes.js";
import { memoryLimit } from "../src/limit.js";
import { serve } from "../src/node.js";
import { open, readKey, seal } from "../src/seal.js";
import { PerMinute, setUp } from "../src/setup.js";
import worker from "../src/worker.js";
import { makeTestKey } from "./fixture.js";
import { account, google, services } from "./google.js";

const Fid = "cH3kZs8wQ0aB1cD2eF3gH4";
const Day = 86_400_000;
const Password = "a-password-of-ours";

async function relayKey() {
  const text = await makeTestKey();
  return { text, ...(await readKey(text)) };
}

/** A relay, the Google it talks to, one phone, and a computer that signs as T3 Code does. */
async function scene({ limiters, keys, app = appFrom(services) } = {}) {
  const key = await relayKey();
  const clock = { now: Date.parse("2026-12-23T10:00:00Z") };
  const there = google();
  const inbox = there.phone(Fid);
  const handle = await setUp({ RELAY_KEYS: keys?.(key.text) ?? key.text, SERVICE_ACCOUNT: JSON.stringify(account), PASSWORD: Password, APP: JSON.stringify(app) }, { limiters, caller: (request) => request.headers.get("from"), fetch: there.fetch, now: () => clock.now, perMinute: { computer: 20, phone: 60, all: 600, caller: 60, share: 120, gone: 10 } });
  const secret = randomBytes(32);
  const place = { fid: Fid, secret: secret.toString("base64"), word: "kP3xW9qLm2", urgent: true, until: clock.now + 3 * Day, password: Password };
  const address = await seal(key.point, place);
  const post = (body, { at = address, by = secret, time = Math.floor(clock.now / 1000), signature, ...headers } = {}) => {
    const text = typeof body === "string" ? body : JSON.stringify(body);
    const signed = signature ?? `v1,${createHmac("sha256", by).update(`evt_1.${time}.${text}`).digest("base64")}`;
    return handle(new Request(`https://relay.example/v1/${at}`, { method: "POST", body: text, headers: { "webhook-id": "evt_1", "webhook-timestamp": String(time), "webhook-signature": signed, ...headers } }));
  };
  return { key, clock, there, inbox, handle, secret, place, address, post };
}

/** A webhook as T3 Code writes it, with everything that must not get any further. */
const news = {
  eventId: "evt_abc",
  name: "thread.run_settled",
  timestamp: "2026-12-23T10:00:00.000Z",
  data: { type: "thread.run_settled", projectId: "project-7", threadId: "thread-9", runId: "run-3", outcome: "failed" },
  cursor: "abc.12",
};

test("news becomes a message that says nothing but the phone's own word", async () => {
  const { post, inbox, place } = await scene();
  assert.equal((await post(news)).status, 200);
  assert.deepEqual(inbox, [{ fid: Fid, data: { look: place.word }, android: { priority: "HIGH", ttl: "86400s" } }]);
});

test("what can wait does not wake the phone", async () => {
  const { key, place, post, inbox } = await scene();
  await post(news, { at: await seal(key.point, { ...place, urgent: false }) });
  assert.equal(inbox[0].android.priority, "NORMAL");
});

test("the first handshake is answered with its own challenge and tells no phone", async () => {
  const { post, inbox } = await scene();
  const answer = await post({ type: "verification", challenge: "a-b_c" });
  assert.deepEqual([answer.status, await answer.json()], [200, { challenge: "a-b_c" }]);
  assert.equal(inbox.length, 0);
});

test("only who knows the secret is heard, and only for five minutes", async () => {
  const { post, clock, inbox } = await scene();
  const now = Math.floor(clock.now / 1000);
  for (const wrong of [{ by: randomBytes(32) }, { signature: "" }, { signature: "v1,%%%" }, { signature: "v2,AAAA" }, { time: now - 301 }, { time: now + 301 }, { time: "soon" }, { "webhook-id": "evt_2" }]) {
    assert.equal((await post(news, wrong)).status, 401, JSON.stringify(wrong));
  }
  assert.equal((await post({ type: "verification", challenge: "x" }, { by: randomBytes(32) })).status, 401);
  assert.equal(inbox.length, 0);
  assert.equal((await post(news, { time: now - 299 })).status, 200);
});

test("a changed secret is signed with both for a while", async () => {
  const { post, secret } = await scene();
  const time = Math.floor(Date.parse("2026-12-23T10:00:00Z") / 1000);
  const right = createHmac("sha256", secret).update(`evt_1.${time}.${JSON.stringify(news)}`).digest("base64");
  assert.equal((await post(news, { signature: `v1,${Buffer.alloc(32).toString("base64")} v1,${right}` })).status, 200);
});

test("an address that was changed anywhere, or made for another relay, opens nothing", async () => {
  const { address, place, key } = await scene();
  assert.equal((await open(address, [key])).fid, Fid);
  for (let at = 0; at < address.length - 1; at += 7) {
    const other = address[at] === "A" ? "B" : "A";
    assert.equal(await open(address.slice(0, at) + other + address.slice(at + 1), [key]), null, `letter ${at}`);
  }
  assert.equal(await open(await seal((await relayKey()).point, place), [key]), null);
});

test("a sealed address with something else in it opens nothing", async () => {
  const { key, place } = await scene();
  for (const wrong of [{ fid: "../x" }, { fid: 7 }, { word: "has space" }, { word: "short" }, { secret: "AAAA" }, { secret: undefined }, { until: undefined }, { until: "2100-01-01" }, { until: 1.5 }, { password: 7 }, { password: null }]) {
    assert.equal(await open(await seal(key.point, { ...place, ...wrong }), [key]), null, JSON.stringify(wrong));
  }
});

test("wrong addresses, methods and sizes are turned away before anybody is called", async () => {
  const { post, handle, address, there } = await scene();
  assert.equal((await post(news, { at: "A".repeat(300) })).status, 410);
  assert.equal((await post("x".repeat(16 * 1024 + 1))).status, 413);
  assert.equal((await handle(new Request(`https://relay.example/v1/${address}`))).status, 405);
  assert.equal((await handle(new Request("https://relay.example/"))).status, 404);
  assert.deepEqual(there.state.asked, []);
});

test("an address ends, and one that would last for years was never good", async () => {
  const { key, place, post, clock, inbox, there } = await scene();
  clock.now += 3 * Day - 1;
  assert.equal((await post(news)).status, 200);
  clock.now += 1;
  assert.equal((await post(news)).status, 410);
  assert.equal((await post({ type: "verification", challenge: "x" })).status, 410);
  assert.equal(inbox.length, 1);
  const asked = there.state.asked.length;
  assert.equal((await post(news, { at: await seal(key.point, { ...place, until: clock.now + 365 * Day }) })).status, 410);
  assert.equal(there.state.asked.length, asked);
  assert.equal((await post(news, { at: await seal(key.point, { ...place, until: clock.now + 3 * Day }) })).status, 200);
});

/** Somebody who knows only the public key seals addresses for phones that do not exist. */
async function madeUp(key, clock, password) {
  const secret = randomBytes(32);
  return { by: secret, at: await seal(key.point, { fid: `made-up-${randomBytes(12).toString("hex")}`, secret: secret.toString("base64"), word: "whatever1", urgent: true, until: clock.now + Day, password }) };
}

/** Sealing is the slow half of a flood, so all addresses are made at once. They are still posted one after the other. */
const crowd = (count, make) => Promise.all(Array.from({ length: count }, (_, i) => make(i)));

test("without the password, or with a wrong one, nobody gets to Google or into anybody's count", async () => {
  const counted = [];
  const limiters = Object.fromEntries(Object.keys(PerMinute).map((name) => [name, { limit: async () => (counted.push(name), { success: true }) }]));
  const { key, place, post, there, inbox } = await scene({ limiters });
  for (const password of [undefined, "", "wrong", Password.slice(0, -1), `${Password} `, Password.toUpperCase()]) {
    const at = await seal(key.point, { ...place, password });
    assert.equal((await post(news, { at, from: "192.0.2.1" })).status, 410, password);
    // Nor does the handshake answer, which would let them believe that they are in.
    assert.equal((await post({ type: "verification", challenge: "x" }, { at, from: "192.0.2.1" })).status, 410, password);
  }
  assert.deepEqual([...new Set(counted)], ["caller"]);
  assert.equal(inbox.length + there.state.asked.length, 0);
  assert.equal((await post(news)).status, 200);
});

test("many strangers beside one owner take nothing of what the owner has", async () => {
  {
    const { key, clock, post, there, inbox } = await scene();
    const strangers = await crowd(700, (i) => madeUp(key, clock, i % 2 ? "a-wrong-password" : undefined));
    for (const [i, one] of strangers.entries()) await post(news, { ...one, from: `192.0.2.${i % 200}` });
    assert.deepEqual(there.state.asked, []);
    assert.equal((await post(news, { from: "192.0.2.7" })).status, 200, "also from the same address as one of them");
    assert.equal(inbox.length, 1);
  }
});

test("a password can be tried only so often from one place, and the right one is not held up by that", async () => {
  const { key, clock, post, address } = await scene();
  const statuses = {};
  const guesses = await crowd(300, (i) => madeUp(key, clock, `guess-number-${i}`));
  for (const [i, one] of guesses.entries()) {
    const { status } = await post(news, { ...one, from: `2001:db8:0:7::${i.toString(16)}` });
    statuses[status] = (statuses[status] ?? 0) + 1;
  }
  assert.deepEqual(statuses, { 410: 60, 429: 240 });
  assert.equal((await post(news, { at: address, from: "2001:db8:0:7::1" })).status, 200);
});

test("a relay without a password, or with one that is easily guessed, does not start", async () => {
  const { text } = await relayKey();
  const env = { RELAY_KEYS: text, SERVICE_ACCOUNT: JSON.stringify(account) };
  for (const PASSWORD of [undefined, "", "short", "with a space in it", "a".repeat(65), "p\u00e4ssword-long-enough"]) await assert.rejects(setUp({ ...env, PASSWORD }), /PASSWORD/, PASSWORD);
  await setUp({ ...env, PASSWORD: `${Password}\n` });
});

test("garbage counts for its caller too", async () => {
  const { post } = await scene();
  const statuses = [];
  for (let i = 0; i < 61; i++) statuses.push((await post(news, { at: "A".repeat(300), from: "192.0.2.1" })).status);
  assert.deepEqual([statuses[59], statuses[60]], [410, 429]);
});

test("the owner's phones together get no more to Google than the relay gives out in a minute", async () => {
  const { key, clock, post, there } = await scene();
  for (const one of await crowd(650, () => madeUp(key, clock, Password))) await post(news, one);
  assert.equal(there.state.asked.filter((url) => url.endsWith("messages:send")).length, 600);
  // It says so, and does not pretend: the computer counts this as failed, and its phone finds out.
  assert.equal((await post(news)).status, 429);
});

test("neither garbage from the same network nor strangers from everywhere hold a computer's pushes back", async () => {
  const { key, clock, post, inbox } = await scene();
  for (let i = 0; i < 200; i++) await post("x", { at: "A".repeat(300), from: "203.0.113.7" });
  for (let i = 0; i < 200; i++) await post("x", { at: "A".repeat(300), from: "2001:db8:1:2::bad" });
  const strangers = await crowd(650, () => madeUp(key, clock));
  for (const [i, one] of strangers.entries()) await post(news, { ...one, from: `2001:db8:0:${(i % 20).toString(16)}::1` });
  assert.equal((await post(news, { from: "203.0.113.7" })).status, 200);
  assert.equal((await post(news, { from: "2001:db8:1:2:aaaa::1" })).status, 200);
  assert.equal(inbox.length, 2);
});

const sends = (there) => there.state.asked.filter((url) => url.endsWith("messages:send")).length;

test("whoever has the password and makes up phones is shut out after a few, and nobody else notices", async () => {
  const { key, clock, post, there, inbox, address } = await scene();
  const statuses = {};
  const phones = await crowd(620, () => madeUp(key, clock, Password));
  for (const [i, one] of phones.entries()) {
    const { status } = await post(news, { ...one, from: `2001:db8:5:${(i % 50).toString(16)}::1` });
    statuses[status] = (statuses[status] ?? 0) + 1;
  }
  assert.deepEqual(statuses, { 410: 11, 429: 609 });
  assert.equal(sends(there), 11);
  assert.equal((await post(news, { from: "192.0.2.1" })).status, 200);
  assert.equal(inbox.length, 1);
  // Also what would be good is not taken from there, until ten minutes are over.
  clock.now += 9 * 60_000;
  assert.equal((await post(news, { at: address, from: "2001:db8:5::1" })).status, 429);
  clock.now += 60_000;
  assert.equal((await post(news, { at: address, from: "2001:db8:5::1" })).status, 200);
});

test("names Google makes nothing of count as made up too, and trouble at Google does not", async () => {
  for (const [status, passed] of [[400, 11], [404, 11], [503, 30]]) {
    const { key, clock, post, there } = await scene();
    await post(news);
    there.state.failing = () => new Response(JSON.stringify({ error: { code: status } }), { status });
    const before = sends(there);
    for (let i = 0; i < 30; i++) await post(news, { ...(await madeUp(key, clock, Password)), from: "192.0.2.9" });
    assert.equal(sends(there) - before, passed, String(status));
  }
});

test("one caller with many real phones leaves room for the others", async () => {
  const { key, place, post, there } = await scene();
  let taken = 0;
  for (let phone = 0; phone < 12; phone++) {
    const fid = `a-real-phone-${phone}`;
    there.phone(fid);
    for (const word of ["computer1", "computer2", "computer3"]) {
      const at = await seal(key.point, { ...place, fid, word });
      for (let i = 0; i < 20; i++) if ((await post(news, { at, from: "192.0.2.9" })).status === 200) taken++;
    }
  }
  assert.equal(taken, 120);
  assert.equal((await post(news, { from: "192.0.2.1" })).status, 200);
});

test("a computer that floods its phone is told later, and neither the phone's other computers nor other phones notice", async () => {
  const { key, place, post, there, inbox, clock } = await scene();
  const other = there.phone("another-phone-entirely");
  const statuses = [];
  for (let i = 0; i < 25; i++) statuses.push((await post(news)).status);
  assert.deepEqual(statuses, [...Array(20).fill(200), ...Array(5).fill(429)]);
  assert.equal((await post(news, { at: await seal(key.point, { ...place, word: "otherword1" }) })).status, 200);
  // Nor does the same computer get more by its other address.
  assert.equal((await post(news, { at: await seal(key.point, { ...place, urgent: false }) })).status, 429);
  assert.equal((await post(news, { at: await seal(key.point, { ...place, fid: "another-phone-entirely" }) })).status, 200);
  assert.equal(other.length, 1);
  clock.now += 60_000;
  assert.equal((await post(news)).status, 200);
  assert.equal(inbox.length, 22);
});

test("all computers of a phone together have a limit too", async () => {
  const { key, place, post, inbox } = await scene();
  for (const word of ["computer1", "computer2", "computer3", "computer4"]) {
    const at = await seal(key.point, { ...place, word });
    for (let i = 0; i < 20; i++) await post(news, { at });
  }
  assert.equal(inbox.length, 60);
});

test("Cloudflare's counters decide where there are some, and never learn the phone or the caller", async () => {
  for (const no of ["caller", "computer", "phone", "all", "share"]) {
    const counted = [];
    const limiters = Object.fromEntries(["caller", "computer", "phone", "all", "share"].map((name) => [name, { limit: async ({ key }) => (counted.push(key), { success: name !== no }) }]));
    const { key, place, address, post, inbox, there } = await scene({ limiters });
    // The phone that is counted there: one without the password, or one that has it.
    const at = no === "caller" ? await seal(key.point, { ...place, password: "" }) : address;
    assert.equal((await post(news, { at, from: "192.0.2.1" })).status, 429, no);
    assert.equal(inbox.length + there.state.asked.length, 0);
    assert.ok(counted.length > 0 && counted.every((key) => !key.includes(Fid) && !key.includes("192.0.2.1")));
  }
});

test("wrangler.jsonc gives the worker the counters it asks for, with the numbers of the code", () => {
  const text = readFileSync(new URL("../wrangler.jsonc", import.meta.url), "utf8").replace(/^\s*\/\/.*$/gm, "");
  const { ratelimits } = JSON.parse(text);
  const bindings = { computer: "PER_COMPUTER", phone: "PER_PHONE", caller: "PER_CALLER", all: "ALL", share: "PER_SHARE", gone: "PER_GONE" };
  assert.deepEqual(Object.fromEntries(ratelimits.map(({ name, simple }) => [name, simple])), Object.fromEntries(Object.entries(PerMinute).map(([name, limit]) => [bindings[name], { limit, period: 60 }])));
  assert.equal(new Set(ratelimits.map((one) => one.namespace_id)).size, 6);
});

test("the sign-in at Google is kept, and made anew when it ends or is refused", async () => {
  const { post, there, clock } = await scene();
  await post(news);
  await post(news);
  assert.equal(there.state.signIns, 1);
  there.state.token = "revoked";
  assert.equal((await post(news)).status, 200);
  assert.equal(there.state.signIns, 2);
  clock.now += 3_600_000;
  await post(news);
  assert.equal(there.state.signIns, 3);
});

test("a phone that left ends it, and trouble at Google is tried again by the computer", async () => {
  const { post, there } = await scene();
  there.state.failing = () => new Response("busy", { status: 503 });
  assert.equal((await post(news)).status, 503);
  there.state.failing = () => { throw new Error("no network"); };
  assert.equal((await post(news)).status, 503);
  there.state.failing = null;
  assert.equal((await post(news)).status, 200);
  there.leave(Fid);
  assert.equal((await post(news)).status, 410);
});

test("addresses for the old key still open after a new one was put before it", async () => {
  const next = await relayKey();
  const { post, handle } = await scene({ keys: (old) => `${next.text},${old}` });
  assert.equal((await post(news)).status, 200);
  assert.deepEqual(await (await handle(new Request("https://relay.example/v1/key"))).json(), { key: toBase64Url(next.point) });
});

const ask = async (handle, path = "/v1/app") => (await handle(new Request(`https://relay.example${path}`))).json();

test("a phone is told the key and the public values of the project, and nothing else", async () => {
  const { handle, key } = await scene();
  const text = JSON.stringify(await ask(handle));
  assert.deepEqual(JSON.parse(text), {
    key: toBase64Url(key.point),
    project: "stand-in",
    sender: "123456789012",
    apps: {
      "dev.mako.vita.code": { id: "1:123456789012:android:0a1b2c3d4e5f60718293a4", key: services.client[0].api_key[0].current_key },
      "dev.mako.vita.code.debug": { id: "1:123456789012:android:1b2c3d4e5f60718293a4b5", key: services.client[1].api_key[0].current_key },
    },
  });
  // Neither a secret of the relay nor what else the owner has in the same project.
  for (const other of [key.text, Password, account.private_key.split("\n")[1], account.client_email, "someone.else", "oauth", "bucket"]) assert.ok(!text.includes(other), other);
});

test("a secret in the place of a public value is not handed out", async () => {
  const good = appFrom(services);
  const secret = account.private_key;
  const one = good.apps["dev.mako.vita.code"];
  for (const app of [
    { ...good, project: secret }, { ...good, sender: secret }, { ...good, apps: { "dev.mako.vita.code": { ...one, key: secret } } },
    { ...good, apps: { "dev.mako.vita.code": { ...one, id: secret } } }, { ...account, private_key: secret }, { ...good, apps: undefined }, null,
  ]) {
    const { handle } = await scene({ app });
    const answer = await ask(handle);
    assert.deepEqual([Object.keys(answer), answer.apps], [["key", "apps"], {}]);
  }
  const { handle } = await scene({ app: { ...good, secret, apps: { "dev.mako.vita.code": { ...one, secret } } } });
  assert.ok(!JSON.stringify(await ask(handle)).includes("PRIVATE"));
});

test("values of another project than the one that sends are not handed out, since no push would arrive", async () => {
  const { handle } = await scene({ app: { ...appFrom(services), project: "another-one" } });
  assert.deepEqual((await ask(handle)).apps, {});
});

test("a relay that got its two secrets before phones asked for values goes on, and says that it has none", async () => {
  const { handle, post, key } = await scene({ app: null });
  assert.deepEqual(await ask(handle), { key: toBase64Url(key.point), apps: {} });
  assert.deepEqual(await ask(handle, "/v1/key"), { key: toBase64Url(key.point) });
  assert.equal((await post(news)).status, 200);
});

test("whoever has the public values still wakes nobody: a phone's name and an address of its own are needed", async () => {
  const { key, clock, post, inbox } = await scene();
  assert.equal((await post(news, await madeUp(key, clock))).status, 410);
  assert.equal((await post(news, { by: randomBytes(32) })).status, 401);
  assert.equal(inbox.length, 0);
});

test("a flood of names does not fill the memory", async () => {
  let now = 0;
  const limit = memoryLimit(5, () => now);
  assert.ok(await limit("early"));
  for (let i = 0; i < 100_000; i++) await limit(`name ${i}`);
  assert.equal(await limit("one more"), false);
  assert.ok(await limit("early"), "who was counted before goes on");
  now = 60_000;
  assert.ok(await limit("one more"));
});

test("nothing is written down, whatever happens", async (t) => {
  const said = ["log", "info", "warn", "error", "debug"].map((name) => t.mock.method(console, name, () => {}));
  const { post, there } = await scene();
  await post(news);
  await post(news, { by: randomBytes(32) });
  there.state.failing = () => { throw new Error("no network"); };
  await post(news);
  assert.equal(said.reduce((sum, one) => sum + one.mock.callCount(), 0), 0);
});

test("without its secrets the worker says so and recovers", async () => {
  const asked = () => new Request("https://relay.example/v1/key");
  assert.equal((await worker.fetch(asked(), {})).status, 503);
  const key = await relayKey();
  const env = { RELAY_KEYS: key.text, SERVICE_ACCOUNT: JSON.stringify(account), PASSWORD: Password };
  assert.deepEqual(await (await worker.fetch(asked(), env)).json(), { key: toBase64Url(key.point) });

  // The same worker from here on. A request that breaks off does not give its caller a new count.
  const post = (body) => worker.fetch(new Request(`https://relay.example/v1/${"A".repeat(300)}`, { method: "POST", body, duplex: "half", headers: { "cf-connecting-ip": "192.0.2.1" } }), env);
  const address = await seal(key.point, { fid: Fid, secret: randomBytes(32).toString("base64"), word: "whatever1", urgent: true, until: Date.now() + Day, password: Password });
  const breaks = new ReadableStream({ pull: (into) => into.error(new Error("cut")) });
  for (let i = 0; i < PerMinute.caller; i++) await post("{}");
  assert.equal((await worker.fetch(new Request(`https://relay.example/v1/${address}`, { method: "POST", body: breaks, duplex: "half", headers: { "cf-connecting-ip": "192.0.2.1" } }), env)).status, 503);
  assert.equal((await post("{}")).status, 429);
});

test("the same relay answers over a real connection in Node", async () => {
  const { handle, address, secret, inbox } = await scene();
  const server = serve(handle).listen(0, "127.0.0.1");
  await once(server, "listening");
  try {
    const url = `http://127.0.0.1:${server.address().port}/v1/${address}`;
    const time = String(Date.parse("2026-12-23T10:00:00Z") / 1000);
    const send = (body) => fetch(url, { method: "POST", body, headers: { "webhook-id": "a", "webhook-timestamp": time, "webhook-signature": `v1,${createHmac("sha256", secret).update(`a.${time}.${body}`).digest("base64")}` } });
    assert.equal((await send(JSON.stringify(news))).status, 200);
    assert.equal(inbox.length, 1);
    assert.deepEqual(await (await send('{"type":"verification","challenge":"z"}')).json(), { challenge: "z" });
  } finally {
    server.close();
  }
});

test("an address the app has sealed opens here", async () => {
  const { privateKey, address, password, addressWithPassword, place } = JSON.parse(readFileSync(new URL("./address.json", import.meta.url), "utf8"));
  for (const [sealed, inside] of [[address, ""], [addressWithPassword, password]]) {
    const opened = await open(sealed, [await readKey(privateKey)]);
    assert.deepEqual({ ...opened, secret: Buffer.from(opened.secret).toString("base64") }, { ...place, password: inside });
  }
  assert.equal(fromBase64(place.secret).length, 32);
  assert.equal(address.length, addressWithPassword.length, "the length says nothing about the password");
});

test("the readme names the limits of the code, and opens the port of the container to nobody else", () => {
  const text = readFileSync(new URL("../README.md", import.meta.url), "utf8");
  for (const [name, limit] of Object.entries(PerMinute)) assert.match(text, new RegExp(`\\| \`${name}\` \\| ${limit} \\|`), name);
  const ports = [...text.matchAll(/ -p (\S+)/g)].map(([, port]) => port);
  assert.deepEqual(ports, ["127.0.0.1:8787:8787"]);
});
