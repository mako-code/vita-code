import assert from "node:assert/strict";
import { execFileSync, spawn, spawnSync } from "node:child_process";
import { once } from "node:events";
import { cpSync, mkdirSync, mkdtempSync, readFileSync, rmSync, symlinkSync, writeFileSync } from "node:fs";
import { availableParallelism, tmpdir } from "node:os";
import { join } from "node:path";
import { after, describe, test } from "node:test";
import { serve } from "../src/node.js";
import { setUp } from "../src/setup.js";
import { appFrom } from "../src/app.js";
import { makeTestKey } from "./fixture.js";
import { account, services } from "./google.js";

const root = new URL("..", import.meta.url).pathname;
const scratch = mkdtempSync(join(tmpdir(), "vita-publish-"));
after(() => rmSync(scratch, { recursive: true, force: true }));

/** Cloudflare with nothing in it yet, whose worker answers with whatever secrets it has been given by then. */
async function cloudflare(t, { signedIn = true, from = root } = {}) {
  const file = join(mkdtempSync(join(scratch, "state-")), "state.json");
  const state = () => JSON.parse(readFileSync(file, "utf8"));
  const server = serve(async (request) => (await setUp(state().secrets))(request)).listen(0, "127.0.0.1");
  await once(server, "listening");
  t.after(() => server.close());
  writeFileSync(file, JSON.stringify({ signedIn, address: "https://relay.example", secrets: {}, commands: [], seen: [] }));
  // The address has to be https, so the script's own fetch is led to the server here. Its pause of two seconds between
  // tries is for Cloudflare, and nothing here needs it.
  const lead = `data:text/javascript,${encodeURIComponent(`const real = fetch; globalThis.fetch = (url) => real(url.replace("https://relay.example", "http://127.0.0.1:${server.address().port}")); const later = setTimeout; globalThis.setTimeout = (done, ms, ...more) => later(done, ms === 2_000 ? 0 : ms, ...more);`)}`;
  async function publish(files, input, password = "a-password-of-ours") {
    const child = spawn(process.execPath, ["--import", lead, "tools/publish.js", ...[files ?? []].flat()], {
      cwd: from,
      env: { ...process.env, WRANGLER: `${process.execPath} ${root}test/wrangler.js`, WRANGLER_STATE: file, RELAY_TRIES: "1", ...(password === undefined ? {} : { RELAY_PASSWORD: password }) },
    });
    let said = "";
    child.stdout.on("data", (text) => (said += text));
    child.stderr.on("data", (text) => (said += text));
    child.stdin.end(input);
    const [code] = await once(child, "close");
    return { code, said };
  }
  const given = (secrets) => writeFileSync(file, JSON.stringify({ ...state(), secrets }));
  return { publish, state, given };
}

const keyFile = JSON.stringify({ type: "service_account", ...account, private_key_id: "123", client_id: "456" });

/** Puts [text] into a file outside of every repository. */
function file(text, name = "file.json") {
  const at = join(mkdtempSync(join(scratch, "file-")), name);
  writeFileSync(at, typeof text === "string" ? text : JSON.stringify(text));
  return at;
}
const servicesFile = file(services, "google-services.json");

/** A copy of the relay in a repository of its own, so that no key ever lies in the real one. */
function repository() {
  const top = join(mkdtempSync(join(scratch, "repository-")), "app");
  mkdirSync(top);
  execFileSync("git", ["init", "-q"], { cwd: top });
  for (const part of ["src", "tools", "test", "package.json", ".gitignore"]) cpSync(join(root, part), join(top, "relay", part), { recursive: true });
  return top;
}

