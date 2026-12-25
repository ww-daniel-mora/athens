// Numbers for the design part of a review. Reports; it does not pass or fail.
// Usage: node measure-design.mjs [commits=400]
import { execFileSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import { analyse } from '../../../../scripts/lib/clj-analysis.mjs';

const commits = process.argv[2] ?? '400';
const { namespaces, namespaceUsages, varDefinitions } = analyse(['src']);
const ours = new Set(namespaces.map(n => n.name));
const fileOf = new Map(namespaces.map(n => [n.name, n.filename]));
const uses = new Map([...ours].map(n => [n, new Set()]));
for (const { from, to } of namespaceUsages) if (ours.has(to) && from !== to) uses.get(from)?.add(to);

const needsAll = start => {
  const seen = new Set(), todo = [start];
  while (todo.length) for (const n of uses.get(todo.pop()) ?? []) if (n !== start && !seen.has(n)) { seen.add(n); todo.push(n); }
  return seen;
};
const table = (title, head, rows) => {
  console.log(`\n${title}\n${head.join('\t')}`);
  rows.forEach(r => console.log(r.join('\t')));
};

table('Can it stand alone? Everything a brick needs, directly or not', ['needs', 'brick'],
  [...ours].filter(n => /^athens\.features\.[^.]+\.core$/.test(n)).map(n => [needsAll(n).size, n]));

const usedBy = new Map([...ours].map(n => [n, 0]));
for (const set of uses.values()) for (const n of set) usedBy.set(n, usedBy.get(n) + 1);
table('Knows too much: many users and many needs', ['used by', 'uses', 'namespace'],
  [...ours].map(n => [usedBy.get(n), uses.get(n).size, n]).sort((a, b) => b[0] * b[1] - a[0] * a[1]).slice(0, 12));

const history = execFileSync('git', ['log', `-${commits}`, '--no-merges', '--name-only', '--format=%x00', '--', 'src'],
  { encoding: 'utf8', maxBuffer: 1 << 28 }).split('\0').map(c => c.trim().split('\n').filter(Boolean)).filter(c => c.length);
const changes = new Map(), together = new Map();
for (const files of history) {
  files.forEach(f => changes.set(f, (changes.get(f) ?? 0) + 1));
  if (files.length > 30) continue; // a sweep over everything says nothing about pairs
  files.sort().forEach((a, i) => files.slice(i + 1).forEach(b => together.set(`${a}\t${b}`, (together.get(`${a}\t${b}`) ?? 0) + 1)));
}
const lines = f => { try { return readFileSync(f, 'utf8').split('\n').length; } catch { return 0; } };
table('Where bugs are likely: changed often and long', ['changes', 'lines', 'file'],
  [...changes].map(([f, n]) => [n, lines(f), f]).filter(r => r[1]).sort((a, b) => b[0] * b[1] - a[0] * a[1]).slice(0, 12));

const folder = f => f.slice(0, f.lastIndexOf('/'));
table('Hidden ties: in different folders, changed together at least 5 times', ['together', 'share', 'files'],
  [...together].map(([pair, n]) => { const [a, b] = pair.split('\t'); return [n, n / Math.min(changes.get(a), changes.get(b)), a, b]; })
    .filter(([n, , a, b]) => n >= 5 && folder(a) !== folder(b) && lines(a) && lines(b)).sort((x, y) => y[1] - x[1]).slice(0, 12)
    .map(([n, share, a, b]) => [n, `${Math.round(share * 100)}%`, `${a} + ${b}`]));

const open = varDefinitions.filter(d => !d.private && ours.has(d.ns));
console.log(`\nPublic definitions: ${open.length}, with a docstring: ${open.filter(d => d.doc).length}`);
console.log(`Namespaces: ${ours.size}`);
