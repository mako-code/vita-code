import { utf8 } from "./bytes.js";

/** Long enough that nobody guesses it at the few tries a minute the relay gives a stranger, and easy to type. */
export const goodPassword = (text) => typeof text === "string" && /^[\x21-\x7e]{12,64}$/.test(text);

/** Answers whether a text is [password], in a time that says nothing about how much of it was right. */
export async function lock(password) {
  const digest = async (text) => new Uint8Array(await crypto.subtle.digest("SHA-256", utf8(text)));
  const right = await digest(password);
  return async (text) => (await digest(text)).reduce((other, byte, at) => other | (byte ^ right[at]), 0) === 0;
}
