# Graduate the "Reactions" beta feature (Tier 1, item 1 of BETA_COMPLETION_ROADMAP.md)

*Status: planned, steps 0/1 (flag default, tests) not yet executed - but
the permission-model section below is now stale. Superseded by the
identity-architecture work (see MODERNIZATION_LEARNINGS.md and
docs/AUTH_DESIGN.md): `toggle-reaction`'s `user-id` is now the real,
authenticated `:user/uid` (read from `:auth/current-user`, wired in
`core.cljs`/`inline.cljs`), not a presence username, and every reaction
event is durably, server-side attributed to the sender's real account
(`web.datascript/atomic-op-handler`'s identity stamping, unconditional -
not specific to Reactions). What's still genuinely open, and precisely
why (see `reactions.cljs`'s permission-model comment for the full
reasoning): the server does not yet verify that a reaction op's *target*
user-id (the property-path segment) matches the sender's own uid, because
`toggle-reaction` dispatches through `:graph/update-in`, which wraps the
real `:block/save`/`:block/remove` inside a `:composite/consequence` -
unlike comments (which got this check for real, since a comment op is a
plain top-level save/remove targeting an `:entity/type`-tagged block),
closing this for reactions needs the authorization check to unwrap
composite ops and recognize a `:reactions -> emoji -> user-id` property
shape, which is real, additional work, not attempted as part of this
plan or the identity work either.

## Context

`BETA_COMPLETION_ROADMAP.md` rates Reactions "Functionally complete — Low
effort to graduate: tests + a permission decision," and lists it first in
Tier 1. This plan graduates it out of the "Experimental Feature Flags"
framing, per two decisions made explicitly when asked:

1. **Keep the Settings toggle, just default it to `true`** — not a full
   removal of the flag/UI. (Rejected the alternative of deleting the flag
   entirely, which would have made Reactions permanently on for every
   existing installation with no opt-out.)
2. **Ground the permission-model decision in Athens' real user-accounts
   system** (session-based login, roles, invite flow — implemented earlier
   this modernization effort), not just an abstract "no authorization
   exists anywhere" statement.

Two rounds of research went into this: first a full map of the Reactions
implementation and this repo's test conventions (via background Explore
agents), then — once redirected on the permission-model framing — direct
follow-up investigation into exactly how presence/identity actually flows
through Athens' real auth system, since the original framing turned out to
be incomplete.

## What's actually true about identity today (corrects the initial framing)

`toggle-reaction`'s `user-id` argument comes from `(:username @current-user)`
where `current-user` is `@(rf/subscribe [:presence/current-user])`
(`core.cljs:481`, `inline.cljs:94`). That is **not** a raw, always-spoofable
client string. Server-side, `src/clj/athens/self_hosted/web/presence.clj`:

- `resolve-session-user` (lines 16-28) resolves the connecting client's real
  account from its HTTP session (re-checked live against the DB — a revoked
  account loses access immediately, not just at session expiry).
- `valid-password` (lines 31-37): when a real, active account is resolved,
  the server **overrides** whatever the client claims and sets
  `username = (:user/display-name session-user)`, and merges in the real,
  trusted `:user/uid`/`:user/role` — the client cannot forge a different
  authenticated user's presence identity.
- Only when no session-user resolves (anonymous/legacy shared-password-only
  deployments, which is how self-hosted Athens has always worked before
  accounts existed) does it fall back to the client-supplied username —
  same trust level the whole app has always had in that mode, not a
  reactions-specific gap.

**The real, narrower remaining gap**: nothing server-side cross-checks that
the `user-id` *path segment* inside an inbound `:reactions` graph-property
write actually matches the sender's own resolved identity. A client can't
fake *its own* presence identity, but a crafted event could still target
another (real) user's display name as the property-path segment and
add/remove a reaction attributed to them.

