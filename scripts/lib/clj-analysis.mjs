// What the Clojure code defines and uses, according to clj-kondo.
import { spawnSync } from 'node:child_process';

export function analyse(paths) {
  const config = '{:output {:format :json} :analysis {:var-definitions {:meta true}}}';
  const run = spawnSync('clojure', ['-M:clj-kondo', '--lint', ...paths, '--config', config],
    { encoding: 'utf8', maxBuffer: 1 << 30 });
  if (!run.stdout) throw new Error(`clj-kondo gave no output: ${run.stderr}`);
  const { analysis } = JSON.parse(run.stdout);
  return {
    namespaces: analysis['namespace-definitions'],
    namespaceUsages: analysis['namespace-usages'],
    varDefinitions: analysis['var-definitions'],
    varUsages: analysis['var-usages'],
  };
}

/** The brick a namespace belongs to, or undefined. */
export const brickOf = ns => ns.match(/^athens\.(features|lib)\.[^.]+/)?.[0];
export const short = (ns, brick) => ns.slice(brick.length + 1);
