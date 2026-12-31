# Athens UI review checklist

## Surface inventory

- Inline block or primary page
- Creation and editing
- Saved/read-only state
- Block reference and zoomed view
- The menu, standing open and behind its button, and what is kept open
- Query table, board, or other aggregate view
- Empty, loading, error, and permission states

## Interaction inventory

- Pointer, keyboard-only, and screen-reader names
- Focus entry, progression, restoration, and escape
- Fast repeated input and interrupted transitions
- Validation near the cause with a recovery path
- Long text, dense metadata, and layout at narrow viewport widths
- Dark theme and `prefers-reduced-motion`

## Pointer and touch mode

- Input-mode decisions (`(pointer: coarse)` vs. mouse) are gated on
  the pointer (`athens.screen/coarse-pointer?`, `usePointerCoarse`), never on
  viewport width — see
  `doc/adr/0028-mobile-responsive-web.md`
- Enter, Backspace, Delete and Tab in a block render and focus inside the key's
  own handler, so that the next key is not lost: go through `athens.features.editor.core`.

## Mobile principles

Mobile means Android: Firefox first, then Chrome.

- [ ] no sideways page scroll from 320px to 430px wide
  (`mobile-invariants.spec.ts`: `scrollWidth <= clientWidth` on every route
  in its list)
- [ ] every visible button, link, input and `[role]` control is at least
  44×44 CSS pixels on a coarse pointer; desktop density is unchanged; links
  inside running text are exempt (`mobile-invariants.spec.ts`)
- [ ] every action or piece of information revealed on hover is reachable by
  tap, and each hover site is listed with its tap equivalent, or `none` and why, in
  `test/mobile/hover-inventory.md` (`scripts/check-input-signals.sh`)
- [ ] every keyboard-only action has a row in `test/mobile/action-parity.md`
  with its touch path, or `none` and why; a touch path that this change adds has
  a mobile e2e test
- [ ] the on-screen keyboard never hides what is being typed in, and
  menus stay inside the visible area (a shrunk-visual-viewport test, and
  a check on a phone)
- [ ] every text input and textarea sets `enterkeyhint`, and `inputmode`
  where the default keyboard is wrong (`mobile-invariants.spec.ts`)

## Evidence

- Repository-owned Pencil source and exported review image
- Storybook stories covering the state matrix
- Targeted Playwright behavior test with no fixed delays
- Mobile-device Playwright pass (`playwright.mobile.config.ts`, projects
  `mobile-chrome`, `android-tablet` and `firefox-touch`) for any surface with
  new or changed interaction, not only new layout
- Visual snapshot where layout is material
- Accessibility assertions for changed controls, plus `test/e2e/a11y.spec.ts` (axe-core, light and dark) for shared chrome
- Dark-theme visual snapshot of any changed surface
- Isolated-backend boot check