Confirmed this is architectural, not just unused: `src/clj/athens/self_hosted/components/web.clj:62-67` shows `:presence/hello` events are handled with `http-session` in scope (`presence-handler` receives it, line 64, which is how `resolve-session-user` can trust it), but `:op/atomic` events — every block edit, reactions included — are handled by `datascript/atomic-op-handler` with **no `http-session` passed at all** (line 67). The server has no way to know who's actually sending a given graph mutation, only whether the WebSocket connection was allowed to open in the first place and whether the event is structurally valid (`schema/valid-event?`). This is identical for every edit type — a comment's `:author`, a task's assignee, ordinary block-content edits — not a reactions-specific shortfall. A real fix isn't a small reactions-only tweak; it starts with threading `http-session`/resolved identity into `atomic-op-handler` itself, which is exactly the systemic, cross-cutting change this graduation is correctly not taking on.

## Implementation

### Step 0 — Document the permission-model decision (no behavior change)

**File**: `src/cljs/athens/views/blocks/reactions.cljs`, immediately above
`toggle-reaction` (currently starts at line 21).

Add a WHY-comment explaining, precisely (using the facts above, not the
generic "no auth anywhere" framing):
- For authenticated accounts, the identity `toggle-reaction` receives is
  already server-trusted (via presence's `resolve-session-user`/
  `valid-password` in `web/presence.clj`) — a client cannot pass off
  another authenticated user's display name as its own.
- The accepted, deliberately-out-of-scope gap: the server doesn't verify
  that a reaction op's embedded `user-id` path segment matches the
  sender's *own* resolved identity, so a crafted event could still target
  someone else's reaction. Fixing this is a systemic, per-op-authorization
  project (affecting every event type, not just reactions) and isn't
  undertaken here.
- Anonymous/legacy (no-accounts-configured) deployments keep the same
  self-reported-identity trust level the whole app has always had in that
  mode — not new or reactions-specific.

### Step 1 — Default the flag to `true`, keep everything else as-is

**File**: `src/cljs/athens/db.cljs`, `default-settings` (lines 64-69):

```clojure
(def default-settings
  {:email         nil
   :username      (rand-nth (vec greek-pantheon))
   :color         (rand-nth (vec default-pallete))
   :monitoring    true
   :backup-time   15
   :feature-flags {:reactions true}})
```

No other file changes — `feature-flags-comp` in `settings.cljs`, and the
`reactions-enabled?` gates in `core.cljs`/`inline.cljs`/`inline.cljs`'s
comment-menu mount point, all stay exactly as they are today. The flag
mechanism is unchanged; only its default flips.

