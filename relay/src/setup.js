import { checked } from "./app.js";
import { firebase } from "./firebase.js";
import { memoryLimit, shutOut } from "./limit.js";
import { goodPassword, lock } from "./password.js";
import { relay } from "./relay.js";
import { readKey } from "./seal.js";

/**
 * Messages a minute. `computer` is one computer of one phone, `phone` all of them together, `all` whatever goes to Google
 * for those with the password, and `caller` every request
 * without the password from one address of the internet. For those that are let in, `share` is what one address may have
 * of `all`, and `gone` how many of its messages may be for phones Google does not know before it is shut out. Whoever runs a relay may change them, here and in
 * wrangler.jsonc, which has the same numbers.
 */
export const PerMinute = { computer: 20, phone: 60, all: 600, caller: 30, share: 120, gone: 10 };

/** So long nobody at that address is listened to. T3 Code tries for eight minutes. */
const ShutMs = 10 * 60_000;


/**
 * Puts the relay together from its secrets, and from APP, the public values phones ask for. `limiters` are
 * Cloudflare's counters by the names above. For one that is missing the relay counts in memory.
 */
export async function setUp({ RELAY_KEYS, SERVICE_ACCOUNT, PASSWORD, APP }, { limiters = {}, caller = () => null, fetch = globalThis.fetch, now = Date.now, perMinute = PerMinute } = {}) {
  if (!RELAY_KEYS || !SERVICE_ACCOUNT) throw new Error("RELAY_KEYS and SERVICE_ACCOUNT have to be set");
  if (!goodPassword(PASSWORD?.trim())) throw new Error("PASSWORD has to be 12 to 64 letters, digits or signs without a space");
  const limits = Object.fromEntries(
    Object.entries(perMinute).map(([name, most]) => {
      const limiter = limiters[name];
      return [name, limiter ? async (key) => (await limiter.limit({ key })).success : memoryLimit(most, now)];
    }),
  );
  const account = JSON.parse(SERVICE_ACCOUNT);
  const app = checked(JSON.parse(APP || "null"));
  return relay({
    // The newest first. An old one stays until every phone has made its address anew.
    keys: await Promise.all(RELAY_KEYS.split(",").map(readKey)),
    // Phones of another project than the one messages are sent in would never get any.
    app: app?.project === account.project_id ? app : null,
    send: firebase(account, { fetch: (...asked) => fetch(...asked), now }),
    limits,
    opens: await lock(PASSWORD.trim()),
    shut: shutOut(ShutMs, now),
    caller,
    now,
  });
}
