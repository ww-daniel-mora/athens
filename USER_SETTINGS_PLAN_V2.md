# Self-hosted settings and administration redesign

**Status:** Approved direction; Phase 1 in progress.

This is the implementation source of truth for redesigning Athens settings
around a self-hosted instance. Git history contains the superseded draft that
prompted the SecureStore work; none of its graph-owned user design remains
applicable.

## Outcome

The settings UI must make four ownership boundaries obvious:

1. **My account** — identity and credentials owned transactionally by
   SecureStore.
2. **This browser** — presentation preferences stored locally and affecting no
   other client.
3. **This instance** — administrator-controlled behavior shared by everyone on
   the server.
4. **The deployment** — environment, storage, backup, OIDC, SMTP, and metrics
   concerns controlled by the operator outside the browser UI.

The current single scrolling dialog mixes these categories with obsolete
Electron backup controls and hosted-service telemetry. The redesign replaces
that ambiguity with explicit navigation, accurate language, and storage that
matches each setting's real owner.

## Current state

Already implemented and retained:

- SecureStore-backed bootstrap, login, accounts, display-name editing, roles,
  revocation, invitations, and API tokens.
- Link and email invitation modes with one-time hashed tokens.
- Content-addressed authenticated file upload and serving.
- Prometheus infrastructure, disabled by default.

Still present and to be removed or redesigned:

- hardcoded third-party PostHog loading and browser analytics;
- the inert monitoring opt-out control;
- an Electron-era backup interval and Ctrl+S path with no registered write
  effect;
- eight per-browser feature switches, seven of which change shared UI
  behavior;
- a long undifferentiated settings dialog;
- no account avatar support.

## Product and architecture decisions

### Information architecture

Use a settings shell with a left navigation on desktop and a compact section
selector on narrow screens.

```text
Personal
  Profile
  API access
  Browser preferences

Administration (admin only)
  Members & invitations
  Features
  Instance
```

Sections are routed in application state so opening settings can restore the
last section, but settings remain a modal surface rather than introducing a
new top-level application route.

### Profile

SecureStore owns the profile. The collaborative graph contains only scalar
user UIDs and immutable asset metadata; it has no user entity.

The Profile section contains:

- avatar preview and upload/remove controls;
- editable display name;
- presence color (currently a separate `ProfileSettingsDialog.tsx` picker);
- the caller's email, role, and authentication method as read-only facts;
- logout.

Add `avatar_asset_hash`, `gravatar_email`, and `color` to `accounts` with a
forward-only, checksum-validated Flyway migration. `avatar_asset_hash` is a
nullable scalar SHA-256 hash, not a graph ref. `gravatar_email` is a
nullable, per-account string, deliberately distinct from the account's login
`email` — Gravatar accounts are commonly registered under a different address
than the one used to log into Athens, and forcing reuse of the login email
would leak it to Gravatar's lookup and to anyone who reverse-checks the
resulting hash. Setting `gravatar_email` is itself the opt-in; there is no
separate boolean, and an empty value means Gravatar is off. It is never an
administrator gate or an instance-wide policy.

`color` (the hex swatch shown on presence avatars/cursors, currently
persisted per-browser at `:athens/persist :settings :color` and picked via
the standalone `ProfileSettingsDialog.tsx`) moves here too, and is deleted
from `:athens/persist`. It's the same category of "how I appear to others"
data as avatar/Gravatar, and leaving it browser-local means two browsers for
the same account can broadcast two different colors — one account should
mean one color, not one per device. `ProfileSettingsDialog.tsx` is removed;
its picker becomes a field in this section, writing through the same
profile-update transaction rather than `:presence/update`.

This does not change `web/presence.clj`'s `:presence/update` handling.
`color` staying in `mutable-presence-fields` there (`presence.clj:66-80`) is
a deliberate, already-reviewed design — explicitly whitelisted as
"cosmetic, non-identity" and safe for a client to set live, unlike identity
fields, which are locked to the session's account. That live-update path is
for momentary presence broadcast state, orthogonal to this section adding a
*durable* default the profile UI edits; both can set the same field for
different reasons without one needing to change the other.

Avatar precedence is:

1. uploaded image;
2. Gravatar when `gravatar_email` is set;
3. initials.

