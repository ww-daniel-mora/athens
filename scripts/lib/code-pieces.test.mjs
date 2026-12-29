import assert from 'node:assert/strict';
import { test } from 'node:test';
import { countAreas, pieces } from './code-pieces.mjs';

test('each top-level form is a piece, with its docstring and first line', () => {
  const found = pieces(`;; A comment (not a form).

(defn a
  "Says ) and \\" and (."
  [x]
  (str x \\) \\" ";)" {:k [1]})) ; )

(rf/reg-sub
  :b
  (fn [db] db))
`);
  assert.deepEqual(found.map(p => p.line), [3, 8]);
  assert.match(found[0].text, /^\(defn a[\s\S]*Says[\s\S]*\{:k \[1\]\}\)\)$/);
  assert.equal(found[1].text, '(rf/reg-sub\n  :b\n  (fn [db] db))');
});

test('an ns form ends before its requirements, and a comment form is no piece', () => {
  const found = pieces('(ns a.b\n  "What b is."\n  (:require [c.d]))\n(comment (a))\n(def e 1)');
  assert.deepEqual(found, [{ line: 1, text: '(ns a.b\n  "What b is."' }, { line: 5, text: '(def e 1)' }]);
});

test('an area is a brick, or else a namespace folder', () => {
  const count = (...files) => countAreas(files.map(file => ({ file })));
  assert.equal(count('src/cljs/athens/features/editor/impl/keydown.cljs', 'src/cljs/athens/features/editor/core.cljs'), 1);
  assert.equal(count('src/cljc/athens/lib/links/core.cljc', 'src/cljc/athens/lib/mentions/core.cljc'), 2);
  assert.equal(count('src/cljs/athens/views/athena.cljs', 'src/cljs/athens/views/loading.cljs'), 1);
  assert.equal(count('src/cljs/athens/events.cljs', 'src/cljs/athens/events/when_here.cljs'), 2);
});
