# Presence color → SecureStore — Plan B (USER_SETTINGS_PLAN_V3.md Section 3, color slice)

**Status:** Design split from `USER_SETTINGS_PLAN_V3.md`; not yet an
approved execution plan. Independent of Plans A/C/D — no image processing
involved, so it doesn't need to wait on Plan C.

## Scope

Presence color (the hex swatch on cursors/presence avatars) moves from
browser-local `:athens/persist :settings :color` to a SecureStore
`accounts.color` column — one color per account, not one per browser.
Currently picked via the standalone `ProfileSettingsDialog.tsx` (`react-colorful`
`HexColorPicker`); Plan A relocates that UI into the Profile card with
*unchanged* backend wiring as a placeholder — this plan is what makes the
migration real.

## Design notes carried over from earlier discussion this session

- `color` staying client-settable in `web/presence.clj`'s
  `mutable-presence-fields` (`:block-uid`/`:color`) is a **deliberate,
  already-hardened design** (explicitly "cosmetic, non-identity" per that
  file's own comment, unlike identity fields which are locked to the
  session). This migration doesn't need to and shouldn't change that
  live-update path — it's about giving the *durable default* a real home,
  not about re-litigating presence's own authorization model.
- Validate as a real six-digit hex value in the domain layer, not just
  client-side.

## Approach (sketch — needs its own research pass before implementation)

1. Forward-only Flyway migration: `accounts.color` (nullable or defaulted
   to the existing random-assignment behavior — decide against
   `db.cljs:67`'s current `(rand-nth (vec default-pallete))` default so new
   accounts still get a sensible color without client involvement).
2. Extend the profile-update domain transaction (same one Plan A's Profile
   card facts and Plan C's avatar fields will also use) to accept a partial
   `color` update.
3. Directory response includes `color` (already safe to expose — it's
   presentational, not identity-bearing).
4. Delete `:athens/persist :settings :color` and its migration path;
   `:settings/update :color`'s dispatcher becomes an API call instead of a
   local `assoc-in`.
5. `:presence/hello`/session establishment reads `color` from the account
   record server-side for the initial broadcast value (the live
   `:presence/update` client-settable path is unchanged, per the note
   above).

## Verification

Domain test for the color validation constraint; confirm two browsers for
the same account now show the same color; confirm presence's own live
color-change behavior (still client-settable mid-session) is unaffected;
`AUTH_SURFACE.edn`/identity-surface scanners if the profile route's shape
changes.
