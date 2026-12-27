import { setUp } from "./setup.js";

let ready;

const empty = () => new Response(null, { status: 503 });

/** Cloudflare itself writes this header, over whatever a caller put there. */
const caller = (request) => request.headers.get("cf-connecting-ip");

export default {
  async fetch(request, env) {
    ready ??= setUp(env, { limiters: { computer: env.PER_COMPUTER, phone: env.PER_PHONE, caller: env.PER_CALLER, all: env.ALL, share: env.PER_SHARE, gone: env.PER_GONE }, caller });
    let handle;
    try {
      handle = await ready;
    } catch {
      // The next request sets up anew.
      ready = undefined;
      return empty();
    }
    try {
      return await handle(request);
    } catch {
      // Such as a body that breaks off. The counters and the sign-in at Google stay, or anybody could reset them.
      return empty();
    }
  },
};