The directory and every avatar-rendering surface must serve a precomputed
Gravatar URL (the account's `gravatar_email`, MD5-hashed server-side per
Gravatar's own API) or the raw hash, never `gravatar_email` itself — it is
account-identifying contact information, not public profile data, even
though the derived avatar image is.

Extending `POST /api/v1/users/profile` is preferable to adding a parallel
profile route. The domain transaction supports partial
display-name/avatar/`gravatar_email` updates and explicit avatar/Gravatar
clearing. Before storing an uploaded hash, the handler verifies against
DataScript that the asset:

- exists;
- has an `image/*` content type; and
- was uploaded by the authenticated account UID.

The asset is immutable and content-addressed, so this pre-transaction
validation does not introduce a mutable cross-store race. Future asset garbage
collection must treat SecureStore avatar hashes as live roots.

The authenticated directory returns UID, display name, and safe avatar
presentation data. Avatars must render for other users in presence, comments,
tasks, reactions, and assignment UI; an avatar visible only in its owner's
settings preview is not a complete feature.

Profile mutations produce no graph event and no credential/account broadcast.
Other clients observe changes on their next directory fetch. If later product
requirements demand live profile updates, add a non-authoritative directory
invalidation notification rather than putting profiles back into Fluree.

### API access

Keep the existing personal-access-token lifecycle and one-time secret display.
Move it into its own section with self-hosted wording:

- tokens authenticate `/api/v1` as the current account;
- the raw value is shown once;
- revocation is immediate;
- tokens inherit live account role and status.

No token hashes or raw values enter browser persistence, graph events, logs, or
metrics.

### Browser preferences

Only preferences that affect this browser belong here. Initially:

- theme and other existing local presentation choices;
- Time Controls, if retained by the feature audit;
- a clearly named **Reset browser preferences** action.

Reset copy must not mention deleting workspaces, server data, or backups. It
resets only local persisted UI state and restarts the frontend boot flow.

### Members and invitations

Retain the working SecureStore-backed administrator flows, but present them as
instance membership rather than generic "Users":

- active/revoked member list with role and authentication method;
- link/email invitation creation;
- invitation delivery and consumption state;
- resend and revoke actions;
- last-active-administrator protections surfaced as domain errors.

The server response includes non-secret capability state such as whether SMTP
delivery is configured. When SMTP is unavailable, the UI disables email mode
with an operator-facing explanation; it does not submit a request merely to
discover a predictable 503 and never offers a raw-link fallback for an email
invite.

### Instance features

Audit every current feature flag before creating storage:

- promote stable features by deleting their flags;
- delete abandoned features and their dead UI;
- retain only flags that genuinely represent experimental rollout choices.

Retained shared flags live in the existing SQLite database via Flyway, not in
localStorage and not in a second EDN file. Use a typed singleton table with
boolean checks, an update timestamp, and narrow domain operations. Do not build
a generic string key/value settings store.

`GET /api/instance/settings` requires an active account. An administrator-only
write endpoint updates retained flags transactionally. Clients fetch after
session establishment and cache the result until reload/refetch.

These flags are rollout/UI controls, not authorization boundaries. The API
must describe that truth explicitly. Any flag intended to prohibit a server
operation requires a separately reviewed server-side predicate; hiding a
control in the official browser is not security enforcement.

### Instance status

The admin-only Instance section reports safe operational facts without
pretending deployment configuration is editable in the browser:

- Athens version;
- OIDC enabled/disabled;
- SMTP invitation delivery enabled/disabled;
- asset backend kind and configured upload limit;
- metrics enabled/disabled;
- database migration/health status already represented by component health.

It contains links or concise guidance to deployment documentation for backups,
SMTP, OIDC, assets, and metrics. It never returns endpoints, usernames,
passwords, tokens, filesystem paths, bucket names, or other secret/sensitive
configuration.

Backups remain an operator procedure: stop Athens, copy the SQLite and content
volumes, and preserve the Fluree event log. There is no browser backup cadence
setting.

### Telemetry and diagnostics

Remove PostHog completely before adding any replacement:

- delete the hardcoded script and project key from `index.html`;
- delete monitoring opt-in/out state and UI;
- delete `athens.monitoring`, all `:posthog/*` events, all `:reporting/*`
  analytics events, and `build-reporting-link-creation` call sites;
- remove obsolete monitoring localStorage migration code.

Do not introduce a client telemetry endpoint in this redesign. Existing
server-side Prometheus metrics cover operations the server can observe and are
owned by the instance operator. If product-usage counters are desired later,
they require a separate plan with a fixed server-side allowlist; arbitrary
client strings must never become Prometheus labels.

Sentry remains inert when its compile-time DSN is empty. Configuring a DSN is a
deployment choice, not a browser preference.

### Obsolete backup/save UI

Delete:

- `backup-comp` and `:backup-time` defaults/persistence;
- the legacy `debounce-save-time` import;
- `:fs/update-write-db` dispatches;
- the `:save` event returning the unregistered `:fs/write!` effect;
- the Ctrl+S listener that dispatches `:save`;
- affected tests and misleading copy.

Fluree persists accepted events. DataScript snapshots are a replay
optimization currently throttled by event count, not user backups and not an
editable cadence.

## Implementation phases

### Phase 1 — remove hosted and Electron remnants

- Remove PostHog/monitoring code and every analytics call surface.
- Remove backup/save controls and dead persistence migration paths.
- Rename and correct browser-reset UI.
- Preserve all graph-edit behavior while removing analytics-only effects.

Gate:

- no `posthog`, `app.posthog.com`, old project key, `:reporting/*`,
  `:fs/write!`, `backup-time`, or `debounce-save-time` reference remains;
- ordinary graph interactions still work in a real browser;
- compiled release assets contain no PostHog host/key.

### Phase 2 — settings shell and current functionality

- Build responsive section navigation.
- Move existing profile-name, token, member, and invitation controls without
  changing their backend semantics.
- Add Browser preferences and admin Instance status sections.
- Preserve role-based visibility and accessible keyboard/focus behavior.

Gate:

- members never see administration sections or briefly receive their data;
- direct section selection cannot bypass route authorization;
- link/token one-time values retain their existing copy/dismiss behavior;
- email invitation mode reflects SMTP capability before submission.

### Phase 3 — transactional instance features

- Audit all eight current flags and document keep/promote/delete outcomes.
- Add a typed Flyway migration only for retained shared flags.
- Add authenticated read/admin write domain routes.
- Move Time Controls or other genuinely local choices to Browser preferences.

Gate:

- two browsers on the same instance receive the same shared feature state;
- a non-admin cannot mutate instance state;
- SQLite constraints reject invalid state;
- no shared flag remains in browser persistence.

### Phase 4 — avatars

- Add account avatar/Gravatar columns and SecureStore queries.
- Extend profile and directory representations.
- Add upload, validation, clear, and Gravatar-email controls.
- Extend `SimpleAvatar` with image/fallback behavior and render avatars across
  identity surfaces.

Gate:

- only owned uploaded images can become an avatar;
- invalid, missing, non-image, and another user's asset hashes are rejected;
- uploaded image, Gravatar (when `gravatar_email` is set), and initials
  precedence works;
- avatar removal does not delete the underlying shared asset;
- no email or credential field — including `gravatar_email` — is exposed in
  the public directory; only the derived Gravatar hash/URL is.

## Structural invariants

- Account/profile/role/invitation/token state exists only in SQLite.
- Collaborative graph events contain scalar UIDs, never user entities.
- Handlers call domain operations and never receive generated HugSQL functions.
- Every schema change is a forward-only Flyway migration applied automatically
  before HTTP starts.
- No UI-only setting is described as an authorization or backup guarantee.
- Deployment-managed configuration is never editable through an unmodeled
  environment-file rewrite.
- Raw one-time credentials are held only in transient response/UI state.
- External services are opt-in and accurately disclosed.

## Verification

For every phase:

- run the relevant JVM and ClojureScript unit tests;
- run `scripts/verify-backend.sh` for backend changes;
- run `scripts/preflight-check.sh` and `scripts/shadow-rebuild.sh` for browser
  changes;
- regenerate compiled TSX components with `npm run components` when their
  sources change;
- boot an isolated backend and run the browser boot check;
- add targeted Playwright coverage for the changed interaction;
- run auth, identity, and secret-surface structural checks when routes or
  account representations change.

Phase-specific browser coverage includes settings navigation, admin/member
visibility, one-time invite/token display, disabled email mode, browser reset,
shared feature consistency, profile upload/removal, and avatar fallbacks.

## Explicit non-goals

- Editing deployment environment variables or secret files from the browser.
- Admin editing another member's profile.
- Password or email change flows; these require separate reauthentication and
  verification designs.
- Durable client analytics or a replacement third-party analytics vendor.
- Online SQLite backup or multi-replica operation.
- Asset quotas, thumbnail generation, or asset garbage collection beyond
  recording avatar references as future GC roots.
