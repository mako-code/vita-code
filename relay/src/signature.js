import { fromBase64, utf8 } from "./bytes.js";

const ToleranceSeconds = 5 * 60;

/** Standard Webhooks: any `v1` signature over id, time and body, not older or newer than five minutes. */
export async function signed(headers, body, secret, now) {
  const id = headers.get("webhook-id");
  const time = headers.get("webhook-timestamp");
  if (!id || !/^\d{1,12}$/.test(time ?? "") || Math.abs(now / 1000 - Number(time)) > ToleranceSeconds) return false;
  const key = await crypto.subtle.importKey("raw", secret, { name: "HMAC", hash: "SHA-256" }, false, ["verify"]);
  const text = utf8(`${id}.${time}.${body}`);
  // A server that changes its secret signs with two. More is nobody's need.
  for (const part of (headers.get("webhook-signature") ?? "").split(" ").slice(0, 4)) {
    if (!part.startsWith("v1,")) continue;
    try {
      if (await crypto.subtle.verify("HMAC", key, fromBase64(part.slice(3)), text)) return true;
    } catch {
      // Not base64.
    }
  }
  return false;
}
