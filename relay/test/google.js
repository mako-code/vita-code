// Plays the two addresses of Google the relay calls, as strictly as the real ones where it matters here.
import { fromBase64 } from "../src/bytes.js";

const pair = await crypto.subtle.generateKey(
  { name: "RSASSA-PKCS1-v1_5", modulusLength: 2048, publicExponent: Uint8Array.of(1, 0, 1), hash: "SHA-256" },
  true,
  ["sign", "verify"],
);
const pkcs8 = Buffer.from(await crypto.subtle.exportKey("pkcs8", pair.privateKey)).toString("base64");

export const account = {
  project_id: "stand-in",
  client_email: "push-relay@stand-in.example",
  private_key: `-----BEGIN PRIVATE KEY-----\n${pkcs8.match(/.{1,64}/g).join("\n")}\n-----END PRIVATE KEY-----\n`,
};

/** The file Google hands out for the apps of that project. One of them is none of ours. */
const client = (name, id, key) => ({ client_info: { mobilesdk_app_id: `1:123456789012:android:${id}`, android_client_info: { package_name: name } }, oauth_client: [{ client_id: "oauth" }], api_key: [{ current_key: `AIza${key.repeat(35)}` }] });
export const services = {
  project_info: { project_number: "123456789012", project_id: "stand-in", storage_bucket: "bucket" },
  client: [client("dev.mako.vita.code", "0a1b2c3d4e5f60718293a4", "a"), client("dev.mako.vita.code.debug", "1b2c3d4e5f60718293a4b5", "b"), client("someone.else", "2c3d4e5f60718293a4b5c6", "c")],
};

export function google() {
  const phones = new Map();
  const state = { signIns: 0, asked: [], failing: null, token: "" };
  const json = (status, body) => new Response(JSON.stringify(body), { status });
  const error = (status, errorCode) =>
    json(status, { error: { code: status, details: [{ "@type": "type.googleapis.com/google.firebase.fcm.v1.FcmError", errorCode }] } });

  async function fetch(url, options) {
    state.asked.push(url);
    if (state.failing) return state.failing();
    if (url === "https://oauth2.googleapis.com/token") {
      const [head, claims, signature] = new URLSearchParams(options.body).get("assertion").split(".");
      const good = await crypto.subtle.verify("RSASSA-PKCS1-v1_5", pair.publicKey, fromBase64(signature), new TextEncoder().encode(`${head}.${claims}`));
      const { iss, scope, aud, iat, exp } = JSON.parse(Buffer.from(claims, "base64url"));
      if (!good || iss !== account.client_email || aud !== url || exp - iat > 3600) return json(400, { error: "invalid_grant" });
      if (scope !== "https://www.googleapis.com/auth/firebase.messaging") return json(400, { error: "invalid_scope" });
      state.token = `token-${++state.signIns}`;
      return json(200, { access_token: state.token, expires_in: 3599 });
    }
    if (url !== "https://fcm.googleapis.com/v1/projects/stand-in/messages:send") throw new Error(`Nobody may call ${url}`);
    if (options.headers.authorization !== `Bearer ${state.token}`) return error(401, "UNAUTHENTICATED");
    const { message } = JSON.parse(options.body);
    const inbox = phones.get(message.fid);
    if (!inbox) return error(404, "UNREGISTERED");
    inbox.push(message);
    return json(200, { name: "projects/stand-in/messages/1" });
  }

  return {
    ...state,
    state,
    fetch,
    phone(fid) {
      const inbox = [];
      phones.set(fid, inbox);
      return inbox;
    },
    leave: (fid) => phones.delete(fid),
  };
}