**Known, accepted limitation** (document, don't solve): this only affects
*new* browser profiles / a `:settings/reset`. Existing installations that
already persisted `:athens/persist` before this change keep whatever
`:feature-flags` value they had (most likely absent → still off) until the
user opens Settings and flips it themselves. No migration is being written
for this — consistent with how every other settings-default change in this
codebase has worked.

### Step 2 — New `.cljc` ops-layer test

Athens does not unit-test re-frame event handlers directly anywhere in
this repo (`grep -rl "rf/dispatch" test/` → zero results) — it tests the
`.cljc` `graph-ops`/`common-db` layer via the shared fixture in
`test/athens/common_events/fixture.cljc`. `toggle-reaction` itself is
`.cljs`-only (re-frame dispatch, `athens.db`'s global `dsdb`), so the test
is a direct port of its op-building branches, transacted through the same
fixture machinery every other `atomic_ops/*_test.cljc` file uses, then
read back via `common-db/get-block-property-document` (confirmed to exist
at `common_db.cljc:448`, alongside `orphan-block-uids:850`,
`block-exists?:349`, `get-parent-eid:361`, `get-block:307`).

**New file**: `test/athens/common_events/graph/reactions_ops_test.cljc`

```clojure
(ns athens.common-events.graph.reactions-ops-test
  "Tests the graph-ops property-nesting sequence that backs
  athens.views.blocks.reactions/toggle-reaction. That function lives in a
  .cljs-only namespace (re-frame dispatch, athens.db's global dsdb atom)
  and this repo's `clojure -X:test` runner is JVM-only, so it can't be
  required or exercised directly here - see fixture.cljc and the sibling
  atomic_ops/*_test.cljc files for the established convention of testing
  at the graph-ops/fixture layer instead of the event layer. `reaction-ops`
  below is a deliberate port of toggle-reaction's op-building branches
  (reactions.cljs:21-55): if that function's branching logic changes, this
  port must change with it."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events.fixture         :as fixture]
    [athens.common-events.graph.composite :as composite-ops]
    [athens.common-events.graph.ops       :as graph-ops]
    [clojure.test                         :as t]))


(t/use-fixtures :each (partial fixture/integration-test-fixture []))


(def setup-repr
  [{:page/title     "title"
    :block/children [{:block/uid "block-1" :block/string "hello"}]}])


(defn reaction-ops
  "Port of reactions.cljs:21-55's op-building logic, operating against a
  plain db value instead of dispatching :graph/update-in."
  [db uid reaction user-id]
  (let [[user-reaction-uid path-ops] (graph-ops/build-path db uid [":reactions" reaction user-id])
        user-reacted?       (common-db/block-exists? db [:block/uid user-reaction-uid])
        reaction-block      (when user-reacted?
                               (->> [:block/uid user-reaction-uid]
                                    (common-db/get-parent-eid db)
                                    (common-db/get-block db)))
        reactions-block     (when reaction-block
                               (->> (:db/id reaction-block)
                                    (common-db/get-parent-eid db)
                                    (common-db/get-block db)))
        last-user-reaction? (= 1 (count (-> reaction-block :block/properties)))
        last-reaction?      (= 1 (count (-> reactions-block :block/properties)))
        f-op                (cond
                               (not user-reacted?)
                               (graph-ops/build-block-save-op db user-reaction-uid "")

                               (and last-user-reaction? last-reaction?)
                               (graph-ops/build-block-remove-op db (:block/uid reactions-block))

                               last-user-reaction?
                               (graph-ops/build-block-remove-op db (:block/uid reaction-block))

                               :else
                               (graph-ops/build-block-remove-op db user-reaction-uid))]
    (into path-ops [f-op])))


(defn toggle-reaction!
  [uid reaction user-id]
  (let [db (deref @fixture/connection)]
    (fixture/op-resolve-transact!
      (composite-ops/make-consequence-op {:op/type :test/toggle-reaction}
                                          (reaction-ops db uid reaction user-id)))))


(defn reacted-users
  [uid reaction]
  (-> (common-db/get-block-property-document @@fixture/connection [:block/uid uid])
      (get ":reactions")
      :block/properties
      (get reaction)
      :block/properties
      keys
      set
      not-empty))


(defn all-reaction-emojis
  [uid]
  (-> (common-db/get-block-property-document @@fixture/connection [:block/uid uid])
      (get ":reactions")
      :block/properties
      keys
      set))


(defn assert-no-orphans!
  []
  (t/is (empty? (common-db/orphan-block-uids @@fixture/connection))))


(t/deftest add-first-reaction
  (fixture/setup! setup-repr)
  (toggle-reaction! "block-1" "👍" "alice")
  (t/is (= #{"alice"} (reacted-users "block-1" "👍")))
  (assert-no-orphans!)
  (fixture/teardown! setup-repr))


(t/deftest second-user-reacts-with-same-emoji
  (fixture/setup! setup-repr)
  (toggle-reaction! "block-1" "👍" "alice")
  (toggle-reaction! "block-1" "👍" "bob")
  (t/is (= #{"alice" "bob"} (reacted-users "block-1" "👍")))
  (assert-no-orphans!)
  (fixture/teardown! setup-repr))


(t/deftest one-of-two-users-removes-their-reaction
  (fixture/setup! setup-repr)
  (toggle-reaction! "block-1" "👍" "alice")
  (toggle-reaction! "block-1" "👍" "bob")
  (toggle-reaction! "block-1" "👍" "alice")
  (t/is (= #{"bob"} (reacted-users "block-1" "👍"))
        "emoji node survives - bob's reaction is untouched")
  (assert-no-orphans!)
  (fixture/teardown! setup-repr))


(t/deftest last-user-of-an-emoji-removed-while-other-emoji-remain
  (fixture/setup! setup-repr)
  (toggle-reaction! "block-1" "👍" "alice")
  (toggle-reaction! "block-1" "🔥" "alice")
  (toggle-reaction! "block-1" "👍" "alice")
  (t/is (nil? (reacted-users "block-1" "👍")) "👍 emoji node fully removed")
  (t/is (= #{"alice"} (reacted-users "block-1" "🔥")) "🔥 emoji node untouched")
  (t/is (= #{"🔥"} (all-reaction-emojis "block-1"))
        ":reactions container survives with the remaining emoji type")
  (assert-no-orphans!)
  (fixture/teardown! setup-repr))


(t/deftest very-last-reaction-on-block-removed
  (fixture/setup! setup-repr)
  (toggle-reaction! "block-1" "👍" "alice")
  (toggle-reaction! "block-1" "👍" "alice")
  (t/is (empty? (all-reaction-emojis "block-1"))
        ":reactions container itself is removed, not left empty")
  (assert-no-orphans!)
  (fixture/teardown! setup-repr))
```

Note: `graph-ops/build-block-remove-op` returns `nil` when the target uid
doesn't exist (`ops.cljc:98-102`) — not a concern here since every removal
branch operates on a uid just confirmed to exist. `deref @fixture/connection`
(i.e. `@@fixture/connection`) matches the established idiom used throughout
the sibling `*_test.cljc` files.

### Step 3 — New Playwright e2e test

Since the flag now defaults to `true` (Step 1) and e2e specs boot a fresh
in-memory backend with default settings, **no explicit flag-toggle step is
needed** — Reactions is simply on out of the box for a fresh test session,
same as it will be for any new install.

**New file**: `test/e2e/reactions.spec.ts`

```typescript
import { expect, Page } from '@playwright/test';
import { test } from './web-test';
import { waitForBoot, createPage, saveLastBlockAndEnter, deleteCurrentPage } from './utils';

const rightClickFirstBullet = async (page: Page) => {
  await page.click('.block-body >> nth=0 >> [aria-label="Block anchor"]', {
    button: 'right',
  });
};

test('react to a block and toggle the reaction off', async ({ page }) => {
  await waitForBoot(page);
  await createPage(page, 'reactions-e2e');
  await saveLastBlockAndEnter(page, 'react to me');

  await rightClickFirstBullet(page);
  await page.locator('[role="menuitem"]', { hasText: '👍' }).click();

  const pill = page.locator('.block-reactions').getByRole('button', { name: '👍', exact: false });
  await expect(pill).toBeVisible();
  await expect(pill).toContainText('1');

  await pill.click();
  await expect(page.locator('.block-reactions')).not.toBeVisible();

  await deleteCurrentPage(page);
});
```

`.block-reactions` is the `ButtonGroup`'s literal `className`
(`Reactions.tsx:55`). The pill's accessible name comes from its two child
`<Text>` nodes (emoji + count), hence `exact: false`. `deleteCurrentPage`
already handles closing an open context menu via `Escape`
(`test/e2e/utils.ts`), so no extra cleanup step is needed.

### Step 4 — Update the roadmap doc

`BETA_COMPLETION_ROADMAP.md`'s Reactions entry (currently: "Functionally
complete... Low — tests + a permission decision") gets updated once the
above lands, to reflect: tests added, default flipped to on (toggle kept),
and the permission-model decision made and documented in-code.

## Verification

```bash
# 1. Lint
clojure -M:clj-kondo --lint src test

# 2. JVM unit tests, including the 5 new reactions_ops_test.cljc deftests
clojure -X:test :excludes [:fluree]

# 3. shadow-cljs build sanity (db.cljs touched)
#    via shadow-cljs-mcp get_last_build_status, or:
npm run client:watch

# 4. New e2e spec in isolation
yarn client:e2e:only reactions

# 5. Full e2e suite - confirm nothing else assumed reactions was off by default
yarn client:e2e
```

"Done" = clj-kondo clean; `clojure -X:test` green including the 5 new
reaction tests; `yarn client:e2e:only reactions` green; full `yarn
client:e2e` green; `git diff` shows exactly: `reactions.cljs` (+comment
only), `db.cljs` (+1 key in `default-settings`), one new `.cljc` test
file, one new `.spec.ts` file, and the roadmap doc update. No changes to
`settings.cljs`, `core.cljs`, or `inline.cljs`, and no visual-baseline
regeneration needed (Settings UI itself is unchanged — same toggle, same
position, only its default value differs).
