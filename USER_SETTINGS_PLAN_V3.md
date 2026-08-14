# Self-Hosted Settings and Administration Redesign

**Status:** Approved plan. Not yet implemented by this document.

## Summary

Replace the mixed Settings dialog with a self-hosted design built around clear
ownership:

- **User settings:** profile, avatar, API tokens, and browser-only preferences.
- **Administration:** members/invitations, shared beta features, and safe
  instance status.
- Desktop uses a modal; narrow screens use a full-screen presentation of the
  same component tree.
- Each top-level tab is one scrolling screen of grouped cards. Members never
  fetch or render administration data.
- Preserve `USER_SETTINGS_PLAN.md` and `USER_SETTINGS_PLAN_V2.md` as historical
  inputs.
- Keep `UNIFIED_REST_API_PLAN.md` deferred. This work follows current route
  conventions and does not undertake REST unification or canonical JSON.

## Implementation

### 1. Security and obsolete-code cleanup

- Add `ring/ring-anti-forgery` 1.4.0. Require `X-Requested-With` on unsafe
  cookie-authenticated requests, including login/bootstrap/invite completion,
  and add it once in the shared frontend HTTP effect.
- Leave the current bearer-only `/api/v1` outside cookie-CSRF checks. Document
  that the deferred REST plan will make protection depend on the credential
  used rather than the path. WebSocket Origin validation remains separate work.
- Remove PostHog loading, browser analytics effects/events, monitoring state/UI,
  old localStorage migration, and every reporting call. Do not add a browser
  telemetry endpoint.
- Remove the Electron-era backup interval, dead save effects/listeners, Ctrl+S
  dispatch, obsolete persistence migrations, and the global reset action and
  copy.
- Preserve inert Sentry behavior when no deployment DSN is configured.

### 2. Responsive settings shell

- Add top tabs **User settings** and **Administration**. Administration exists
  only when the shell's single role check resolves an active administrator.
- User settings cards:
  - **Profile:** avatar, display name, presence color, read-only email/role/
    authentication method, and logout.
  - **API access:** preserve existing one-time PAT display, listing, and
    immediate revocation.
  - **Browser preferences:** theme and the browser-local Time Controls beta
    flag. Keep contextual graph-view controls where they currently belong.
- Administration cards:
  - **Members and invitations:** preserve role changes, account revocation,
    link/email invite creation, invite revocation, resend with token rotation,
    delivery state, and last-admin errors. Return SMTP capability with admin
    data and disable email mode with clear operator copy when unavailable;
    never expose a raw-link fallback for email delivery.
  - **Experimental features:** move Tasks, Queries, Reactions, Notifications,
    Properties, Cover Photo, and Comments into transactional instance
    settings, defaulting to false (**done** - see `instance_features` table +
    `PATCH /api/v1/admin/features`). **Revised twice**: this document
    originally said Comments "becomes permanently enabled and its flag
    branches are removed"; a first revision during design iteration said it
    "stays a flag, browser-local, not promoted" instead. Both are superseded
    by what shipped: Comments stays a flag, but joined the other 6 as
    instance-wide server storage - a shared collaborative feature like
    Tasks/Reactions, not a personal display preference like Time Controls
    (which does stay browser-local). Beta completion remains governed by
    `BETA_COMPLETION_ROADMAP.md`.
  - **Instance:** show version, OIDC enabled state, SMTP capability, asset
    backend kind and upload limit, metrics state, and component/migration
    health. Return no paths, endpoints, bucket names, credentials, or secrets.
    OIDC and SMTP configuration remain environment-managed.
- An admin feature change updates that browser immediately; other clients see
  it after reload/reconnect. Add a WHY comment naming the future alternative:
  broadcast a configuration-version invalidation and refetch the authoritative
  snapshot.
- Use accessible tabs, focus trapping/restoration, keyboard navigation,
  labelled controls, inline errors, loading states, and equivalent desktop/
  mobile behavior.

### 3. Transactional profile and instance domains

- Add automatic, checksum-validated Flyway migrations applied before HTTP
  starts:
  - profile state: presence color, nullable active uploaded-avatar reference,
    Gravatar mode `none|account_email|custom_email`, and nullable raw custom
    email constrained to custom mode;
  - avatar uploads and fixed-size derivative metadata with owner, lifecycle
    state, crop data, hashes, object keys, and timestamps;
  - durable Gravatar-fetch and avatar-cleanup work;
  - a typed singleton instance-feature table with boolean constraints and
    update time--never a generic key/value settings table.
- Presence color is a validated six-digit hex value stored in SecureStore and
  used for cursors/presence plus the letter-avatar background.
- Extend the current profile API with:
  - owner profile read containing private Gravatar configuration/status;
  - partial display-name, presence-color, and Gravatar updates;
  - avatar upload, recrop, and removal;
  - authenticated immutable avatar derivative serving.
- Keep the directory response safe: UID, display name, presence color, and an
  avatar rendering descriptor only. Never expose account email, custom
  Gravatar email, or an email hash.
- After a successful profile transaction, update every active session for that
  account and broadcast a server-authored profile update. Clients update
  directory/presence state immediately; identity fields remain forbidden in
  client-authored presence updates.
- Extend `AUTH_SURFACE.edn`, route discovery, identity/secret checks, and
  schemas for every new method and route.

