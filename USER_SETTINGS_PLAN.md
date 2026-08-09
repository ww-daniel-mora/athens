# User settings page: profile picture / Gravatar / display name / token management / feature-flag & telemetry cleanup

> **Superseded — re-plan before implementation.** This draft assumes graph
> user entities and graph account/profile operations that no longer exist.
> SecureStore owns accounts and profiles; the collaborative graph contains
> only scalar user UIDs. `docs/AUTH_DESIGN.md` and
> `SECURE_STORE_PLAN_V2.md` are authoritative. The product ideas below may be
> useful inputs, but none of the proposed storage or operation shapes should
> be copied into current code.

> Saved out of `~/.claude/plans/abstract-chasing-stearns.md` before that plan-mode
> session pivoted to a more urgent, prerequisite issue: the WS `:presence/hello`
> handshake sends every user's `:user/password-hash`, `:user/invite-token`, and
> every `:api-token/*` entity to every connected client, unfiltered (see the new
> planning session/plan for that fix). This settings-page design is still valid
> and worth implementing, but the private-data-store work should land first,
> since this plan's own new `:user/avatar-asset`/profile-update op would otherwise
> add to the same over-exposed graph rather than the corrected one.

## Context

File upload landed this session (`AssetStore` protocol, content-addressed
`POST /api/assets` / `GET /api/assets/:hash`, disk+S3 backends). That closes
the one missing piece a real "user settings" page needed.

Auditing the current Settings dialog (`src/cljs/athens/views/pages/settings.cljs`)
and working through what's genuinely personal vs. server-wide (with several
rounds of pushback and verification — see below) turned up more than
expected:

1. **Token management is already fully built**, end to end — nothing to do
   here, it stays in the page as-is.
2. **Display name/avatar have no self-service path** — `:user/display-name`
   exists in the schema (v4) but is only ever set once, at bootstrap/invite
   completion. No avatar concept exists at all.
3. **`feature-flags-comp`'s 8 toggles are mis-scoped.** They're stored
   per-browser (`:athens/persist`/localStorage) with zero server enforcement,
   so two people on the same shared graph can have inconsistent app
   capabilities. Investigated each one directly (`time_controls.cljs`, the
   `:feature-flags/enabled?` call sites across `blocks/core.cljs`,
   `node_page.cljs`, `left_sidebar/core.cljs`, etc.): 7 of 8 (Comments,
   Tasks, Queries, Reactions, Notifications, Properties, Cover Photo) gate
   creation of shared, other-visible graph content — these should be
   instance-wide, admin-set, single source of truth. **Time Controls is the
   one real exception** — it's a pure local history-scrubbing slider over
   your own already-synced DataScript replica, creates no shared content, so
   a personal per-browser preference for it genuinely makes sense and stays
   where it is.
4. **`backup-time` isn't just mis-scoped, it's obsolete.** It dispatches
   `:fs/update-write-db` → `:fs/write!`, and neither has a registered
   handler anywhere in the current source tree (confirmed via full-tree
   grep, not just the settings file) — an orphaned Electron-era control.
   More importantly, the *concept* no longer applies: server-side
   persistence (`self_hosted/save_load.clj`, `web/persistence.clj`) calls
   `save!` unconditionally after *every single event*, with no interval to
   configure. There's nothing to promote to server-wide because the thing
   it used to configure doesn't exist in this architecture anymore.
