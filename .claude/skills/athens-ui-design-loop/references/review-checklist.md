# Athens UI review checklist

## Surface inventory

- Inline block or primary page
- Creation and editing
- Saved/read-only state
- Block reference and zoomed view
- Left and right sidebars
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
  `matchMedia('(pointer: coarse)')`, never on viewport width — see
  `doc/adr/0028-mobile-responsive-web.md`
- Any programmatic `.focus()` call defends against Zag-js's focus-timing
  ambiguity (chakra-ui/zag#2755) — see `focus-config-step!`'s
  `setTimeout` pattern

## Mobile principles

P4 to P9 of `MOBILE_EXPERIENCE_PLAN.md` section 2. Mobile means Android:
Firefox first, then Chrome. Known violations are listed in
`test/mobile/invariants-allowlist.json`; do not add entries (P13).

- [ ] P4: no sideways page scroll from 320px to 430px wide
  (`mobile-invariants.spec.ts`: `scrollWidth <= clientWidth` on every route
  in its list)
- [ ] P5: every visible button, link, input and `[role]` control is at least
  44×44 CSS pixels on a coarse pointer; desktop density is unchanged; links
  inside running text are exempt (`mobile-invariants.spec.ts`)
- [ ] P6: nothing is hover-only; every action or piece of information
  revealed on hover is reachable by tap, and each hover site is listed in
  `test/mobile/hover-inventory.md` (`scripts/check-input-signals.sh`)
- [ ] P7: every keyboard-only action has a touch path, with a row in
  `test/mobile/action-parity.md` naming the mobile e2e test that performs it
  by touch (the file is not built yet; until it is, name the test in the
  change description)
- [ ] P8: the on-screen keyboard never hides what is being typed in, and
  menus stay inside the visible area (a shrunk-visual-viewport test, plus the
  device checklist in section 5 of the plan)
- [ ] P9: every text input and textarea sets `enterkeyhint`, and `inputmode`
  where the default keyboard is wrong (`mobile-invariants.spec.ts`)

## Evidence

- Repository-owned Pencil source and exported review image
- Ladle stories covering the state matrix
- Targeted Playwright behavior test with no fixed delays
- Mobile-device Playwright pass (`playwright.mobile.config.ts`, projects
  `mobile-chrome`, `android-tablet` and `firefox-touch`) for any surface with
  new or changed interaction, not only new layout
- Visual snapshot where layout is material
- Accessibility assertions for changed controls, plus `test/e2e/a11y.spec.ts` (axe-core, light and dark) for shared chrome
- Dark-theme visual snapshot of any changed surface
- Isolated-backend boot check
