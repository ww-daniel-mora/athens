# Settings shell — Plan A (USER_SETTINGS_PLAN_V3.md Sections 1 + 2 + part of 3)

**Status:** Design split from `USER_SETTINGS_PLAN_V3.md`; not yet an
approved execution plan. Unblocked — no dependency on Plans B/C/D.

## Scope

The core deliverable serving the project's original motivation (splitting
server-wide settings out of per-browser state, giving admins real invite
management): the two-tab shell (User settings / Administration), moving
every existing settings control into it unchanged, plus the one new piece
of backend work needed for Administration to be real (shared feature-flag
storage + admin-only instance status facts).

**Already done, not this plan's work**: CSRF protection
(`wrap-anti-forgery-except-bearer`, confirmed already covers login/
bootstrap/invite-completion via the global middleware chain) and PostHog/
Electron-backup removal (this session's "Phase 1").

## What's confirmed by direct reading (see prior session research for full
detail — file:line references, Chakra v3 Tabs/Dialog API confirmation,
feature-flag call-site audit, `admin.clj` route pattern, config sources for
each Instance fact)

- Chakra v3 (pinned 3.36.1) has `Tabs.Root/List/Trigger/Content` and a
  `Dialog` `size="full"` variant — the shell (2 tabs) and its responsive
  modal↔fullscreen behavior are both native, no new plumbing.
- Current `settings.cljs` is one flat fragment; `account-comp` is missing
  read-only email/auth-method facts V3 wants; `feature-flags-comp` isn't
  admin-gated at all today (bug relative to target IA).
- `:auth/admin?` is safe to gate the whole Administration tab's *existence*
  on (never a pending `nil`).
- Full audit of all 8 feature-flag call sites done — needed regardless of
  when the server migration lands, since Comments' removal touches a
  `block-menu` function-signature change, not just a UI toggle deletion.

## Approach (see git history / conversation for the detailed step-by-step
version once this plan is picked up for implementation)

1. Shell scaffold: `Tabs.Root` inside the existing `Dialog.Root`,
   Administration tab trigger entirely absent (not disabled) for non-admins.
2. Move existing cards in unchanged: Profile (+ read-only facts row),
   API access, Browser preferences (+ new theme toggle exposing the
   already-existing `:theme/dark`/`:theme/toggle`, + Time Controls flag
   staying browser-local per V3), Members & invitations, Experimental
   features (all 8 flags still browser-local in this step — the server
   migration is intentionally its own follow-up within this plan, see
   below).
3. **Done.** `GET /api/v1/admin/instance` (OIDC/SMTP/assets/metrics/DB
   health, via `secure-store/assert-admin!`, a new public wrapper around
   the previously-private `require-admin!`) and a typed `instance_features`
   singleton table (not a generic KV store) for 6 of the 8 flags
   (Tasks/Queries/Reactions/Notifications/Properties/Cover Photo), full
   vertical slice including a new admin-only toggle UI in the current
   flat `settings.cljs` (`instance-features-comp`) — landed ahead of the
   shell, same precedent as Step 4 below. Comments' permanent-enable
   question is still open and explicitly deferred — Comments stayed
   browser-local in `feature-flags-comp` alongside Time Controls.
4. **Done.** SMTP-capability gate on Members & invitations' email-invite
   mode — landed via `:smtp-enabled?` on `/api/v1/auth/session`, ahead of
   the shell (`SETTINGS_SHELL_PLAN.md` originally described this as fed
   by the instance-status fetch; it shipped independently instead, same
   session/capability-boolean pattern as `:oidc-enabled?`).
5. Delete `ProfileSettingsDialog.tsx`; relocate its color picker into
   Profile with unchanged backend wiring (SecureStore migration is Plan B,
   not this plan); repoint "Edit appearance" to open Settings at Profile.

## Verification

clj-kondo + shadow-cljs clean per step; isolated backend + real browser for
tab switching, admin/member Administration-tab absence, fullscreen
presentation at narrow viewport, SMTP-gated invite behavior; AUTH_SURFACE.edn
scanner for the new route; `scripts/behavior-harness.sh quick`; updated
`test/visual/visual.spec.ts` baseline.
