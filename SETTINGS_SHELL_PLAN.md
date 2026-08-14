# Settings shell — Plan A (USER_SETTINGS_PLAN_V3.md Sections 1 + 2 + part of 3)

**Status:** Done. Design agreed via an interactive mockup iterated in
conversation, then executed. Independent of Plans B/C/D.

## Design-consistency mechanism

Three concrete, agent-checkable things keep future settings/admin UI work
consistent with this shell, chosen over reintroducing Storybook (tried in
this repo 2021–2022, removed - "we're not really using it anymore") or
adding Tailwind (would fight the existing Panda-CSS/Chakra recipe system
over the same DOM):

1. **Recipe-first styling** — every visual piece styles through
   `src/js/theme/theme.js`'s `recipes`/`slotRecipes` and
   `rawSemanticTokens.ts`'s semantic color tokens, never inline hex/px
   literals. The Tabs recipe this shell needed didn't exist before and was
   added there rather than hand-styled ad hoc.
2. **One reusable card primitive** — `settings-card` in `settings.cljs`
   (heading + glance + body, bottom-bordered, last card no border). Every
   card in both tabs uses it; the next card added to this shell should too.
3. **Playwright visual baseline** — `test/visual/visual.spec.ts`, run via
   `scripts/behavior-harness.sh`, is the pass/fail signal for "does this
   still look right," checkable by a script instead of a human/agent
   browsing a UI.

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

## Approach (as executed)

1. **Done.** Shell scaffold: new `src/js/components/SettingsShell/
   SettingsShell.tsx` (JSX-native `Dialog.Root` + `Tabs.Root`, not the
   `.cljs` `(.-X Component)` interop dance — Tabs is compound-heavy enough,
   and had zero prior art in this codebase, that JSX was the right home).
   Administration tab trigger entirely absent (not disabled) for
   non-admins. Responsive modal↔full-screen via `useBreakpointValue`, not
   hand-rolled media queries. `settings.cljs`'s `page` now wires the real
   `:settings/open?` value into the Dialog's `open` prop (previously
   hardcoded `true`, with the external conditional mount in `views.cljs`
   doing the actual work).
2. **Done.** Every existing card moved in, generalized onto one
   `settings-card` helper (see design-consistency mechanism above): Profile
   (+ read-only email/role/auth-method facts, + presence-color picker,
   moved from `ProfileSettingsDialog.tsx`), API access, Browser preferences
   (+ new Dark theme toggle exposing the already-existing
   `:theme/dark`/`:theme/toggle`, + Time Controls), Members & invitations,
   Experimental features.
3. **Done.** `GET /api/v1/admin/instance` (OIDC/SMTP/assets/metrics/
   component health, via `secure-store/assert-admin!`) and a typed
   `instance_features` singleton table (not a generic KV store), now for
   **7** flags (Tasks/Queries/Reactions/Notifications/Properties/
   Cover Photo/**Comments**). **Revised again**: Comments' "stays a flag,
   browser-local" note (recorded here during the first design pass) is
   itself superseded — once the full Instance/Administration design was
   agreed, Comments turned out to belong with the other 6 as a shared
   collaborative feature, not with Time Controls as a personal display
   preference. It's still a flag, just instance-wide now
   (`V003__instance_features_add_comments.sql`). The Instance card itself
   was extended to the full V3 spec (version, upload limit, per-component
   `:health` map replacing the earlier collapsed `:db-healthy?` boolean),
   fetched lazily via `:admin/fetch-instance-status!` on the card's own
   mount, not on every session load.
4. **Done.** SMTP-capability gate on Members & invitations' email-invite
   mode — landed via `:smtp-enabled?` on `/api/v1/auth/session`, ahead of
   the shell, same session/capability-boolean pattern as `:oidc-enabled?`.
5. **Done.** Deleted `ProfileSettingsDialog.tsx`; its color-picker widget
   lives on in `src/js/components/utils/ProfileColorPicker.tsx`, now
   rendered inline in the Profile card behind a `Popover` on the presence-
   color swatch. Presence's "Edit appearance" menu item now opens the
   unified Settings dialog (`:settings/toggle-open`) instead of a second,
   separate dialog.

## Verification

clj-kondo + shadow-cljs clean; `npm run components` (Babel rebuild of
`src/gen/components/`); isolated backend + real browser for tab switching,
admin/member Administration-tab absence, full-screen presentation at a
narrow viewport, SMTP-gated invite behavior, "Edit appearance" opening the
unified dialog; `AUTH_SURFACE.edn` scanner (response shapes changed, no new
routes); `scripts/behavior-harness.sh quick`; updated
`test/visual/visual.spec.ts` baseline.
