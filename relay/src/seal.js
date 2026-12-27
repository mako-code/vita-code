import { fromBase64, joined, toBase64Url, utf8 } from "./bytes.js";

// One byte of version, the sender's one-time public key, then AES-GCM text with its tag.
const Version = 1;
const PointBytes = 65;
const Info = utf8("vita-push-v1");
const Curve = { name: "ECDH", namedCurve: "P-256" };

/** The relay's own key, from the base64 of its PKCS #8 form. */
export async function readKey(text) {
  const key = await crypto.subtle.importKey("pkcs8", fromBase64(text.trim()), Curve, true, ["deriveBits"]);
  const { x, y } = await crypto.subtle.exportKey("jwk", key);
  return { key, point: joined([4], fromBase64(x), fromBase64(y)) };
}

async function cipherOf(privateKey, publicPoint, sender, relay, usage) {
  const other = await crypto.subtle.importKey("raw", publicPoint, Curve, false, []);
  const shared = await crypto.subtle.deriveBits({ name: "ECDH", public: other }, privateKey, 256);
  const material = await crypto.subtle.importKey("raw", shared, "HKDF", false, ["deriveBits"]);
  const bits = new Uint8Array(
    await crypto.subtle.deriveBits({ name: "HKDF", hash: "SHA-256", salt: joined(sender, relay), info: Info }, material, 44 * 8),
  );
  return {
    key: await crypto.subtle.importKey("raw", bits.slice(0, 32), "AES-GCM", false, [usage]),
    // Every address has a key of its own, so a nonce made with it is used once.
    with: { name: "AES-GCM", iv: bits.slice(32), additionalData: Uint8Array.of(Version) },
  };
}

/** What the phone does. The relay only needs it to test itself. */
export async function seal(relayPoint, place) {
  const pair = await crypto.subtle.generateKey(Curve, true, ["deriveBits"]);
  const sender = new Uint8Array(await crypto.subtle.exportKey("raw", pair.publicKey));
  const cipher = await cipherOf(pair.privateKey, relayPoint, sender, relayPoint, "encrypt");
  const text = await crypto.subtle.encrypt(cipher.with, cipher.key, utf8(JSON.stringify(place)));
  return toBase64Url(joined([Version], sender, new Uint8Array(text)));
}

/**
 * The phone an address was made for, or null when none of our keys opens it.
 * `fid` names the phone at Firebase, `secret` signs, `word` is the phone's own name for the computer, and `until` is
 * when the address ends, in milliseconds. `password` is the one of this relay as the phone knows it, or nothing.
 */
export async function open(address, keys) {
  let bytes;
  try {
    bytes = fromBase64(address);
  } catch {
    return null;
  }
  if (bytes[0] !== Version || bytes.length <= 1 + PointBytes + 16) return null;
  const sender = bytes.slice(1, 1 + PointBytes);
  for (const { key, point } of keys) {
    try {
      const cipher = await cipherOf(key, sender, sender, point, "decrypt");
      const text = await crypto.subtle.decrypt(cipher.with, cipher.key, bytes.slice(1 + PointBytes));
      return placeIn(JSON.parse(new TextDecoder().decode(text)));
    } catch {
      // Made for another key, or for none.
    }
  }
  return null;
}

function placeIn(value) {
  const { fid, secret, word, urgent, until, password = "" } = value;
  if (typeof fid !== "string" || !/^[\w:-]{10,512}$/.test(fid)) return null;
  if (typeof word !== "string" || !/^[\w-]{8,32}$/.test(word)) return null;
  if (typeof secret !== "string" || typeof password !== "string" || !Number.isSafeInteger(until)) return null;
  const bytes = fromBase64(secret);
  return bytes.length >= 24 && bytes.length <= 64 ? { fid, secret: bytes, word, urgent: urgent === true, until, password } : null;
}
