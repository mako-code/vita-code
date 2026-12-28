// The part of publish.sh that touches what is handed over. All of it goes from here to wrangler's standard input:
// never into an argument, a file or the terminal.
import { spawnSync } from "node:child_process";
import { randomBytes } from "node:crypto";
import { existsSync, mkdtempSync, openSync, readFileSync, readSync, realpathSync, rmSync, writeSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join, sep } from "node:path";
import { appFrom, Package } from "../src/app.js";
import { goodPassword } from "../src/password.js";

const wrangler = (process.env.WRANGLER ?? "npx --yes wrangler@4.172.1").split(" ");

function stop(why) {
  console.error(why);
  process.exit(1);
}

function run(args, { input, show = false, env = {} } = {}) {
  const [program, ...first] = wrangler;
  const done = spawnSync(program, [...first, ...args], {
    cwd: join(import.meta.dirname, ".."),
    input,
    encoding: "utf8",
    env: { ...process.env, WRANGLER_SEND_METRICS: "false", ...env },
    stdio: [input === undefined ? "inherit" : "pipe", show ? "inherit" : "pipe", show ? "inherit" : "pipe"],
  });
  return { ok: done.status === 0, text: done.stdout ?? "" };
}

/** The folder git keeps, or this one where there is no git. */
function repository() {
  const here = realpathSync(join(import.meta.dirname, ".."));
  for (let folder = here; ; folder = dirname(folder)) {
    if (existsSync(join(folder, ".git"))) return folder;
    if (folder === dirname(folder)) return here;
  }
}

/** What was handed over, told apart by what is in it: the relay's two files may come in any order. */
function handedOver(from) {
  let file;
  try {
    file = JSON.parse(readFileSync(from === "-" ? 0 : from, "utf8"));
  } catch {
    stop(`${from === "-" ? "The input" : from} could not be read. It has to be a JSON file Google hands out.`);
  }
  if (file?.project_info !== undefined) {
    const app = appFrom(file);
    if (app?.apps[Package] === undefined) stop(`This google-services.json has no Android app ${Package} in it. Add that app to the Firebase project and download the file again.`);
    return { APP: JSON.stringify(app) };
  }
  const { type, project_id, client_email, private_key } = file ?? {};
  if (type !== "service_account" || !project_id || !client_email || !private_key?.includes?.("PRIVATE KEY")) stop(`${from === "-" ? "The input" : from} is neither a service account key nor a google-services.json.`);
  if (from !== "-" && realpathSync(from).startsWith(repository() + sep)) {
    stop("The key file lies inside the repository, where it could be committed. Move it out and run this again. If it was ever committed, delete the key at Google and make a new one.");
  }
  // The rest of the file is of no use to the relay.
  return { SERVICE_ACCOUNT: JSON.stringify({ project_id, client_email, private_key }) };
}

async function newKey() {
  const pair = await crypto.subtle.generateKey({ name: "ECDH", namedCurve: "P-256" }, true, ["deriveBits"]);
  return Buffer.from(await crypto.subtle.exportKey("pkcs8", pair.privateKey)).toString("base64");
}

// Where there is no terminal to ask at. No program that is started from here gets to see it.
const givenPassword = process.env.RELAY_PASSWORD;
delete process.env.RELAY_PASSWORD;

/** Asks for the password, which does not show while it is typed. Without an answer it makes one, and only that is shown. */
function askPassword() {
  let text = givenPassword;
  if (text === undefined) {
    let terminal;
    try {
      terminal = openSync("/dev/tty", "r+");
    } catch {
      stop("There is no terminal to ask for the relay's password. Put it into the variable RELAY_PASSWORD.");
    }
    writeSync(terminal, "Choose a password for the relay, 12 to 64 letters, digits or signs. Leave it empty to have one made: ");
    const show = (on) => spawnSync("stty", [on ? "echo" : "-echo"], { stdio: [terminal, "ignore", "ignore"] });
    if (show(false).status !== 0) stop("Cannot hide the password on this terminal.");
    try {
      const line = Buffer.alloc(1024);
      text = line.toString("utf8", 0, readSync(terminal, line, 0, line.length, null)).trim();
    } finally {
      show(true);
      writeSync(terminal, "\n");
    }
    // Generated credentials belong only on the terminal that requested them.
    if (text === "") return { password: randomBytes(18).toString("base64url"), terminal };
  }
  if (!goodPassword(text)) stop("That is no password for a relay: it needs 12 to 64 letters, digits or signs, and no space. Run this again.");
  return { password: text };
}

