// Clojure code cut into pieces, and the areas that pieces come from.

// Everything in which a bracket does not count, then the brackets.
const TOKEN = /"(?:\\[\s\S]|[^"\\])*"|;[^\n]*|\\[\s\S]|([([{])|([)\]}])/g;

/**
 * The top-level forms of `source`, each as `{line, text}`, with its docstring.
 * `comment` forms are left out, and an `ns` form ends before its requirements.
 */
export function pieces(source) {
  const found = [];
  let depth = 0, start = 0, line = 1, counted = 0;
  for (const { index, 1: open, 2: close } of source.matchAll(TOKEN)) {
    if (open && depth++ === 0) start = index;
    if (!close || --depth !== 0) continue;
    line += source.slice(counted, start).split('\n').length - 1;
    counted = start;
    let text = source.slice(start, index + 1);
    if (/^\(comment\b/.test(text)) continue;
    if (/^\(ns\s/.test(text)) text = text.split(/\s*\(:(?:require|import|refer-clojure)\b/)[0];
    found.push({ line, text });
  }
  return found;
}

// The area of a file under `src`: its brick, or else the folder of its namespace.
function areaOf(file) {
  const folder = file.replace(/^src\/clj[sc]?\//, '').replace(/\/[^/]*$/, '');
  return folder.match(/^athens\/(features|lib)\/[^/]+/)?.[0] ?? folder;
}

/** How many areas the pieces come from, each with the `file` that it is in. */
export const countAreas = found => new Set(found.map(piece => areaOf(piece.file))).size;
