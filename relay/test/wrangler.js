// Plays wrangler for publish.test.js. It keeps what Cloudflare would keep in the file WRANGLER_STATE names.
import { appendFileSync, readFileSync, writeFileSync } from "node:fs";

const file = process.env.WRANGLER_STATE;
const state = JSON.parse(readFileSync(file, "utf8"));
const command = process.argv.slice(2).join(" ");
state.commands.push(command);
state.seen = Object.keys(process.env);
if (command === "whoami --json" && !state.signedIn) process.exitCode = 1;
if (command.startsWith("deploy")) appendFileSync(process.env.WRANGLER_OUTPUT_FILE_PATH, `${JSON.stringify({ type: "deploy", targets: [state.address] })}\n`);
if (command === "secret list --format json") console.log(JSON.stringify(Object.keys(state.secrets).map((name) => ({ name, type: "secret_text" }))));
if (command === "secret bulk") Object.assign(state.secrets, JSON.parse(readFileSync(0, "utf8")));
writeFileSync(file, JSON.stringify(state));
