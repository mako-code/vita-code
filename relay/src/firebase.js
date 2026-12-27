import { fromBase64, toBase64Url, utf8 } from "./bytes.js";

const SignInAt = "https://oauth2.googleapis.com/token";
const Scope = "https://www.googleapis.com/auth/firebase.messaging";
const TimeoutMs = 4_000;
const DaySeconds = 86_400;

/** The whole message. It says "look now" and which of the phone's own words to look under, and nothing else. */
export function messageFor({ fid, word, urgent }) {
  return {
    message: {
      fid,
      data: { look: word },
      // Never collapsible: Firebase lets only one of those through every three minutes on a busy day.
      android: { priority: urgent ? "HIGH" : "NORMAL", ttl: `${DaySeconds}s` },
    },
  };
}

/**
 * Sends as the service [account]. Answers "sent", "gone" when the phone has left, "unknown" when Google makes nothing of
 * its name, or "later".
 */
export function firebase(account, { fetch, now }) {
  let access = null;

  async function signIn() {
    const issued = Math.floor(now() / 1000);
    const part = (value) => toBase64Url(utf8(JSON.stringify(value)));
    const claims = { iss: account.client_email, scope: Scope, aud: SignInAt, iat: issued, exp: issued + 3600 };
    const text = `${part({ alg: "RS256", typ: "JWT" })}.${part(claims)}`;
    const how = { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" };
    const pem = account.private_key.replace(/-----[^-]+-----|\s/g, "");
    const key = await crypto.subtle.importKey("pkcs8", fromBase64(pem), how, false, ["sign"]);
    const signature = toBase64Url(new Uint8Array(await crypto.subtle.sign(how.name, key, utf8(text))));
    const answer = await fetch(SignInAt, {
      method: "POST",
      redirect: "manual",
      signal: AbortSignal.timeout(TimeoutMs),
      body: new URLSearchParams({ grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer", assertion: `${text}.${signature}` }),
    });
    if (!answer.ok) throw new Error("sign-in refused");
    const { access_token: token, expires_in: seconds } = await answer.json();
    if (typeof token !== "string") throw new Error("no token");
    return { token, until: now() + (Number(seconds) || 3600) * 1000 - 5 * 60_000 };
  }

  async function post(message) {
    if (access === null || access.until <= now()) access = await signIn();
    return fetch(`https://fcm.googleapis.com/v1/projects/${encodeURIComponent(account.project_id)}/messages:send`, {
      method: "POST",
      redirect: "manual",
      signal: AbortSignal.timeout(TimeoutMs),
      headers: { authorization: `Bearer ${access.token}`, "content-type": "application/json" },
      body: JSON.stringify(message),
    });
  }

  return async function send(place) {
    try {
      let answer = await post(messageFor(place));
      if (answer.status === 401) {
        access = null;
        answer = await post(messageFor(place));
      }
      if (answer.ok) return "sent";
      const { error } = await answer.json();
      const gone = error?.details?.some((detail) => detail.errorCode === "UNREGISTERED" || detail.errorCode === "SENDER_ID_MISMATCH");
      return gone ? "gone" : answer.status === 400 || answer.status === 404 ? "unknown" : "later";
    } catch {
      return "later";
    }
  };
}