### 4. Avatar domain and storage lifecycle

- Refactor the pre-production `AssetStore` contract directly:
  - graph attachments use `graph/{sha256}`;
  - avatar sets use isolated `avatars/{user-uid}/{upload-id}/...` ownership;
  - add owned-object deletion for disk and S3 backends;
  - retain immutable hashes while preventing graph/user/avatar collisions.
- Avatar upload contract:
  - JPEG and PNG only, detected and decoded server-side;
  - maximum encoded size 10 MiB and maximum decoded size 25,000,000 pixels;
  - browser performs immediate encoded-size validation, but the server is
    authoritative;
  - apply EXIF orientation, strip metadata from derivatives, and reject
    invalid/corrupt images;
  - circular interactive preview over normalized square crop coordinates;
    server validates and performs the crop;
  - retain original bytes unchanged for later recropping;
  - eagerly generate immutable 64, 128, 256, and 512 px square derivatives;
  - preserve transparency with PNG output; use JPEG for opaque sources;
  - render a circle in the UI and select derivatives through `srcset`; never
    send the original for display or accept arbitrary requested dimensions.
- Return stable errors for file size, decoded pixel count, unsupported type,
  decode failure, invalid crop, and processing failure; map each to a specific
  inline UI message.
- Use Thumbnailator 0.4.21 for transforms and metadata-extractor 2.19.0 for
  orientation, with guarded ImageIO header inspection before full decode.
- Storage workflow:
  - create a pending SecureStore upload record before object writes;
  - mark the set ready and swap the account reference transactionally;
  - enqueue deletion of the replaced/removed set in the same transaction;
  - clean abandoned pending sets and retired sets through a durable worker;
  - retry transient disk/S3 deletion failures with exponential backoff and
    expose pending/failure state through logs and Prometheus.
- Avatar precedence:
  1. uploaded avatar;
  2. Gravatar when explicitly configured;
  3. existing letter avatar.
- Proxy Gravatar through Athens so browsers never contact Gravatar or receive
  email hashes:
  - hash trimmed/lowercased email with SHA-256 server-side;
  - request a 512 px, G-rated image with `d=404`;
  - process it into the same local derivative contract;
  - retry only timeouts, 429, and 5xx with exponential backoff, honoring
    `Retry-After`;
  - treat 404 as terminal "no avatar," show the owner clear status, and use
    the letter avatar;
  - retain a cached image during transient refresh failure; otherwise show the
    letter avatar with pending/error status only to the owner;
  - refresh conditionally every 24 hours by default.

### 5. Backend-only observability

- Prometheus remains invisible to the frontend. Athens increments internal
  metrics while processing real backend operations; Prometheus only scrapes
  the dedicated read-only listener.
- Add bounded-label metrics for:
  - pages/blocks and page/block references created from accepted graph events,
    derived from pre-transaction state and incremented only after acceptance;
  - authentication outcomes;
  - avatar upload/processing/rejection/cleanup duration and outcomes;
  - Gravatar success/not-found/transient failure/retries;
  - instance build/version information.
- Do not record identity, titles, UIDs, emails, query strings, filenames, or
  arbitrary client strings as labels. Do not recreate Athena/navigation/
  settings analytics because the server cannot observe them honestly.

## Verification, commits, and rollout

- Database/domain tests: migration constraints, automatic migration failure
  blocking HTTP, profile partial updates, Gravatar invariants, feature
  singleton rules, role/ownership checks, last-admin behavior, and durable
  cleanup transitions.
- Image/storage tests: JPEG/PNG, EXIF rotation, transparency, crop validation,
  all limits/errors, fixed derivative dimensions, recrop, replacement/removal,
  disk/S3 deletion behavior, abandoned-upload recovery, and Gravatar
  200/404/429/5xx flows.
- Security/API tests: CSRF header matrix, authentication/role checks, directory
  privacy, owner-only Gravatar email, authenticated avatar serving, route/auth-
  surface drift, and no secret leakage.
- Frontend/Playwright tests: desktop modal, narrow full-screen layout, member/
  admin isolation, profile live propagation, upload/crop/recrop/removal,
  Gravatar modes/status, letter fallback, presence color, PAT one-time display,
  invite capability/error states, shared flag reload behavior, and absence of
  reset/backup/monitoring controls.
- Structural checks: no PostHog host/key/events, browser telemetry,
  `backup-time`, dead save effects, obsolete reset copy, or shared beta flags
  in browser persistence.
- Run `npm run components` for TSX changes, `scripts/verify-backend.sh`,
  `scripts/preflight-check.sh`, `scripts/shadow-rebuild.sh`, isolated backend
  boot, Playwright boot check, and targeted e2e suites.
- Land small commits in order: documentation; CSRF/obsolete cleanup; settings
  shell; instance settings/status; profile/live propagation; avatar storage/
  processing; Gravatar; observability/tests. Preserve unrelated dirty-tree
  changes.
- Build and deploy the verified image to the approved healthy test instance,
  confirm health/migrations, then smoke-test admin/member settings,
  invitations, tokens, avatar flows, live profile updates, and metrics. Do not
  run the separate Fluree cutover or destructive data commands.
- No backward migration, compatibility route, legacy `AssetStore` reader, or
  fallback code is required; this remains pre-production work.
