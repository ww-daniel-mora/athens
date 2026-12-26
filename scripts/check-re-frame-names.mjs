#!/usr/bin/env node
// Fails when an event is dispatched, or a subscription read, that nothing
// registers. re-frame only prints to the console for these, so the code around
// them looks as if it works. clj-kondo finds the names (its re-frame analysis).
import { spawnSync } from 'node:child_process';

const { stdout, error } = spawnSync('clojure', ['-M:clj-kondo', '--lint', 'src/cljs', 'src/cljc', '--config',
  '{:output {:format :json} :analysis {:keywords true :context [:re-frame.core]}}'],
{ encoding: 'utf8', maxBuffer: 1 << 28 });
if (error) throw error;
const { keywords } = JSON.parse(stdout).analysis;
const name = k => `:${k.ns ? `${k.ns}/` : ''}${k.name}`;

const unregistered = (kind, reference, registrations) => {
  const known = new Set(keywords.filter(k => registrations.includes(k.reg)).map(name));
  if (!known.size) throw new Error(`clj-kondo found no ${kind} registrations at all`);
  return keywords
    .filter(k => k.context?.['re-frame.core']?.[reference] && !known.has(name(k)))
    .map(k => `${k.filename}:${k.row}:${k.col}: ${kind} ${name(k)} is not registered`);
};

const problems = [
  ...unregistered('event', 'event-ref',
    ['re-frame.core/reg-event-fx', 're-frame.core/reg-event-db', 're-frame.core/reg-event-ctx']),
  ...unregistered('subscription', 'subscription-ref',
    ['re-frame.core/reg-sub', 're-frame.core/reg-sub-raw']),
];
problems.forEach(p => console.log(p));
process.exit(problems.length ? 1 : 0);
