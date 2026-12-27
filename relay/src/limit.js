/** So many names a minute are counted. A flood of made-up ones must not fill the memory. */
const MostNames = 100_000;

/** Counts in memory, for where there is no counter of the house. Forgets everything after a minute. */
export function memoryLimit(most, now) {
  let since = now();
  let counts = new Map();
  return async (key) => {
    if (now() - since >= 60_000) {
      since = now();
      counts = new Map();
    }
    if (counts.size >= MostNames && !counts.has(key)) return false;
    const count = (counts.get(key) ?? 0) + 1;
    counts.set(key, count);
    return count <= most;
  };
}

/** Remembers for [ms] who is shut out. In memory alone: whoever forgets it sees the next miss and shuts them out again. */
export function shutOut(ms, now) {
  const until = new Map();
  return {
    add(name) {
      if (until.size >= MostNames) for (const [one, end] of until) if (end <= now()) until.delete(one);
      if (until.size < MostNames) until.set(name, now() + ms);
    },
    has: (name) => (until.get(name) ?? 0) > now(),
  };
}
