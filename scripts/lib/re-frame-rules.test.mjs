import assert from 'node:assert/strict';
import { test } from 'node:test';
import { findings } from './re-frame-rules.mjs';

let row = 0;
const keyword = (from, ns, name, more = {}) =>
  ({ from, ns, name, filename: `${from}.cljs`, row: ++row, col: 1, ...more });
const reg = (kind, from, ns, name) => keyword(from, ns, name, { reg: `re-frame.core/${kind}` });
const ref = (kind, from, ns, name) => keyword(from, ns, name, { context: { 're-frame.core': { [kind]: true } } });

const A = 'athens.features.a.impl.events';
const B = 'athens.features.b.core';
const APP = 'athens.views';

// Every check wants at least one event and one subscription registered.
const base = [reg('reg-event-fx', APP, 'app', 'start'), reg('reg-sub', APP, 'app', 'ready')];
const check = (keywords, doc = '') =>
  findings({ keywords: [...base, ...keywords], namespaces: [{ name: 'athens.features.a.core', doc }] });

test('a dispatched event and a read subscription are registered', () => {
  assert.deepEqual(check([ref('event-ref', APP, 'app', 'start'), ref('subscription-ref', APP, 'app', 'ready')]), []);
  assert.match(check([ref('event-ref', APP, 'app', 'gone')])[0], /event :app\/gone is not registered/);
  assert.match(check([ref('subscription-ref', APP, 'app', 'gone')])[0], /subscription :app\/gone is not registered/);
});

test('a name is registered in one place', () => {
  for (const kind of ['reg-event-db', 'reg-sub', 'reg-fx', 'reg-cofx']) {
    const found = check([reg(kind, APP, 'x', 'y'), reg(kind, APP, 'x', 'y')]);
    assert.equal(found.length, 1, kind);
    assert.match(found[0], /:x\/y is registered at .* too/);
  }
  assert.deepEqual(check([reg('reg-event-db', APP, 'x', 'y'), reg('reg-sub', APP, 'x', 'y')]), []);
});

test('a .cljc registration that is read for two platforms is one place', () => {
  const once = reg('reg-fx', APP, 'x', 'y');
  assert.deepEqual(check([once, { ...once }]), []);
});

test('a name after a brick is registered in that brick', () => {
  const brick = 'athens.features.a.impl.events';
  assert.deepEqual(check([reg('reg-event-fx', A, brick, 'go')]), []);
  for (const from of [APP, B]) {
    assert.match(check([reg('reg-event-fx', from, brick, 'go')])[0], /registered outside athens\.features\.a$/);
  }
});

test('nothing outside a brick names what is named after it', () => {
  const mine = [reg('reg-event-fx', A, A, 'go'), reg('reg-sub', A, A, 'go')];
  assert.deepEqual(check([...mine, keyword('athens.features.a.core', A, 'go')]), []);
  assert.deepEqual(check([...mine, keyword('athens.features.a.core-test', A, 'go')]), []);
  const found = check([...mine, keyword(B, A, 'go')]);
  assert.equal(found.length, 1);
  assert.match(found[0], /belongs to athens\.features\.a/);
  // A keyword after a brick that nothing registers is data.
  assert.deepEqual(check([keyword(B, A, 'state')]), []);
});

test('a plain name that leaves its brick is in the docstring of core', () => {
  const used = [reg('reg-event-fx', A, 'editing', 'uid'), keyword(APP, 'editing', 'uid')];
  assert.match(check(used, 'Events: none.')[0], /event :editing\/uid is used outside athens\.features\.a/);
  assert.match(check(used, 'Events: `:editing/uid-of`, `::editing/uid`.')[0], /does not name it/);
  assert.deepEqual(check(used, 'Send `:editing/uid`.'), []);
  assert.deepEqual(check(used, 'The event is :editing/uid.'), []);
});

test('a plain name that stays in its brick needs no docstring', () => {
  assert.deepEqual(check([reg('reg-fx', A, undefined, 'focus'), keyword(A, undefined, 'focus')]), []);
  assert.deepEqual(check([reg('reg-fx', APP, undefined, 'focus'), keyword(B, undefined, 'focus')]), []);
});

test('an analysis without registrations is an error', () => {
  assert.throws(() => findings({ keywords: [], namespaces: [] }), /no event registrations/);
});
