#!/usr/bin/env node
// Prints the ten pieces of code under src that are nearest in meaning to each idea,
// and how many areas they come from.
// Usage: node scripts/search-by-meaning.mjs "what an idea does" ["another idea" ...]
//
// The model runs on this computer: the code is sent nowhere. npm fetches the
// library that runs it, and the library fetches the model, once, to caches outside
// the repository. The vector of each piece is kept by its content.
import { execFileSync, spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { mkdirSync, readFileSync, renameSync, writeFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { homedir } from 'node:os';
import { delimiter, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { countAreas, pieces } from './lib/code-pieces.mjs';

const LIBRARY = '@huggingface/transformers';
const VERSION = '4.3.2';
// The small one of the family that the search of the app uses by default, so that
// the first run takes a minute or two and not five.
const MODEL = 'hotchpotch/bekko-embedding-v1-a8m';
const TOKENS = 256; // of a piece; what is after them is not read

const ideas = process.argv.slice(2);
if (!ideas.length) {
  console.error('usage: node scripts/search-by-meaning.mjs "what an idea does" ...');
  process.exit(2);
}

// npm exec puts the packages that it fetched on the PATH.
function library() {
  for (const bin of process.env.PATH.split(delimiter).filter(p => p.includes('_npx'))) {
    try { return createRequire(join(bin, 'x'))(LIBRARY); } catch { /* not in this one */ }
  }
}

const transformers = library();
if (!transformers) {
  if (process.env.SEARCH_BY_MEANING_NPX) throw new Error(`npm exec did not provide ${LIBRARY}`);
  const run = spawnSync('npm', ['exec', '--yes', `--package=${LIBRARY}@${VERSION}`, '--',
    'node', fileURLToPath(import.meta.url), ...ideas], {
    stdio: 'inherit',
    env: {
      ...process.env,
      SEARCH_BY_MEANING_NPX: '1',
      NODE_USE_ENV_PROXY: '1', // so that the download goes through HTTPS_PROXY
      NODE_NO_WARNINGS: '1',
      npm_config_onnxruntime_node_install_cuda: 'skip',
    },
  });
  process.exit(run.status ?? 1);
}

const root = fileURLToPath(new URL('..', import.meta.url));
const files = execFileSync('git', ['ls-files', '--cached', '--others', '--exclude-standard', 'src/*.clj', 'src/*.clj[sc]'],
  { cwd: root, encoding: 'utf8' }).split('\n').filter(Boolean);
const code = files.flatMap(file => {
  let source;
  try { source = readFileSync(join(root, file), 'utf8'); } catch { return []; } // deleted, not staged
  return pieces(source).map(piece => ({ file, ...piece }));
});

const cache = join(process.env.XDG_CACHE_HOME ?? join(homedir(), '.cache'), 'athens-search-by-meaning');
mkdirSync(cache, { recursive: true });
transformers.env.cacheDir = join(cache, 'models');
transformers.env.useWasmCache = false; // Node has its own runtime: nothing to fetch from a CDN
const store = join(cache, `vectors-${MODEL.replaceAll('/', '-')}-${TOKENS}.json`);
let vectors = {};
try { vectors = JSON.parse(readFileSync(store, 'utf8')); } catch { /* none yet */ }

const tokenize = await transformers.AutoTokenizer.from_pretrained(MODEL);
const model = await transformers.AutoModel.from_pretrained(MODEL, { dtype: 'fp32' });
const embed = async texts => {
  const inputs = tokenize(texts, { padding: true, truncation: true, max_length: TOKENS });
  const { last_hidden_state } = await model(inputs);
  return transformers.mean_pooling(last_hidden_state, inputs.attention_mask).normalize(2, -1).tolist();
};

const key = text => createHash('sha256').update(text).digest('base64');
// Texts of like length together, so that little of a batch is padding.
const missing = [...new Set(code.map(p => p.text))].filter(text => !vectors[key(text)])
  .sort((a, b) => a.length - b.length);
if (missing.length) console.error(`indexing ${missing.length} of ${code.length} pieces`);
for (let i = 0; i < missing.length; i += 16) {
  const batch = missing.slice(i, i + 16);
  (await embed(batch)).forEach((vector, j) => { vectors[key(batch[j])] = vector.map(x => +x.toFixed(5)); });
}
if (missing.length) {
  writeFileSync(`${store}.${process.pid}`, JSON.stringify(vectors));
  renameSync(`${store}.${process.pid}`, store);
}

const asked = await embed(ideas);
ideas.forEach((idea, i) => {
  const nearest = code
    .map(p => ({ ...p, score: vectors[key(p.text)].reduce((sum, x, d) => sum + x * asked[i][d], 0) }))
    .sort((a, b) => b.score - a.score)
    .slice(0, 10);
  console.log(`\n"${idea}": ${countAreas(nearest)} areas`);
  for (const { score, file, line, text } of nearest) {
    console.log(`  ${score.toFixed(3)}  ${file}:${line}  ${text.split('\n')[0]}`);
  }
});
