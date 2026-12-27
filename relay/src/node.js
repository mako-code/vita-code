import { readFileSync } from "node:fs";
import { createServer } from "node:http";
import { Readable } from "node:stream";
import { appFrom } from "./app.js";
import { setUp } from "./setup.js";

/** The same relay without Cloudflare, behind a proxy that brings the certificate. */
export function serve(handle) {
  return createServer(async (asked, answer) => {
    try {
      const body = asked.method === "GET" || asked.method === "HEAD" ? undefined : Readable.toWeb(asked);
      const request = new Request(`http://relay${asked.url}`, { method: asked.method, headers: asked.headers, body, duplex: "half" });
      const response = await handle(request);
      answer.writeHead(response.status, Object.fromEntries(response.headers)).end(await response.text());
    } catch {
      answer.writeHead(503).end();
    }
  });
}

/** A secret as a file, as containers get them, or as a plain variable. */
const secret = (name) => (process.env[`${name}_FILE`] ? readFileSync(process.env[`${name}_FILE`], "utf8") : process.env[name]);

if (import.meta.main) {
  // Only a header the proxy writes itself is worth anything, so it has to be named.
  const header = process.env.CALLER_HEADER;
  const caller = (request) => (header ? request.headers.get(header) : null);
  if (!header) console.error("CALLER_HEADER is not set, so nobody who tries passwords or makes up phones can be told apart and shut out.");
  const services = secret("GOOGLE_SERVICES");
  const app = services ? appFrom(JSON.parse(services)) : null;
  if (app === null) console.error("GOOGLE_SERVICES_FILE has to name the google-services.json with the app in it. Until then no phone can use this relay.");
  const handle = await setUp({ RELAY_KEYS: secret("RELAY_KEYS"), SERVICE_ACCOUNT: secret("SERVICE_ACCOUNT"), PASSWORD: secret("PASSWORD"), APP: app && JSON.stringify(app) }, { caller });
  serve(handle).listen(Number(process.env.PORT ?? 8787));
}