/** Publishes the code and answers with the address it got. */
function deploy() {
  const folder = mkdtempSync(join(tmpdir(), "relay-"));
  const output = join(folder, "output.ndjson");
  try {
    if (!run(["deploy"], { show: true, env: { WRANGLER_OUTPUT_FILE_PATH: output } }).ok) stop("Cloudflare did not take the relay. The reason stands above.");
    const targets = readFileSync(output, "utf8").trim().split("\n").map((line) => JSON.parse(line)).findLast((entry) => entry.type === "deploy")?.targets;
    return targets?.find((target) => target.startsWith("https://")) ?? stop("The relay is published, but Cloudflare named no address for it.");
  } finally {
    rmSync(folder, { recursive: true });
  }
}

/** Waits until the relay hands out what the app needs, of [project] if that was handed over now. */
async function answers(address, project) {
  // A new secret and a new address take a moment to arrive everywhere.
  for (let tries = 0; tries < Tries; tries++) {
    const answer = await fetch(`${address}/v1/app`).catch(() => null);
    const said = answer?.ok ? await answer.json() : {};
    if (said.apps?.[Package] && said.project === (project ?? said.project)) return;
    await new Promise((done) => setTimeout(done, 2_000));
  }
  stop("The relay is published but does not hand out the values of the app yet. Run this again without a file in a few minutes. If that says the same, the two files are from different Firebase projects: run it with both files of one.");
}

const Tries = Number(process.env.RELAY_TRIES ?? 30);
const files = process.argv.slice(2).filter((one) => !one.startsWith("--"));
const options = process.argv.slice(2).filter((one) => one.startsWith("--"));
const strange = options.find((one) => one !== "--password");
if (strange) stop(`${strange} is nothing this script knows. There is --password, which asks for a new one.`);
const secrets = Object.assign({}, ...files.map(handedOver));
if (secrets.APP && secrets.SERVICE_ACCOUNT && JSON.parse(secrets.APP).project !== JSON.parse(secrets.SERVICE_ACCOUNT).project_id) stop("The two files are from different Firebase projects.");
if (!run(["whoami", "--json"]).ok) stop(`Sign in to Cloudflare first: ${wrangler.join(" ")} login`);
const list = () => {
  const { ok, text } = run(["secret", "list", "--format", "json"]);
  return ok ? new Set(JSON.parse(text).map((secret) => secret.name)) : null;
};
// A relay that is up is asked before, so that it is not without a password while somebody types. A new one has no list yet.
const before = list();
let chosen = options.includes("--password") || (before !== null && !before.has("PASSWORD")) ? askPassword() : null;
const address = deploy();
const there = list();
if (there === null) stop("Cloudflare did not say which secrets there are, so none was changed.");
const missing = Object.entries({ SERVICE_ACCOUNT: "the key file of the service account", APP: "google-services.json" }).filter(([name]) => !there.has(name) && !secrets[name]);
if (missing.length > 0) stop(`The relay is published but not ready: ${missing.map(([, file]) => file).join(" and ")} is missing. Run this again with every file it lacks.`);
if (!there.has("PASSWORD")) chosen ??= askPassword();
if (chosen) secrets.PASSWORD = chosen.password;
// Every phone's address hangs on this key, so one that is there stays.
if (!there.has("RELAY_KEYS")) secrets.RELAY_KEYS = await newKey();
if (Object.keys(secrets).length > 0 && !run(["secret", "bulk"], { input: JSON.stringify(secrets) }).ok) stop("Cloudflare did not take the secrets.");
await answers(address, secrets.APP && JSON.parse(secrets.APP).project);

console.log(`\nThe relay is up. Enter this address and its password in the app, under Settings > Notifications > Relay:\n\n${address}`);
if (chosen?.terminal !== undefined) writeSync(chosen.terminal, `\nThe password, which is shown only now:\n\n${chosen.password}\n`);