// Every test has a Cloudflare, a server and folders of its own, and mostly waits for the programs it starts.
describe("publish.js", { concurrency: availableParallelism() }, () => {
  test("it prints the address and no secret, and a second run keeps all it was given", async (t) => {
    const { publish, state } = await cloudflare(t);
    const first = await publish(["-", servicesFile], keyFile);
    assert.equal(first.code, 0, first.said);
    assert.match(first.said, /under Settings > Notifications > Relay:\n\nhttps:\/\/relay\.example\n$/);
    const kept = state().secrets;
    assert.deepEqual(JSON.parse(kept.SERVICE_ACCOUNT), account);
    assert.deepEqual(JSON.parse(kept.APP), appFrom(services));
    for (const secret of [kept.RELAY_KEYS, account.private_key, account.private_key.split("\n")[1]]) {
      assert.ok(!first.said.includes(secret));
      assert.ok(!state().commands.join().includes(secret));
    }
    assert.equal(kept.PASSWORD, "a-password-of-ours");
    assert.ok(!first.said.includes(kept.PASSWORD) && !state().commands.join().includes(kept.PASSWORD));
    assert.ok(!state().seen.includes("RELAY_PASSWORD"), "no other program gets to see it");
    const second = await publish();
    assert.equal(second.code, 0, second.said);
    assert.deepEqual(state().secrets, kept);
  });

  test("unattended setup requires a valid password and never logs it", async (t) => {
    const { publish, state } = await cloudflare(t);
    const files = ["-", servicesFile];
    for (const bad of ["", "short", "with a space in it"]) {
      const { code, said } = await publish(files, keyFile, bad);
      assert.equal(code, 1);
      assert.ok(/12 to 64/.test(said) && (!bad || !said.includes(bad)));
      assert.deepEqual(state().secrets, {});
    }
    const made = "example-test-password";
    const { code, said } = await publish(files, keyFile, made);
    assert.equal(code, 0);
    assert.ok(!said.includes(made));
    assert.ok(!(await publish([], undefined, "")).said.includes(made));
    assert.equal(state().secrets.PASSWORD, made, "a later run keeps it");
    assert.equal((await publish(["--password"], undefined, "another-password")).code, 0);
    assert.equal(state().secrets.PASSWORD, "another-password");
  });

  test("an option nobody knows stops it before anything changes", async (t) => {
    const { publish, state } = await cloudflare(t);
    for (const wrong of ["--old-phones", "--passwort"]) assert.equal((await publish([wrong])).code, 1, wrong);
    assert.deepEqual(state().commands, []);
  });

  test("a relay from before gets the values of the app and a password, and keeps its key and its account", async (t) => {
    const { publish, state, given } = await cloudflare(t);
    const before = { RELAY_KEYS: await makeTestKey(), SERVICE_ACCOUNT: JSON.stringify(account) };
    given(before);
    const without = await publish();
    assert.equal(without.code, 1);
    assert.match(without.said, /not ready: google-services\.json is missing/);
    assert.deepEqual(state().secrets, before);
    const { code, said } = await publish(servicesFile);
    assert.equal(code, 0, said);
    assert.deepEqual(state().secrets, { ...before, APP: JSON.stringify(appFrom(services)), PASSWORD: "a-password-of-ours" });
    given(before);
    assert.equal((await publish(servicesFile, undefined, "short")).code, 1);
    assert.ok(!state().commands.at(-1).startsWith("deploy"), "and is asked for the password before anything changes");
  });

  test("without a sign-in or with a wrong file nothing is published", async (t) => {
    const out = await cloudflare(t, { signedIn: false });
    assert.equal((await out.publish(["-", servicesFile], keyFile)).code, 1);
    assert.deepEqual(out.state().commands, ["whoami --json"]);
    const { publish, state } = await cloudflare(t);
    const others = { ...services, client: services.client.slice(1) };
    for (const wrong of ["{}", "null", "not json", JSON.stringify({ ...account, type: "authorized_user" }), JSON.stringify(others)]) assert.equal((await publish("-", wrong)).code, 1, wrong);
    const strangers = await publish(["-", file({ ...services, project_info: { ...services.project_info, project_id: "another-one" } })], keyFile);
    assert.match(strangers.said, /different Firebase projects/);
    assert.deepEqual(state().commands, []);
  });

  test("the first time it asks for both files, and says so when they do not belong together", async (t) => {
    const { publish, state } = await cloudflare(t);
    const { code, said } = await publish();
    assert.equal(code, 1);
    assert.match(said, /key file of the service account and google-services\.json is missing/);
    assert.equal((await publish("-", keyFile)).code, 1);
    assert.deepEqual(state().secrets, {});
    assert.equal((await publish(["-", servicesFile], keyFile)).code, 0);
    const one = await publish(file({ ...services, project_info: { ...services.project_info, project_id: "another-one" } }));
    assert.equal(one.code, 1);
    assert.match(one.said, /different Firebase projects/);
  });

  test("a key file inside the repository is refused wherever it lies, and one beside it is taken", async (t) => {
    const top = repository();
    const { publish, state } = await cloudflare(t, { from: join(top, "relay") });
    const outside = join(top, "..", "key.json");
    const link = join(top, "..", "link.json");
    writeFileSync(outside, keyFile);
    writeFileSync(join(top, "relay", "stand-in-0a1b2c.json"), keyFile);
    writeFileSync(join(top, "stand-in-0a1b2c.json"), keyFile);
    symlinkSync(join(top, "stand-in-0a1b2c.json"), link);
    for (const inside of ["stand-in-0a1b2c.json", "../stand-in-0a1b2c.json", join(top, "stand-in-0a1b2c.json"), link]) {
      const { code, said } = await publish([inside, servicesFile]);
      assert.equal(code, 1, inside);
      assert.match(said, /inside the repository/);
    }
    assert.deepEqual(state().commands, []);
    const { code, said } = await publish([outside, servicesFile]);
    assert.equal(code, 0, said);
  });

  test("git leaves a key alone under the name Google gives it, and keeps the files of the relay", () => {
    const top = repository();
    const ignored = (file) => spawnSync("git", ["check-ignore", "-q", file], { cwd: join(top, "relay") }).status === 0;
    for (const key of ["vita-push-0a1b2c3d4e5f.json", "service-account.json", "google-services.json", "src/vita-push-0a1b2c3d4e5f.json", "secrets/key.json"]) assert.ok(ignored(key), key);
    for (const ours of ["package.json", "test/address.json", "wrangler.jsonc", "src/seal.js"]) assert.ok(!ignored(ours), ours);
  });
});
