import { toBase64Url, utf8 } from "./bytes.js";
import { open } from "./seal.js";
import { signed } from "./signature.js";

const Address = /^\/v1\/([\w-]{100,900})$/;
const MostBytes = 16 * 1024;

/** The phone seals for three days. More than a week is a wrong clock, and such an address would outlive its purpose. */
const LongestMs = 7 * 86_400_000;

const say = (status, body) =>
  new Response(body === undefined ? null : JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json", "cache-control": "no-store" },
  });

async function read(request) {
  const chunks = [];
  let size = 0;
  for await (const chunk of request.body ?? []) {
    size += chunk.length;
    if (size > MostBytes) return null;
    chunks.push(chunk);
  }
  return new TextDecoder().decode(await new Blob(chunks).arrayBuffer());
}

/**
 * Turns a signed webhook of T3 Code into an empty message for the one phone its address was sealed for.
 * `keys` open addresses, `send` hands the message on, `limits` count by the minute, and `caller` says who asks, or
 * nothing where that is not known. `app` is what a phone needs of the Firebase project, or null. `opens` knows the
 * password. `shut` keeps who has sent too much for phones that do not exist.
 */
export function relay({ keys, app, opens, shut, send, limits, caller, now }) {
  const key = toBase64Url(keys[0].point);
  return async function handle(request) {
    const path = new URL(request.url).pathname;
    // Public, like every key an address is sealed to. Neither answer costs more than turning the question away.
    if (path === "/v1/key" && request.method === "GET") return say(200, { key });
    if (path === "/v1/app" && request.method === "GET") return say(200, { key, ...(app ?? { apps: {} }) });
    const address = Address.exec(path)?.[1];
    if (address === undefined) return say(404);
    if (request.method !== "POST") return say(405);
    const place = await open(address, keys);
    const asks = caller(request);
    const who = asks ? await hidden(network(asks)) : null;
    if (place === null || !(await opens(place.password))) {
      // Only strangers are counted here by where they ask from. Somebody in the same network as a computer can't
      // hold that up, and a password can't be guessed any faster than this.
      if (who && !(await limits.caller(who))) return say(429);
      return say(410);
    }
    // 410 tells T3 Code not to try again.
    if (place.until <= now() || place.until > now() + LongestMs) return say(410);
    const body = await read(request);
    if (body === null) return say(413);
    if (!(await signed(request.headers, body, place.secret, now()))) return say(401);

    const challenge = challengeIn(body);
    if (challenge !== undefined) return say(200, { challenge });

    // The password lets nobody use up what all phones share by making up phones.
    if (who && shut.has(who)) return say(429);
    // T3 Code tries again after 30 seconds, so what is held back here is late and not lost. A computer reaches its own
    // limit long before that of the phone, so it can't use up what the others need.
    if (!(await limits.computer(await hidden(`${place.fid} ${place.word}`)))) return say(429);
    if (!(await limits.phone(await hidden(place.fid)))) return say(429);
    if (who && !(await limits.share(who))) return say(429);
    // Last, so that only what would go to Google counts here. Nobody without the password gets here.
    if (!(await limits.all("all"))) return say(429);
    const outcome = await send(place);
    if (who && (outcome === "gone" || outcome === "unknown") && !(await limits.gone(who))) shut.add(who);
    return say(outcome === "sent" ? 200 : outcome === "gone" ? 410 : 503, outcome === "sent" ? {} : undefined);
  };
}

/** The counters are run by somebody else and never get a real name. */
const hidden = async (name) => toBase64Url(new Uint8Array(await crypto.subtle.digest("SHA-256", utf8(name))));

/** Whoever has one IPv6 address has a /64 of them, and often a whole /48. */
function network(address) {
  if (!address.includes(":") || address.includes(".")) return address;
  const [front, back] = address.toLowerCase().split("::");
  const left = front ? front.split(":") : [];
  const right = back ? back.split(":") : [];
  const all = back === undefined ? left : [...left, ...Array(Math.max(0, 8 - left.length - right.length)).fill("0"), ...right];
  return all.slice(0, 3).map((part) => part.replace(/^0+(?=.)/, "")).join(":");
}

/** T3 Code first asks whether somebody is there who wants its webhooks. Of all other bodies nothing is read. */
function challengeIn(body) {
  if (!body.startsWith('{"type":"verification"')) return undefined;
  try {
    const { challenge } = JSON.parse(body);
    return typeof challenge === "string" && challenge.length <= 200 ? challenge : undefined;
  } catch {
    return undefined;
  }
}
