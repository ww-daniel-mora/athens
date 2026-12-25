// What the rest of the code uses of some namespaces: the API they really have.
// Usage: node scripts/brick-uses.mjs athens.features.right-sidebar [athens.other ...]
// A namespace also covers those below it (athens.features.right-sidebar covers athens.features.right-sidebar.x).
import { spawnSync } from 'node:child_process';
import { analyse } from './lib/clj-analysis.mjs';

const wanted = process.argv.slice(2);
const inside = ns => ns && wanted.some(w => ns === w || ns.startsWith(`${w}.`));
const { namespaces, namespaceUsages, varDefinitions, varUsages } = analyse(['src', 'test', 'dev']);
if (!namespaces.some(n => inside(n.name))) { console.error(`no namespace matches ${wanted.join(', ')}`); process.exit(1); }
const list = (title, rows) => console.log(`\n${title} (${rows.length})\n${rows.map(r => `  ${r}`).join('\n')}`);

const users = new Map();
for (const { from, to, name } of varUsages) {
  if (inside(to) && !inside(from)) { const k = `${to}/${name}`; users.set(k, new Set([...(users.get(k) ?? []), from])); }
}
const isTest = ns => ns.endsWith('-test');
list('Used from outside: this is the API to design', [...users].filter(([, s]) => ![...s].every(isTest)).sort().map(([k, s]) => `${k}  <- ${[...s].join(', ')}`));
list('Used from outside only by tests', [...users].filter(([, s]) => [...s].every(isTest)).sort().map(([k, s]) => `${k}  <- ${[...s].join(', ')}`));

const used = new Set(varUsages.filter(u => inside(u.to)).map(u => `${u.to}/${u.name}`));
list('Public, never used by name', [...new Set(varDefinitions.filter(d => inside(d.ns) && !d.private && !used.has(`${d.ns}/${d.name}`)).map(d => `${d.ns}/${d.name}`))]);
list('Required from outside', [...new Set(namespaceUsages.filter(u => inside(u.to) && !inside(u.from)).map(u => `${u.from} (${u.filename}) -> ${u.to}`))].sort());
list('Athens code these namespaces need', [...new Set(namespaceUsages.filter(u => inside(u.from) && !inside(u.to) && /^(athens|event-sync)\./.test(u.to)).map(u => `${u.from} -> ${u.to}`))].sort());

// re-frame names are data, so clj-kondo does not see who uses them.
const files = new Set(namespaces.filter(n => inside(n.name)).map(n => n.filename));
const grep = pattern => spawnSync('git', ['grep', '-nE', '--untracked', pattern, '--', 'src', 'test'], { encoding: 'utf8' }).stdout.split('\n').filter(Boolean);
const names = new Set();
const registered = /reg-(?:event-db|event-fx|sub|sub-raw|fx|cofx)\s*$|reg-(?:event-db|event-fx|sub|sub-raw|fx|cofx)\s+(::?[\w./?!*<>=-]+)/;
for (const file of files) {
  const lines = (spawnSync('cat', [file], { encoding: 'utf8' }).stdout ?? '').split('\n');
  lines.forEach((line, i) => {
    const m = line.match(registered);
    const name = m && (m[1] ?? lines[i + 1]?.trim().match(/^::?[\w./?!*<>=-]+/)?.[0]);
    if (name) names.add(name);
  });
}
list('re-frame names registered here, and lines elsewhere that use them', [...names].sort().flatMap(name => {
  const text = name.startsWith('::') ? `/${name.slice(2)}` : name;
  const hits = grep(text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&') + '($|[^[:alnum:]_/?!*<>=.-])').filter(l => !files.has(l.split(':')[0]));
  return [`${name}: ${hits.length}`, ...hits.map(h => `    ${h.split(':').slice(0, 2).join(':')}`)];
}));
