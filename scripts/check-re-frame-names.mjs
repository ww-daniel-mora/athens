#!/usr/bin/env node
// Fails on a re-frame name that breaks a rule of ./lib/re-frame-rules.mjs, such as
// a dispatched event that nothing registers. re-frame only prints to the console
// for that, so the code around it looks as if it works. clj-kondo finds the names.
import { spawnSync } from 'node:child_process';
import { findings } from './lib/re-frame-rules.mjs';

const { stdout, error } = spawnSync('clojure', ['-M:clj-kondo', '--lint', 'src/cljs', 'src/cljc', '--config',
  '{:output {:format :json} :analysis {:keywords true :context [:re-frame.core]}}'],
{ encoding: 'utf8', maxBuffer: 1 << 28 });
if (error) throw error;
const { analysis } = JSON.parse(stdout);
const found = findings({ keywords: analysis.keywords, namespaces: analysis['namespace-definitions'] });
found.forEach(line => console.log(line));
process.exit(found.length ? 1 : 0);
