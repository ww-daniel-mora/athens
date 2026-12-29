// A brick is a folder in src/*/athens/features or src/*/athens/lib. This fails
// when one:
//   - is used from outside other than through `core` (or `view`, by the page frame)
//   - has a public function in `core` without a docstring
//   - has a public function in `core` that its contract test never calls
//   - has a contract test that uses anything of the brick but `core`
//   - needs another brick that needs it back
//   - has a namespace besides `core` that is not ^:no-doc: the docs show `core` only
//   - is in `lib` and needs Athens code that is not: a library stands alone
// It also fails when any code requires an athens namespace that does not exist.
// Facts come from clj-kondo's analysis, not from reading the text.
import { analyse, brickOf, short } from './lib/clj-analysis.mjs';

const PAGE_FRAME = 'athens.views';
const { namespaces, varDefinitions, varUsages, namespaceUsages } = analyse(['src', 'test']);
const found = [];
const bricks = new Set();
const needs = new Map();

const exists = new Set(namespaces.map(n => n.name));

for (const { from, to, filename, row } of namespaceUsages) {
  if (to.startsWith('athens.') && !exists.has(to)) found.push(`${filename}:${row} ${from} requires ${to}, which does not exist`);
  const user = brickOf(from), used = brickOf(to);
  if (used) bricks.add(used);
  if (user) bricks.add(user);
  if (user?.startsWith('athens.lib.') && to.startsWith('athens.') && !used?.startsWith('athens.lib.')) found.push(`${filename}:${row} library ${from} needs ${to}`);
  if (!used) continue;
  const part = short(to, used);
  if (user === used) {
    if (short(from, user) === 'core-test' && part !== 'core') found.push(`${filename}:${row} contract test uses ${to}, not only core`);
    continue;
  }
  if (part !== 'core' && !(part === 'view' && from === PAGE_FRAME)) found.push(`${filename}:${row} ${from} reaches into ${to}`);
  if (user) needs.set(user, new Set([...(needs.get(user) ?? []), used]));
}

for (const { name, filename, row, ...meta } of namespaces) {
  const brick = brickOf(name);
  if (!brick || /-test$/.test(name) || short(name, brick) === 'core') continue;
  if (!meta['no-doc']) found.push(`${filename}:${row} ${name} is not marked ^:no-doc`);
}

const reaches = (from, to, seen = new Set()) => [...(needs.get(from) ?? [])].some(next =>
  next === to || (!seen.has(next) && reaches(next, to, seen.add(next))));

for (const brick of bricks) {
  if (reaches(brick, brick)) found.push(`${brick} needs itself through other bricks`);
  const core = `${brick}.core`;
  const api = varDefinitions.filter(d => d.ns === core && !d.private);
  const drawn = varDefinitions.some(d => d.ns === `${brick}.view` && !d.private);
  if (!api.length && !drawn) found.push(`${brick} has no public functions in core or view`);
  const tested = new Set(varUsages.filter(u => u.from === `${core}-test` && u.to === core).map(u => u.name));
  for (const { name, doc, filename, row } of api) {
    if (!doc) found.push(`${filename}:${row} ${name} has no docstring`);
    if (!tested.has(name)) found.push(`${filename}:${row} ${name} is not in the contract test`);
  }
}

if (!bricks.size) found.push('no bricks found: are src/*/athens/features and lib still where they live?');
found.forEach(line => console.log(line));
console.log(`${bricks.size} brick(s), ${found.length} finding(s)`);
process.exit(found.length ? 1 : 0);
