// A link of any form, code, or an address: what a new link cannot go into.
const TAKEN = /`[^`]*`|(?:\[[^\][\n]*\])?\[\[(?:[^\][]|\[\[[^\][]*\]\])*\]\]|\[[^\][\n]*\]\([^)\s]*\)|\(\([^()\s]*\)\)|\{\{[^{}\n]*\}\}|https?:\/\/\S+/g;

/**
 * Where `words` are in `text`, the place that is closest to `near`. Not inside a link or
 * code. -1 when they are nowhere else.
 */
export const placeOf = (text: string, words: string, near: number): number => {
  const taken = [...text.matchAll(TAKEN)].map(({ index, 0: { length } }) => [index, index + length]);
  let best = -1;
  for (let at = text.indexOf(words); words && at >= 0; at = text.indexOf(words, at + 1)) {
    const free = taken.every(([start, end]) => at + words.length <= start || end <= at);
    if (free && (best < 0 || Math.abs(at - near) < Math.abs(best - near))) best = at;
  }
  return best;
};