5. **`monitoring-comp`'s posthog telemetry is live and unaccountable, not
   dead.** `resources/public/index.html` hardcodes the original Athens
   team's own PostHog project key (`qouvHPR2-...`, `app.posthog.com`) —
   every self-hosted instance running this code silently ships usage
   telemetry to a third party the current maintainer doesn't control, while
   the toggle's own copy claims "Athens will never sell your data." (Sentry,
   by contrast, is confirmed fully inert — empty `SENTRY_DSN`, never
   overridden anywhere in the build.) Enumerated every `:posthog/report-feature`
   call site (~15, in `events.cljs`, `all_pages.cljs`, `graph.cljs`,
   `left_sidebar/events.cljs`, `right_sidebar/events.cljs`): every single one
   is a simple named feature-usage ping (`:graph`, `:all-pages`, `:theme`,
   `"left-sidebar/tasks"`, etc.) — no PII, no per-user granularity, exactly
   the shape of a Prometheus counter. This session already shipped a
   Prometheus metrics component (off by default, own port, optional token)
   — redirecting these pings there means they become ordinary internal
   counters on infrastructure the operator already controls and already
   consents to by turning `:metrics :enabled?` on, rather than a third-party
   opt-in needing its own consent UI at all.

None of this was decided by deferring to "how other self-hosted projects do
it" or to the original Athens team's prior choices — per explicit
correction this session, this project has already diverged enough (the
self-hosted pivot, mandatory real auth, event-sourced identity) that prior
art is input, not a verdict. Two corrections that shaped the final design:
Gravatar is **not** admin-gated (it's a well-established, low-risk
convenience — reflexively adding a privacy toggle for it was overcautious);
and instance-wide settings are delivered via a **plain cached HTTP fetch**
(matching `:auth/current-user`'s existing pattern), not the WS
`:presence/hello`/broadcast model graph content uses — that model is right
for live multiplayer content, but over-engineered for admin config that
changes rarely and where "next fetch/reload sees the new value" is
completely fine.

## Design

### Fluree/DataScript: profile identity (unchanged reasoning from earlier)

Avatar and display name are graph-visible identity other users see (in
@mentions, task assignees, comments) — same category as the already-Fluree-backed
`:user/role`, not an app preference. New `v8-schema` in `common_db.cljc`:

```clojure
(def v8-schema
  {;; Optional profile-picture ref - points at an already-uploaded
   ;; :asset/* entity. Upload (POST /api/assets) and "make it my avatar"
   ;; are two separate steps. Absent = no uploaded picture, falls back to
   ;; Gravatar automatically (no separate opt-in flag - see profile-comp).
   :user/avatar-asset {:db/cardinality :db.cardinality/one
                       :db/valueType   :db.type/ref}})
```

**No `:user/use-gravatar?` field** — per explicit correction, there's no
toggle at all. Precedence is simply: uploaded avatar-asset (if set) →
Gravatar (always, automatic, computed from email, no opt-in needed) →
initials fallback (only if Gravatar itself returns nothing, via `?d=404`).

### New op `:user/update-profile`

Same correct-by-construction shape as `:api-token/create` — no owner/uid
field at all, resolver always targets `authenticated-sender`, so there's
structurally no way to edit someone else's profile. Verified against
`identity_surface.clj`'s exact matching regex: none of this op's field names
(`display-name`, `avatar-asset-hash`) match
`uid|user|assign|author|owner|invited|upload|sender|creator`, so no new
`IDENTITY_SURFACE.edn` entries are needed.

- `schema.cljc`: malli spec allows any subset of `:user/display-name`
  (string) and `:user/avatar-asset-hash` (`[:maybe string?]`).
- `atomic.cljc`: `make-user-update-profile-op`, partial-update shape
  mirroring `make-api-token-create-op`.
- `resolver/atomic.cljc`: `eid` always `(authenticated-sender db event-ref)`.
  `contains?` on `op/args` distinguishes absent (no change) from string (set)
  from explicit `nil` (clear — retracts `:user/avatar-asset` via a separate
  `:db/retract` tx-data entry, same shape `:user/complete-invite` already
  uses to retract `:user/invite-token`). Setting `avatar-asset-hash` looks
  the asset up via `(common-db/e-by-av db :asset/hash hash)` (existing
  pattern, already used this way elsewhere in this file) and throws if the
  referenced asset was never actually uploaded.
- No `op-type-min-role` entry needed (default `:member` is correct).

### Server-side identity payload (`src/clj/athens/self_hosted/auth.clj`)

- `gravatar-hash` — SHA-256 hex digest of trimmed-lowercased email
  (Gravatar's documented scheme since 2023), computed server-side reusing
  the `MessageDigest` already imported in this ns — avoids sending the raw
  email to the browser and avoids an MD5 dependency in the frontend.
- `public-user` — one shared "shape of a user sent to the browser" function
  (uid, display-name, role, avatar-asset-hash, gravatar-hash; never
  email/password-hash). Consolidates three currently-separate hand-rolled
  response maps in `web/auth.clj` (login, session-check, complete-invite)
  onto this one function.

### New route: `src/clj/athens/self_hosted/web/profile.clj`

Mirrors `web/tokens.clj` exactly: local `wrap-require-user`, wraps inside
`c/context "/api/profile"`, single `POST /`. Body uses plain unnamespaced
keys, translated to namespaced op args in the handler. Returns
`(auth/public-user ...)` on success. Mounted in `components/web.clj`
alongside `web.tokens`/`web.assets`.

### Instance-wide settings (feature flags): new lightweight store, pull-based delivery

**Storage** — a new, small Stuart Sierra component (`InstanceSettings`)
wrapping an atom, backed by a single file on disk
(`athens-data/instance-settings.edn`, same volume-mount pattern as
`logs`/`datascript`/`assets`), read at boot. This is deliberately **not**
Fluree (settings aren't graph content — no audit-log value in "admin
toggled Reactions on," no need for event-sourced replay) and **not** a new
DB dependency like SQLite (today's actual shape is a handful of admin-set
booleans, low write frequency, no joins — SQLite's transactional/relational
guarantees aren't needed yet; if this grows into something genuinely
relational later, that's a real reason to revisit, not a reason to build it
now). Matches the existing `CONFIG_EDN`/`save_load.clj` lightweight-file
idiom already proven in this codebase.

> Note: this call may need revisiting once the separate, more urgent
> private-data-store work (see the new planning session) lands — if that
> work stands up a real SQLite-backed store for genuinely sensitive
> per-user data, non-sensitive instance settings could reasonably move
> into the same store rather than a second bespoke file format. Not
> assumed here; revisit once that design is final.

**Delivery** — plain HTTP, not WS broadcast. `GET /api/instance-settings`
(`:auth :none` — non-secret operational config, may be needed pre-login)
returns the current flags; the frontend fetches once at boot and caches in
re-frame db, exactly like `:auth/fetch-tokens!`/`:auth/current-user` already
do. **This is the key correction from the WS-broadcast design I initially
proposed**: a push/broadcast model requires explicitly handling "what does a
client connecting after the last broadcast see" (would need extending
`:presence/hello`'s handshake to carry a settings snapshot, on top of
broadcasting future changes) — a pull-based fetch has no such gap by
construction, every call just returns current state. Real-time push is the
right tool for live multiplayer graph content; it's unneeded complexity for
admin config that changes rarely, where "next fetch/reload sees the new
value" is completely acceptable.

**Admin write** — `POST /api/admin/instance-settings`, `:admin`-gated,
mirrors `web/admin.clj`'s `wrap-require-admin` pattern exactly. Updates the
atom and persists the file; no event-sourcing/op/resolver involved, this is
an ordinary REST write, matching how config-shaped data is edited in every
other web app (deliberately not forcing it through the graph-content
pipeline).

**Frontend**: `feature-flags-comp` moves out of `:athens/persist`. New
`:instance-settings/fetch!` event (called at boot, mirroring
`:auth/fetch-tokens!`), `:feature-flags/enabled?` sub now reads from the
fetched-and-cached instance-settings instead of `:athens/persist`. The
existing switches move from `settings.cljs`'s personal section into
`admin-comp` (admin-only, matches every other instance-governance control
already there), all except **Time Controls**, which stays exactly where it
is today (personal, `:athens/persist`).

### Telemetry: remove posthog, redirect feature-usage counting to Prometheus

- Delete the hardcoded posthog snippet from `resources/public/index.html`
  and the `monitoring-comp` "Usage and Diagnostics" toggle/UI entirely — not
  replaced with a "point it at your own posthog" config option, since the
  actual data being captured (named feature-usage pings) has a strictly
  better home.
- New small backend endpoint, `POST /api/telemetry/feature` (`:auth :user`
  — ties pings to a session to bound abuse, matching every other
  self-service route's auth level), body `{:feature "graph"}`, increments a
  Prometheus counter (`athens_feature_usage_total{feature=...}`) via the
  metrics registry already built this session (`components/metrics.clj`).
  No new privacy surface: this data is only ever visible through the
  operator's own `/metrics` endpoint, which is already off by default, on
  its own port, with an optional Bearer token — the exact protections
  already shipped, not something new to build.
- Every existing `:posthog/report-feature` call site (`events.cljs`,
  `all_pages.cljs`, `graph.cljs`, `left_sidebar/events.cljs`,
  `right_sidebar/events.cljs` — ~15 sites) becomes a
  `:telemetry/report-feature!` dispatch to this new endpoint instead. All of
  them convert the same way — the "data point by data point" review found
  they're uniformly the same shape, no site needed a different treatment.
- `monitoring.cljs` (the `:posthog/*` fx handlers) is deleted; `Sentry`
  init in `core.cljs` can stay as-is (already inert with an empty DSN by
  default, not part of this cleanup's problem).

### `backup-time`: remove entirely

Delete `backup-comp` and its wiring from `settings.cljs`/`db.cljs`'s
`default-settings`. The underlying mechanism it configured
(`:fs/update-write-db`/`:fs/write!`) has no handler anywhere in the current
tree, and the concept it represented (tunable idle-time-before-backup) has
no equivalent in the self-hosted server's persistence model, which saves
unconditionally on every event. Nothing to promote to server-wide because
there's no longer a real "backup cadence" to configure at all.

### Frontend: profile UI

- `src/js/components/utils/SimpleAvatar.tsx` — add an optional `src` prop
  (Chakra v3's `Avatar.Image` auto-falls-back to `Avatar.Fallback` on
  load error/absence, so initials fallback keeps working for free).
  Regenerate via `npm run components`.
- `src/cljs/athens/events/auth.cljs` — new events mirroring the token events
  exactly in shape: `:auth/update-profile!` (POST `/api/profile`, updates
  `:auth/current-user` from the response), `:auth/upload-avatar!` →
  `:auth/avatar-uploaded` (reuses the exact multipart `:http` effect shape
  `events.cljs`'s existing `:paste-image` handler already uses against
  `/api/assets`, then chains into `:auth/update-profile!` with the returned
  hash — two-step upload-then-link, zero changes to `assets.clj` itself).
- `src/cljs/athens/views/pages/settings.cljs` — replace `account-comp` with
  `profile-comp` in the same slot: avatar preview (`SimpleAvatar`, `src`
  precedence uploaded-asset → Gravatar URL, always computed, no toggle →
  initials), a file input (`accept="image/png,image/jpeg,image/gif"`)
  driving `:auth/upload-avatar!`, a "Remove picture" action, an editable
  display-name field + Save. `admin-comp`/`tokens-comp` stay, gaining the
  relocated feature-flag switches; `monitoring-comp` and `backup-comp` are
  deleted; `feature-flags-comp` keeps only the Time Controls switch.

## Explicitly out of scope (named, not silently dropped)

- Admin editing another user's display-name/avatar — the op structurally
  can't (no owner field); a separate `:admin`-gated op would be a different,
  unrequested feature.
- Showing uploaded avatars for *other* users (mentions directory, presence,
  tasks) — natural, low-cost follow-on once `:user/avatar-asset` exists, but
  a different ask than "my own settings page."
- A per-avatar file-size cap distinct from the existing generic 25MB
  `/api/assets` ceiling.
- Growing `InstanceSettings` into a general-purpose relational admin-config
  store (e.g. SQLite) — revisit if/when the data actually becomes relational,
  not preemptively. (Superseded by the note above — the separate
  private-data-store plan may make this moot.)
- Any replacement third-party analytics — removed, not swapped for another
  vendor.

### Critical files
- `src/cljc/athens/common_db.cljc` (`v8-schema`)
- `src/cljc/athens/common_events/graph/schema.cljc` (op spec)
- `src/cljc/athens/common_events/graph/atomic.cljc` (`make-user-update-profile-op`)
- `src/cljc/athens/common_events/resolver/atomic.cljc` (resolver, clear semantics)
- `src/clj/athens/self_hosted/auth.clj` (`gravatar-hash`, `public-user`)
- `src/clj/athens/self_hosted/web/auth.clj` (consolidate onto `public-user`)
- `src/clj/athens/self_hosted/web/profile.clj` (new)
- `src/clj/athens/self_hosted/components/instance_settings.clj` (new component)
- `src/clj/athens/self_hosted/web/instance_settings.clj` (new: public GET + admin POST)
- `src/clj/athens/self_hosted/web/telemetry.clj` (new: `POST /api/telemetry/feature`)
- `src/clj/athens/self_hosted/components/web.clj` (mount all new routes/component)
- `AUTH_SURFACE.edn` (new entries: `/api/profile` `:user`, `/api/instance-settings` `:none`, `/api/admin/instance-settings` `:admin`, `/api/telemetry/feature` `:user`)
- `resources/public/index.html` (remove posthog snippet)
- `src/cljs/athens/monitoring.cljs` (delete)
- `src/js/components/utils/SimpleAvatar.tsx` (`src` prop)
- `src/cljs/athens/events/auth.cljs` (new profile/instance-settings/telemetry events)
- `src/cljs/athens/db.cljs` (`default-settings`/`default-athens-persist` — drop `backup-time`, `monitoring`; `feature-flags` keeps only `time-controls`)
- `src/cljs/athens/views/pages/settings.cljs` (`profile-comp`, relocate flags into `admin-comp`, delete `monitoring-comp`/`backup-comp`)
- All `:posthog/report-feature` call sites (`events.cljs`, `all_pages.cljs`, `graph.cljs`, `left_sidebar/events.cljs`, `right_sidebar/events.cljs`)

## Verification

- New JVM tests for `profile.clj` (set/clear avatar, display-name update,
  reject unowned/never-uploaded asset hash, confirm no client-supplied
  owner field is ever honored — mirrors the existing `:api-token/create`
  identity test) and for `instance_settings.clj`/`telemetry.clj` (admin-only
  write rejected for non-admins, public read works unauthenticated, feature
  counter actually increments in the registry).
- Run `identity_surface.clj`'s scanner after implementing — expect zero new
  fields flagged for `:user/update-profile`.
- `AUTH_SURFACE.edn` drift test covers all four new routes.
- `npm run lint` / `clj-kondo`, `npm run server:test`, shadow-cljs build
  clean.
- Manual: upload a picture, confirm it renders and persists across reload;
  remove it, confirm fallback to Gravatar (or initials, for an email with no
  Gravatar); change display name, confirm it updates live for a second
  connected client (Fluree broadcast path, not just local); as admin, flip a
  feature flag, confirm a *second* browser sees it after a reload (not
  live-pushed — that's the intended pull-based behavior); confirm
  `resources/public/index.html` no longer loads any posthog script and no
  network request to `app.posthog.com` occurs; with metrics enabled, use a
  toggled feature and confirm the corresponding `athens_feature_usage_total`
  counter increments on the metrics port.
